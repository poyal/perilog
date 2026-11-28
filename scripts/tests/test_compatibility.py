import importlib.util
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location("compatibility", Path(__file__).parents[1] / "test-compatibility.py")
compatibility = importlib.util.module_from_spec(spec)
spec.loader.exec_module(compatibility)


def transcript(names, codes=None, completion=True):
    text = ""
    for name, code in zip(names, codes or [0] * len(names)):
        for status in [1, code]:
            text += f"INSTRUMENTATION_STATUS: class=example.FlowTest\nINSTRUMENTATION_STATUS: test={name}\nINSTRUMENTATION_STATUS_CODE: {status}\n"
    if completion:
        text += f"\nOK ({len(names)} tests)\nINSTRUMENTATION_CODE: -1\n"
    return text


class ResultValidationTest(unittest.TestCase):
    def test_calendar_accepts_only_effective_allow(self):
        for op in ("READ_CALENDAR", "WRITE_CALENDAR"):
            for state in (op + ": allow; time=+2s", "No operations.\nDefault mode: allow"):
                self.assertTrue(compatibility.calendar_allowed(op, state))
            for state in ("", op + ": ignore", op + ": deny\nDefault mode: allow",
                          "OTHER: allow", "No operations.\nDefault mode: default"):
                self.assertFalse(compatibility.calendar_allowed(op, state))

    def test_zero_tests_and_inconsistent_summary_fail(self):
        self.assertEqual("FAIL", compatibility.parse_instrumentation(transcript([]), set(), 0)["status"])
        self.assertEqual("FAIL", self.report(transcript(["first", "second"]).replace("2 tests", "1 test"))["status"])

    def report(self, output, code=0):
        return compatibility.parse_instrumentation(output, {("example.FlowTest", "first"), ("example.FlowTest", "second")}, code)

    def test_all_expected_tests_must_finish_successfully(self):
        self.assertEqual("PASS", self.report(transcript(["first", "second"]))["status"])

    def test_adb_zero_does_not_hide_a_crash(self):
        report = self.report(transcript(["first"], completion=False) + "INSTRUMENTATION_RESULT: shortMsg=Process crashed.\n")
        self.assertEqual("FAIL", report["status"])
        self.assertEqual([("example.FlowTest", "second")], report["missing"])

    def test_missing_unexpected_duplicate_and_empty_results_fail(self):
        for names in [[], ["first"], ["first", "third"], ["first", "second", "second"]]:
            with self.subTest(names=names):
                self.assertEqual("FAIL", self.report(transcript(names))["status"])

    def test_errors_failures_ignored_and_assumptions_fail(self):
        for code in [-1, -2, -3, -4]:
            with self.subTest(code=code):
                self.assertEqual("FAIL", self.report(transcript(["first", "second"], [0, code]))["status"])

    def test_failed_command_and_missing_completion_fail(self):
        self.assertEqual("FAIL", self.report(transcript(["first", "second"]), 1)["status"])
        self.assertEqual("FAIL", self.report(transcript(["first", "second"], completion=False))["status"])

    def test_widget_progress_status_is_not_a_finished_test(self):
        progress = "INSTRUMENTATION_STATUS: adaptive_case=LIGHT 148x156\nINSTRUMENTATION_STATUS_CODE: 0\n"
        self.assertEqual("PASS", self.report(progress + transcript(["first", "second"]))["status"])
        self.assertEqual("FAIL", self.report(progress)["status"])

    def test_junit_consumers_can_read_numeric_error_counts(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "tests.xml"
            for completed, errors in ((True, 0), (False, 1)):
                report = self.report(transcript(["first", "second"], completion=completed))
                compatibility.write_junit(path, report)
                self.assertEqual(errors, int(ET.parse(path).getroot().get("errors")))

    def test_core_selection_is_a_nonempty_subset_of_full_source_inventory(self):
        core = compatibility.expected_tests(compatibility.CORE)
        full = compatibility.expected_tests(compatibility.FULL)
        self.assertTrue(core)
        self.assertLess(core, full)
        self.assertLess(compatibility.expected_tests(compatibility.LAYOUT), full)
        self.assertLess(compatibility.expected_tests(compatibility.READABILITY), full)
        source = compatibility.ROOT / "app/src/androidTest/java/com/poyal/perilog"
        suites = {p.stem for p in source.glob("*Test.kt")}
        self.assertEqual(suites, set(compatibility.FULL) | {"CalendarPermissionFlowTest"})


if __name__ == "__main__":
    unittest.main()
