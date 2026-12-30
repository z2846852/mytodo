"""These synthetic accessibility trees check the smoke harness, not the product UI."""
import unittest
from xml.etree import ElementTree as ET
from qa_todo_ui import find


class SelectorTest(unittest.TestCase):
    def test_visible_but_disabled_retired_entry_is_not_reported_absent(self):
        retired = ET.Element("node", {"text": "茧房", "enabled": "false"})
        disabled_only = [retired]
        self.assertIs(find(disabled_only, ["茧房", "旧线索"]), retired)
        self.assertIsNone(find(disabled_only, "茧房", enabled_only=True))

    def test_tap_chooses_enabled_match_but_absent_is_still_absent(self):
        disabled = ET.Element("node", {"content-desc":"添加待办", "enabled":"false"})
        active = ET.Element("node", {"content-desc":"添加待办", "enabled":"true"})
        self.assertIs(find([disabled, active], "添加待办", "content-desc", enabled_only=True), active)
        self.assertIsNone(find([disabled, active], "不存在"))


if __name__ == "__main__":
    unittest.main()
