#!/usr/bin/env bash

set -euo pipefail

usage() {
    cat <<'EOF'
Usage: cleanup-duplicate-positions.sh --from RFC3339 --to RFC3339 [options]

Find (or remove) exact duplicate Traccar position rows in a bounded fix-time
window. Times must include a timezone, for example 2026-09-01T00:00:00Z.
The end is exclusive and must be at least 24 hours in the past.

Options:
  --device-id ID   Limit to one device (default: all devices)
  --dry-run        Report candidates only (default)
  --apply          Repoint references and delete duplicates
  --max-delete N   Refuse --apply if more than N rows match (default: 10000)
  -h, --help       Show this help

Connection settings use libpq environment variables / service files, such as
PGHOST, PGPORT, PGDATABASE, PGUSER, and PGPASSFILE. Do not put credentials in
this script or on the command line.
EOF
}

fail() {
    printf 'error: %s\n' "$1" >&2
    exit 2
}

from_ts=
to_ts=
device_id=0
apply=false
max_delete=10000
mode_selected=false

while (($#)); do
    case "$1" in
        --from)
            (($# >= 2)) || fail "--from requires a timestamp"
            from_ts=$2
            shift 2
            ;;
        --to)
            (($# >= 2)) || fail "--to requires a timestamp"
            to_ts=$2
            shift 2
            ;;
        --device-id)
            (($# >= 2)) || fail "--device-id requires an ID"
            [[ "$2" =~ ^[1-9][0-9]*$ ]] || fail "--device-id must be a positive integer"
            device_id=$2
            shift 2
            ;;
        --max-delete)
            (($# >= 2)) || fail "--max-delete requires a row count"
            [[ "$2" =~ ^[1-9][0-9]*$ ]] || fail "--max-delete must be a positive integer"
            max_delete=$2
            shift 2
            ;;
        --apply)
            $mode_selected && fail "choose either --apply or --dry-run"
            apply=true
            mode_selected=true
            shift
            ;;
        --dry-run)
            $mode_selected && fail "choose either --apply or --dry-run"
            apply=false
            mode_selected=true
            shift
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            fail "unknown option: $1 (use --help)"
            ;;
    esac
done

[[ -n "$from_ts" ]] || fail "--from is required"
[[ -n "$to_ts" ]] || fail "--to is required"

timestamp_re='^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]+)?(Z|[+-][0-9]{2}:[0-9]{2})$'
[[ "$from_ts" =~ $timestamp_re ]] || fail "--from must be RFC3339 and include a timezone"
[[ "$to_ts" =~ $timestamp_re ]] || fail "--to must be RFC3339 and include a timezone"

command -v psql >/dev/null 2>&1 || fail "psql was not found in PATH"

script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
sql_file="$script_dir/cleanup-duplicate-positions.sql"
[[ -r "$sql_file" ]] || fail "SQL file not found: $sql_file"

exec psql \
    --no-psqlrc \
    --set=ON_ERROR_STOP=1 \
    --set="from_ts=$from_ts" \
    --set="to_ts=$to_ts" \
    --set="device_id=$device_id" \
    --set="apply=$apply" \
    --set="max_delete=$max_delete" \
    --file="$sql_file"
