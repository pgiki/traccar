# Cleaning exact duplicate Traccar positions

`cleanup-duplicate-positions.sh` uses the PostgreSQL `psql` client already
available on the server. It does not add a runtime dependency or use the
Turf-based `gps-normalize` utility, which is intended for display-oriented
track cleanup rather than database deletion.

## What counts as a duplicate

Rows are grouped by device, protocol, device/fix times, validity, coordinates,
altitude, speed, course, address, accuracy, network, and attributes. Only
`id` and `servertime` may differ. The earliest `servertime` (then lowest `id`)
is retained. Event and device references are repointed to that retained row
before duplicate rows are deleted; event records themselves are not deleted.

This intentionally does **not** remove rows merely because they share a fix
time, coordinates, or a stationary location. Those rows can carry distinct
telemetry and may be meaningful. Use `gps-normalize` for a reviewable,
non-destructive visualization of jitter or overly dense tracks.

## Configure the database connection

Use standard libpq configuration (`PGHOST`, `PGPORT`, `PGDATABASE`, `PGUSER`,
and preferably `PGPASSFILE` or a libpq service file). Keep credentials out of
the command line and repository. The utility never reads `traccar.xml` or
prints credentials.

## Dry-run first

The end time is exclusive, timestamps must include a timezone, and the range
must end at least 24 hours in the past. The script defaults to dry-run:

```sh
tools/cleanup-duplicate-positions.sh \
  --from 2026-09-01T00:00:00Z \
  --to 2026-09-02T00:00:00Z \
  --device-id 2
```

Omit `--device-id` to inspect all devices. Review the per-device counts and
reference counts before proceeding. The default apply guard refuses to delete
more than 10,000 rows; adjust it only after reviewing the dry-run:

```sh
tools/cleanup-duplicate-positions.sh \
  --from 2026-09-01T00:00:00Z \
  --to 2026-09-02T00:00:00Z \
  --device-id 2 \
  --max-delete 10000 \
  --apply
```

## Production precautions

- Take and verify a restorable database backup before `--apply`. The utility
  updates position references in `tc_events` and `tc_devices` as well as
  deleting from `tc_positions`.
- Start with a small historical window and verify routes, reports, event
  links, and row counts before expanding to larger ranges.
- `--apply` runs in a transaction, uses a five-second lock
  timeout and a 15-minute statement timeout, and rolls back if reference,
  payload, or deletion-count checks fail. It takes write-blocking locks on the
  three affected tables only after candidate scanning and the delete-limit
  check; run off-peak or briefly pause Traccar ingestion during that final
  apply phase. New rows arriving during the scan are left for a later run.
- The operation is idempotent. Re-running a completed window should report
  no additional exact duplicates.
