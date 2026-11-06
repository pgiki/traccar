#!/usr/bin/env python3
"""Update Traccar devices from a CSV or Google Sheets export."""

import argparse
import copy
import csv
import datetime as dt
import decimal
import io
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from collections import defaultdict
from pathlib import Path


DEFAULT_SERVER = "https://iot.fikachu.com"
TOKEN_ENV = "IOT_LIVE_TOKEN"
DEVICE_FIELDS = {
    "name",
    "phone",
    "model",
    "contact",
    "category",
    "calendarId",
    "disabled",
    "expirationTime",
    "groupId",
}
INTEGER_FIELDS = {"calendarId", "groupId"}


class ToolError(Exception):
    """An actionable input, API, or validation error."""


def canonical_source_url(source):
    """Turn Google Sheets/Sheets-export URLs into an ordinary CSV export URL."""
    parsed = urllib.parse.urlparse(source)
    host = (parsed.hostname or "").lower()
    if host != "docs.google.com" and not host.endswith(".googleusercontent.com"):
        return source

    query = urllib.parse.parse_qs(parsed.query)
    sheet_id = (query.get("id") or [None])[0]
    if not sheet_id:
        match = re.search(r"/spreadsheets/d/([^/]+)", parsed.path)
        if match:
            sheet_id = match.group(1)
    if not sheet_id:
        return source

    params = {"format": "csv"}
    gid = (query.get("gid") or [None])[0]
    if gid:
        params["gid"] = gid
    return "https://docs.google.com/spreadsheets/d/{}/export?{}".format(
        urllib.parse.quote(sheet_id, safe=""), urllib.parse.urlencode(params)
    )


def read_source(source):
    """Read a local CSV or fetch a CSV from HTTP(S)."""
    parsed = urllib.parse.urlparse(source)
    if parsed.scheme in {"http", "https"}:
        url = canonical_source_url(source)
        request = urllib.request.Request(url, headers={"User-Agent": "traccar-device-manager/1.0"})
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                raw = response.read()
        except urllib.error.HTTPError as error:
            raise ToolError(f"Could not download CSV source (HTTP {error.code})") from error
        except (urllib.error.URLError, TimeoutError) as error:
            raise ToolError("Could not download CSV source (network or permission error)") from error
    else:
        try:
            raw = Path(source).read_bytes()
        except OSError as error:
            raise ToolError(f"Could not read source file: {error}") from error

    try:
        text = raw.decode("utf-8-sig")
    except UnicodeDecodeError as error:
        raise ToolError("Source must be a UTF-8 CSV file or Google Sheets CSV export") from error
    return text


def normalize_unique_id(value):
    """Normalize spreadsheet numeric IDs without changing textual IDs."""
    value = (value or "").strip()
    if not value:
        return ""
    if re.fullmatch(r"\d+", value):
        return value
    try:
        number = decimal.Decimal(value)
        if number.is_finite() and number == number.to_integral_value():
            return format(number.to_integral_value(), "f")
    except decimal.InvalidOperation:
        pass
    return value


def parse_integer(field, value, line_number):
    try:
        number = decimal.Decimal(value)
        if not number.is_finite() or number != number.to_integral_value():
            raise decimal.InvalidOperation
        result = int(number)
    except (decimal.InvalidOperation, ValueError, OverflowError) as error:
        raise ToolError(f"CSV row {line_number}: {field} must be an integer") from error
    if result < 0:
        raise ToolError(f"CSV row {line_number}: {field} cannot be negative")
    return result


def parse_boolean(field, value, line_number):
    normalized = value.lower()
    if normalized in {"true", "1", "yes"}:
        return True
    if normalized in {"false", "0", "no"}:
        return False
    raise ToolError(f"CSV row {line_number}: {field} must be true/false, yes/no, or 1/0")


def parse_csv(text):
    reader = csv.DictReader(io.StringIO(text, newline=""))
    if not reader.fieldnames:
        raise ToolError("CSV is empty or has no header row")

    headers = [header.strip() if header else "" for header in reader.fieldnames]
    nonempty_headers = [header for header in headers if header]
    if len(nonempty_headers) != len(set(nonempty_headers)):
        raise ToolError("CSV contains duplicate column names")
    if "uniqueId" not in headers:
        raise ToolError("CSV must contain a uniqueId column")

    rows = []
    seen_ids = set()
    for line_number, source_row in enumerate(reader, start=2):
        row = {
            header: (source_row.get(original) or "").strip()
            for original, header in zip(reader.fieldnames, headers)
            if header
        }
        if not any(row.values()):
            continue

        unique_id = normalize_unique_id(row.get("uniqueId"))
        if not unique_id:
            raise ToolError(f"CSV row {line_number}: uniqueId is required")
        if unique_id in seen_ids:
            raise ToolError(f"CSV row {line_number}: duplicate uniqueId {unique_id!r}")
        seen_ids.add(unique_id)

        properties = {}
        attributes = {}
        group_name = None
        for field, raw_value in row.items():
            if field == "uniqueId" or field.startswith("_") or not raw_value:
                continue
            if field == "group__name":
                group_name = raw_value
                continue
            if field.startswith("attr__"):
                key = field[len("attr__"):]
                if not key:
                    raise ToolError(
                        f"CSV row {line_number}: attr__ must be followed by an attribute name"
                    )
                attributes[key] = raw_value
                continue
            if field not in DEVICE_FIELDS:
                raise ToolError(f"CSV row {line_number}: unsupported device field {field!r}")
            if field in INTEGER_FIELDS:
                properties[field] = parse_integer(field, raw_value, line_number)
            elif field == "disabled":
                properties[field] = parse_boolean(field, raw_value, line_number)
            else:
                properties[field] = raw_value

        rows.append(
            {
                "line": line_number,
                "uniqueId": unique_id,
                "properties": properties,
                "attributes": attributes,
                "groupName": group_name,
            }
        )

    if not rows:
        raise ToolError("CSV contains no device rows")
    return rows


def make_plan(rows, devices, groups):
    devices_by_unique_id = defaultdict(list)
    for device in devices:
        devices_by_unique_id[normalize_unique_id(device.get("uniqueId"))].append(device)

    groups_by_name = defaultdict(list)
    for group in groups:
        if group.get("name") is not None:
            groups_by_name[group["name"]].append(group)

    issues = []
    plan = []
    used_device_ids = set()
    for row in rows:
        matches = devices_by_unique_id.get(row["uniqueId"], [])
        if len(matches) != 1:
            reason = "not found" if not matches else "matched multiple devices"
            issues.append(f"CSV row {row['line']}: uniqueId {row['uniqueId']!r} {reason}")
            continue

        device = matches[0]
        device_id = device.get("id")
        if device_id in used_device_ids:
            issues.append(f"CSV row {row['line']}: device ID {device_id} is listed more than once")
            continue
        used_device_ids.add(device_id)

        after = copy.deepcopy(device)
        fields = []
        for field, value in row["properties"].items():
            if after.get(field) != value:
                after[field] = value
                fields.append(field)

        if row["groupName"]:
            group_matches = groups_by_name.get(row["groupName"], [])
            if len(group_matches) != 1:
                reason = "not found" if not group_matches else "ambiguous"
                issues.append(
                    f"CSV row {row['line']}: group {row['groupName']!r} is {reason}"
                )
                continue
            group_id = group_matches[0]["id"]
            if after.get("groupId", 0) != group_id:
                after["groupId"] = group_id
                fields.append("groupId")

        if row["attributes"]:
            current_attributes = after.get("attributes") or {}
            if not isinstance(current_attributes, dict):
                issues.append(
                    f"CSV row {row['line']}: device attributes are not a JSON object"
                )
                continue
            merged_attributes = copy.deepcopy(current_attributes)
            changed_attribute = False
            for key, value in row["attributes"].items():
                if merged_attributes.get(key) != value:
                    merged_attributes[key] = value
                    changed_attribute = True
            if changed_attribute:
                after["attributes"] = merged_attributes
                fields.append("attributes")
        plan.append(
            {
                "line": row["line"],
                "uniqueId": row["uniqueId"],
                "id": device_id,
                "name": after.get("name") or device.get("name") or "(unnamed)",
                "fields": fields,
                "before": copy.deepcopy(device),
                "after": after,
            }
        )

    return plan, issues


def api_request(server, token, method, path, body=None):
    data = None if body is None else json.dumps(body).encode("utf-8")
    headers = {
        "Authorization": f"Bearer {token}",
        "Accept": "application/json",
    }
    if data is not None:
        headers["Content-Type"] = "application/json"
    request = urllib.request.Request(
        server.rstrip("/") + "/api/" + path.lstrip("/"),
        data=data,
        headers=headers,
        method=method,
    )
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            content = response.read()
    except urllib.error.HTTPError as error:
        raise ToolError(f"API {method} {path} failed with HTTP {error.code}") from error
    except (urllib.error.URLError, TimeoutError) as error:
        raise ToolError(f"API {method} {path} failed: {error}") from error
    if not content:
        return None
    try:
        return json.loads(content)
    except json.JSONDecodeError as error:
        raise ToolError(f"API {method} {path} returned invalid JSON") from error


def write_backup(path, plan, server):
    backup_path = Path(path)
    backup_path.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "server": server,
        "createdAt": dt.datetime.now(dt.timezone.utc).isoformat(),
        "devices": [{"id": item["id"], "device": item["before"]} for item in plan],
    }
    try:
        fd = os.open(backup_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as backup_file:
            json.dump(payload, backup_file, ensure_ascii=False, indent=2)
            backup_file.write("\n")
    except FileExistsError as error:
        raise ToolError(f"Backup file already exists: {backup_path}") from error
    except OSError as error:
        raise ToolError(f"Could not write backup file {backup_path}: {error}") from error


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Update existing Traccar devices from a CSV or Google Sheets export."
    )
    parser.add_argument("--source", required=True, help="CSV path or Google Sheets URL")
    parser.add_argument(
        "--server", default=DEFAULT_SERVER, help=f"Traccar API root (default: {DEFAULT_SERVER})"
    )
    parser.add_argument("--apply", action="store_true", help="write updates (default is dry-run)")
    parser.add_argument("--backup", help="new JSON backup path; required with --apply")
    args = parser.parse_args(argv)

    try:
        if args.apply and not args.backup:
            raise ToolError("--backup PATH is required with --apply")
        token = os.environ.get(TOKEN_ENV)
        if not token:
            raise ToolError(f"Set {TOKEN_ENV} in the environment (token is never printed)")

        rows = parse_csv(read_source(args.source))
        devices = api_request(args.server, token, "GET", "devices?all=true")
        groups = api_request(args.server, token, "GET", "groups?all=true")
        if not isinstance(devices, list) or not isinstance(groups, list):
            raise ToolError("Traccar API returned an unexpected devices/groups response")
        plan, issues = make_plan(rows, devices, groups)
        if issues:
            for issue in issues:
                print(f"error: {issue}", file=sys.stderr)
            raise ToolError("No updates applied; resolve all matching/group errors and retry")

        changed = [item for item in plan if item["fields"]]
        print(f"Matched {len(plan)} spreadsheet rows; {len(changed)} device(s) need updates.")
        for item in changed:
            print(
                f"  row {item['line']}: device {item['id']} ({item['name']}) — "
                f"{', '.join(item['fields'])}"
            )

        if not args.apply:
            print(
                "Dry run only; no changes made. "
                "Re-run with --apply --backup <new-file> to update."
            )
            return 0
        if not changed:
            print("All devices already match the spreadsheet; nothing to apply.")
            return 0

        write_backup(args.backup, changed, args.server)
        print(f"Pre-update device backup written to {args.backup}.")
        applied = 0
        try:
            for item in changed:
                api_request(args.server, token, "PUT", f"devices/{item['id']}", item["after"])
                applied += 1
        except ToolError as error:
            raise ToolError(
                f"{error}; {applied} device(s) were already updated. Original values are in {args.backup}"
            ) from error
        print(f"Updated {applied} device(s).")
        return 0
    except ToolError as error:
        print(f"error: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
