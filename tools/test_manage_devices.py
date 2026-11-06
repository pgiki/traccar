import unittest

from tools.manage_devices import (
    ToolError,
    canonical_source_url,
    make_plan,
    normalize_unique_id,
    parse_csv,
)


class ParseCsvTest(unittest.TestCase):
    def test_google_export_url_is_converted_to_csv(self):
        source = "https://doc-00-24-sheets.googleusercontent.com/export/file?format=xlsx&id=abc123&gid=42"
        self.assertEqual(
            canonical_source_url(source),
            "https://docs.google.com/spreadsheets/d/abc123/export?format=csv&gid=42",
        )

    def test_internal_fields_are_ignored_and_attributes_are_parsed(self):
        rows = parse_csv(
            "uniqueId,name,model,_contact_name,attr__gender,attr__profile,group__name\n"
            "352503097854563,ELCT-A-01,All Rounder,private,F,Clinician,ELCT\n"
        )
        self.assertEqual(rows[0]["uniqueId"], "352503097854563")
        self.assertEqual(rows[0]["properties"], {"name": "ELCT-A-01", "model": "All Rounder"})
        self.assertEqual(rows[0]["attributes"], {"gender": "F", "profile": "Clinician"})
        self.assertEqual(rows[0]["groupName"], "ELCT")

    def test_blank_values_are_skipped_and_numeric_ids_are_normalized(self):
        rows = parse_csv("uniqueId,name,contact\n352503097854563.0,,\n")
        self.assertEqual(rows[0]["uniqueId"], "352503097854563")
        self.assertEqual(rows[0]["properties"], {})

    def test_duplicate_unique_id_is_rejected(self):
        with self.assertRaisesRegex(ToolError, "duplicate uniqueId"):
            parse_csv("uniqueId,name\n123,A\n123,B\n")

    def test_unknown_non_internal_column_is_rejected(self):
        with self.assertRaisesRegex(ToolError, "unsupported device field"):
            parse_csv("uniqueId,custom\n123,value\n")


class PlanTest(unittest.TestCase):
    def test_missing_attributes_are_created_and_other_attributes_preserved(self):
        rows = parse_csv("uniqueId,name,attr__gender,group__name\n123,New name,F,Group\n")
        devices = [{"id": 7, "uniqueId": "123", "name": "Old name", "attributes": {"keep": 4}}]
        groups = [{"id": 9, "name": "Group"}]
        plan, issues = make_plan(rows, devices, groups)
        self.assertEqual(issues, [])
        self.assertEqual(plan[0]["after"]["name"], "New name")
        self.assertEqual(plan[0]["after"]["groupId"], 9)
        self.assertEqual(plan[0]["after"]["attributes"], {"keep": 4, "gender": "F"})

    def test_null_attributes_are_handled(self):
        rows = parse_csv("uniqueId,attr__gender\n123,F\n")
        plan, issues = make_plan(rows, [{"id": 7, "uniqueId": "123", "attributes": None}], [])
        self.assertEqual(issues, [])
        self.assertEqual(plan[0]["after"]["attributes"], {"gender": "F"})

    def test_missing_or_ambiguous_group_is_an_error(self):
        rows = parse_csv("uniqueId,group__name\n123,Group\n")
        _, issues = make_plan(rows, [{"id": 7, "uniqueId": "123"}], [])
        self.assertIn("group 'Group' is not found", issues[0])

        _, issues = make_plan(
            rows,
            [{"id": 7, "uniqueId": "123"}],
            [{"id": 1, "name": "Group"}, {"id": 2, "name": "Group"}],
        )
        self.assertIn("group 'Group' is ambiguous", issues[0])

    def test_numeric_id_normalization_preserves_textual_ids(self):
        self.assertEqual(normalize_unique_id("3.52503097854563E14"), "352503097854563")
        self.assertEqual(normalize_unique_id("00123"), "00123")
        self.assertEqual(normalize_unique_id("bike-001"), "bike-001")


if __name__ == "__main__":
    unittest.main()
