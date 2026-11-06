# Managing devices from a spreadsheet

`manage_devices.py` matches existing Traccar devices by `uniqueId`, previews
changes by default, and can update device fields and attributes through the
Traccar REST API. It uses Python's standard library only.

## Spreadsheet conventions

- `uniqueId` is required and is used only to find the existing device.
- Columns whose names start with `_` are ignored.
- `attr__name` columns update individual keys in the device's `attributes`
  object. Existing attributes are preserved; absent/null attributes are treated
  as an empty object. Blank cells are ignored, not used to clear a value.
- `group__name` resolves an exact group name to Traccar's `groupId`. The name
  must match exactly one visible group.
- Other supported columns are `name`, `phone`, `model`, `contact`, `category`,
  `calendarId`, `disabled`, `expirationTime`, and `groupId`. Unknown columns
  cause a validation error rather than being silently discarded.
- A row must match exactly one existing device. The tool never creates or
  deletes devices.

## Dry run and apply

The source can be a local UTF-8 CSV or a Google Sheets URL that the current
machine can access. Google Sheets links are converted to CSV export links.
Set an API token in the environment; it is never printed or written to disk.

```sh
export IOT_LIVE_TOKEN='...'

# Preview only (the default); no device changes are made
python3 tools/manage_devices.py --source 'https://docs.google.com/spreadsheets/d/SHEET_ID/edit'

# Apply only after reviewing the preview. The backup path must be new.
python3 tools/manage_devices.py \
  --source 'https://docs.google.com/spreadsheets/d/SHEET_ID/edit' \
  --apply --backup ./device-backup-before-update.json
```

The default server is `https://iot.fikachu.com`; use `--server` for another
Traccar instance. Apply writes a mode-0600 JSON backup of each changed device
before sending any updates. A batch of API updates is not transactional: if a
request fails partway through, the tool reports how many devices were updated
and where the original values were backed up. Store the backup securely because
device records may contain personal information.

Run the built-in tests with:

```sh
python3 -m unittest tools/test_manage_devices.py
```
