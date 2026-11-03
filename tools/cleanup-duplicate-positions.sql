\set ON_ERROR_STOP on

-- RFC3339 inputs are converted to UTC because tc_positions timestamps are
-- stored without a timezone. The script only accepts closed historical ranges.
SELECT
    (:'from_ts'::timestamptz < :'to_ts'::timestamptz) AS valid_range,
    (:'to_ts'::timestamptz < now() - interval '24 hours') AS closed_range
\gset

\if :valid_range
\else
\echo error: --from must be earlier than --to
DO $$ BEGIN RAISE EXCEPTION '--from must be earlier than --to'; END $$;
\endif

\if :closed_range
\else
\echo error: --to must be at least 24 hours in the past
DO $$ BEGIN RAISE EXCEPTION '--to must be at least 24 hours in the past'; END $$;
\endif

BEGIN;
SET LOCAL TIME ZONE 'UTC';
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '15min';

-- Treat rows as duplicates only when all stored payload fields match. Keep
-- the earliest server receipt (then lowest ID); ID and serverTime are the
-- only excluded fields. PARTITION BY groups NULL values together.
CREATE TEMP TABLE position_dedupe_map ON COMMIT DROP AS
WITH ranked AS (
    SELECT
        id,
        deviceid,
        first_value(id) OVER duplicate_order AS keep_id,
        row_number() OVER duplicate_order AS duplicate_rank
    FROM tc_positions
    WHERE fixtime >= (:'from_ts'::timestamptz AT TIME ZONE 'UTC')
      AND fixtime < (:'to_ts'::timestamptz AT TIME ZONE 'UTC')
      AND (:'device_id'::bigint = 0 OR deviceid = :'device_id'::bigint)
    WINDOW duplicate_order AS (
        PARTITION BY
            deviceid, protocol, devicetime, fixtime, valid,
            latitude, longitude, altitude, speed, course, address,
            accuracy, network, attributes
        ORDER BY servertime, id
    )
)
SELECT id AS duplicate_id, keep_id, deviceid
FROM ranked
WHERE duplicate_rank > 1;

SELECT deviceid,
       count(DISTINCT keep_id)::bigint AS duplicate_groups,
       count(*)::bigint AS extra_rows
FROM position_dedupe_map
GROUP BY deviceid
ORDER BY deviceid;

SELECT count(*)::bigint AS candidate_rows FROM position_dedupe_map \gset
SELECT count(*)::bigint AS event_references
FROM tc_events e
JOIN position_dedupe_map m ON m.duplicate_id = e.positionid \gset
SELECT count(*)::bigint AS current_position_references
FROM tc_devices d
JOIN position_dedupe_map m ON m.duplicate_id = d.positionid \gset
SELECT count(*)::bigint AS motion_position_references
FROM tc_devices d
JOIN position_dedupe_map m ON m.duplicate_id = d.motionpositionid \gset

\echo Candidate duplicate rows: :candidate_rows
\echo Event references to be repointed: :event_references
\echo Current-device position references to be repointed: :current_position_references
\echo Device motion-position references to be repointed: :motion_position_references

\if :apply
    SELECT (:'candidate_rows'::bigint <= :'max_delete'::bigint) AS under_delete_limit \gset
\if :under_delete_limit
\else
\echo error: candidate count exceeds --max-delete; no rows were changed
ROLLBACK;
DO $$ BEGIN RAISE EXCEPTION 'candidate count exceeds --max-delete'; END $$;
\endif

-- Acquire write-blocking locks only after the candidate scan and limit check.
-- References are re-read under these locks in the transaction below.
LOCK TABLE tc_devices, tc_events, tc_positions IN SHARE ROW EXCLUSIVE MODE;

    DO $$
    DECLARE
        expected_rows bigint;
        updated_events bigint;
        updated_positions bigint;
        updated_motion_positions bigint;
        deleted_rows bigint;
    BEGIN
        SELECT count(*) INTO expected_rows FROM pg_temp.position_dedupe_map;

        IF EXISTS (
            SELECT 1
            FROM pg_temp.position_dedupe_map m
            LEFT JOIN tc_positions duplicate ON duplicate.id = m.duplicate_id
            LEFT JOIN tc_positions keep ON keep.id = m.keep_id
            WHERE duplicate.id IS NULL
               OR keep.id IS NULL
               OR ROW(
                    duplicate.deviceid, duplicate.protocol, duplicate.devicetime, duplicate.fixtime,
                    duplicate.valid, duplicate.latitude, duplicate.longitude, duplicate.altitude,
                    duplicate.speed, duplicate.course, duplicate.address, duplicate.accuracy,
                    duplicate.network, duplicate.attributes
               ) IS DISTINCT FROM ROW(
                    keep.deviceid, keep.protocol, keep.devicetime, keep.fixtime,
                    keep.valid, keep.latitude, keep.longitude, keep.altitude,
                    keep.speed, keep.course, keep.address, keep.accuracy,
                    keep.network, keep.attributes
               )
        ) THEN
            RAISE EXCEPTION 'A duplicate candidate changed or its canonical row is missing; aborting';
        END IF;

        UPDATE tc_events e
        SET positionid = m.keep_id
        FROM pg_temp.position_dedupe_map m
        WHERE e.positionid = m.duplicate_id;
        GET DIAGNOSTICS updated_events = ROW_COUNT;

        UPDATE tc_devices d
        SET positionid = m.keep_id
        FROM pg_temp.position_dedupe_map m
        WHERE d.positionid = m.duplicate_id;
        GET DIAGNOSTICS updated_positions = ROW_COUNT;

        UPDATE tc_devices d
        SET motionpositionid = m.keep_id
        FROM pg_temp.position_dedupe_map m
        WHERE d.motionpositionid = m.duplicate_id;
        GET DIAGNOSTICS updated_motion_positions = ROW_COUNT;

        DELETE FROM tc_positions p
        USING pg_temp.position_dedupe_map m
        WHERE p.id = m.duplicate_id;
        GET DIAGNOSTICS deleted_rows = ROW_COUNT;

        IF deleted_rows <> expected_rows THEN
            RAISE EXCEPTION 'Expected to delete % rows, deleted %; aborting', expected_rows, deleted_rows;
        END IF;

        IF EXISTS (
            SELECT 1 FROM tc_events e
            JOIN pg_temp.position_dedupe_map m ON m.duplicate_id = e.positionid
        ) OR EXISTS (
            SELECT 1 FROM tc_devices d
            JOIN pg_temp.position_dedupe_map m ON m.duplicate_id = d.positionid
        ) OR EXISTS (
            SELECT 1 FROM tc_devices d
            JOIN pg_temp.position_dedupe_map m ON m.duplicate_id = d.motionpositionid
        ) THEN
            RAISE EXCEPTION 'A reference still points to a duplicate position; aborting';
        END IF;

        RAISE NOTICE 'Repointed % event references, % current-position references, and % motion-position references; deleted % duplicate positions',
            updated_events, updated_positions, updated_motion_positions, deleted_rows;
    END
    $$;

    COMMIT;
\echo Cleanup committed.
\else
    ROLLBACK;
\echo Dry run only; no rows were changed.
\endif
