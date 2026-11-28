import importlib.util
import datetime
import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path


def module(name):
    spec = importlib.util.spec_from_file_location(name, Path(__file__).parents[1] / (name + ".py"))
    result = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(result)
    return result


perf = module("test-performance")
xml = module("check-e2e-results")


class MetricsTest(unittest.TestCase):
    def test_calibration_requires_four_complete_rounds_and_uses_all_six_distances(self):
        rounds = [{"ms": v} for v in (10, 12, 13, 18)]
        result = perf.calibrate(rounds)["ms"]
        self.assertEqual(12.5, result["median"])
        self.assertAlmostEqual(7.5, result["noiseP95"])
        with self.assertRaises(ValueError):
            perf.calibrate(rounds[:3])
        with self.assertRaises(ValueError):
            perf.calibrate(rounds[:3] + [{"other": 18}])

    def test_year_fixtures_include_both_ends_and_pass_the_actual_anniversary(self):
        for latest, years, oldest in (
            ("2024-02-29", 1, "2023-02-27"),
            ("2026-11-27", 5, "2021-11-26"),
            ("2026-11-27", 10, "2016-11-26"),
        ):
            end = datetime.date.fromisoformat(latest)
            count = perf.archive_days(end, years)
            self.assertEqual(oldest, (end - datetime.timedelta(days=count-1)).isoformat())

    def test_trace_inventory_requires_a_different_nonempty_file_for_every_iteration(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            trace = {"type": "PerfettoTrace", "filename": "first.perfetto-trace"}
            entry = {"name": "recordList", "profilerOutputs": [trace]}
            report = {"benchmarks": [entry]}
            with self.assertRaises(ValueError):
                perf.verify_traces(report, folder, 1)
            for invalid in (b"trace", b"\x0a\x80", b"\x0a\x03\x50\x01"):
                (folder / trace["filename"]).write_bytes(invalid)
                with self.assertRaises(ValueError):
                    perf.verify_traces(report, folder, 1)
            (folder / trace["filename"]).write_bytes(b"\x0a\x02\x50\x01")
            perf.verify_traces(report, folder, 1)
            entry["profilerOutputs"].append(trace)
            with self.assertRaises(ValueError):
                perf.verify_traces(report, folder, 2)

    def test_single_frozen_frame_is_a_failure_even_if_another_round_is_fast(self):
        key = "3654d/statsFullHistory/scrollFrozenFrames"
        self.assertEqual([key], perf.frozen_charts([{key: 0}, {key: 1}]))
        self.assertEqual([], perf.frozen_charts([{key: 0, "frameOverrunMsP99": 800}]))

    def test_chart_must_have_application_frames_from_both_interactions(self):
        report = {"benchmarks":[{"name":perf.ARCHIVE_CHART, "profilerOutputs":[
            {"type":"PerfettoTrace", "filename":"iteration0.perfetto-trace"}]}]}
        window = "INSTRUMENTATION_STATUS: perilog_chart_window=100,200,300"
        with patch.object(perf.subprocess, "run") as query:
            query.return_value.stdout = "phase,frames,maxMs,frozen\napply,4,22,0\n"
            with self.assertRaisesRegex(ValueError, "Missing app frames"):
                perf.chart_frames(report, Path("."), window, 1, "trace_processor_shell")
            query.return_value.stdout += "scroll,8,730,1\n"
            rows = perf.chart_frames(report, Path("."), window, 1, "trace_processor_shell")
            self.assertEqual([0, 1], [row["frozen"] for row in rows])
            with self.assertRaisesRegex(ValueError, "Invalid chart phase"):
                perf.chart_frames(report, Path("."), window.replace("200", "99"), 1, "trace_processor_shell")

    def test_archive_inventory_preserves_sizes_but_rejects_changed_seed_counts(self):
        seed = "INSTRUMENTATION_STATUS: perilog_fixture=Bundle[{rows=32, machines=30, recent=29, active=31, audit=45, receipts=2, dbBytes=900}]\n"
        report = perf.fixture_inventory(seed + seed.replace("900", "920") + "INSTRUMENTATION_STATUS: perilog_json_bytes=700\n")
        self.assertEqual([900, 920], report["dbBytes"])
        self.assertEqual([700], report["exportBytes"])
        with self.assertRaises(ValueError):
            perf.fixture_inventory(seed + seed.replace("active=31", "active=30"))

    def test_vitals_boundary_includes_equality_and_requires_repeat_in_comparisons(self):
        key = "30d/warmStart/timeToInitialDisplayMs"
        def run(ms):
            return {key: ms, "30d/warmStart/warmHomeReadyMs": 3000}
        self.assertEqual([key], perf.excessive_startups([run(2000)]))
        self.assertEqual([], perf.excessive_startups([run(2010), run(1999)]))
        self.assertEqual([key], perf.excessive_startups([run(2010), run(2000)]))

    def test_deadlines_are_signed_and_all_iterations_must_have_frames(self):
        frames = {"name":"stockHistory", "sampledMetrics":{"frameOverrunMs":{"runs":[[-8,-4],[0,4]]}}}
        result = perf.metrics({"benchmarks":[frames]}, "", ["stockHistory"], 2)
        self.assertAlmostEqual(3.4, result["stockHistory/frameOverrunMsP95"])
        frames["sampledMetrics"]["frameOverrunMs"]["runs"][0] = []
        with self.assertRaises(ValueError):
            perf.metrics({"benchmarks":[frames]}, "", ["stockHistory"], 2)

    def test_incomplete_startup_or_transaction_timing_cannot_pass(self):
        item = {"name":"hotStart", "metrics":{"timeToInitialDisplayMs":{"runs":[100]}}}
        with self.assertRaises(ValueError):
            perf.metrics({"benchmarks":[item]}, "", ["hotStart"], 1)
        with self.assertRaises(ValueError):
            perf.metrics({}, "INSTRUMENTATION_STATUS: perilog_sample=exportMs=12", ["backupRoundTrip"], 1)
        samples = "INSTRUMENTATION_STATUS: perilog_sample=exportMs=0\nINSTRUMENTATION_STATUS: perilog_sample=restoreMs=7"
        with self.assertRaises(ValueError):
            perf.metrics({}, samples, ["backupRoundTrip"], 1)

    def test_hot_resume_requires_a_real_home_probe_without_a_second_fully_drawn_event(self):
        entry = {"name":"hotStart", "metrics":{"timeToInitialDisplayMs":{"runs":[90,110]}}}
        samples = "\n".join("INSTRUMENTATION_STATUS: perilog_sample=hotHomeReadyMs="+str(v) for v in (140,160))
        actual = perf.metrics({"benchmarks":[entry]}, samples, ["hotStart"], 2)
        self.assertEqual({"hotStart/timeToInitialDisplayMs":100, "hotStart/hotHomeReadyMs":150}, actual)

    def test_reproducible_slowdown_must_exceed_measured_noise(self):
        base = [{"ms": v} for v in (10, 11, 10, 11)]
        self.assertTrue(perf.compare(base, [{"ms":20},{"ms":18}])["ms"]["regression"])
        self.assertFalse(perf.compare(base, [{"ms":20},{"ms":10}])["ms"]["regression"])
        self.assertFalse(perf.compare(base, [{"ms":11},{"ms":11}])["ms"]["regression"])
        with self.assertRaises(ValueError):
            perf.compare(base, [{"other":20},{"ms":18}])


class XmlInventoryTest(unittest.TestCase):
    target = "AppFlowTest#aboutWorksOfflineAndDarkThemeSurvivesRecreation"
    case = '<testcase classname="com.poyal.perilog.AppFlowTest" name="aboutWorksOfflineAndDarkThemeSurvivesRecreation"/>'

    def test_missing_duplicate_skipped_and_failed_results_are_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            with self.assertRaises(ValueError):
                xml.verify(folder, self.target)
            for cases in ("", self.case * 2, self.case.replace("/>", "><skipped/></testcase>"),
                          self.case.replace("/>", "><failure/></testcase>")):
                (folder/"TEST-report.xml").write_text("<testsuite>"+cases+"</testsuite>")
                with self.assertRaises(ValueError):
                    xml.verify(folder, self.target)
            (folder/"TEST-report.xml").write_text("<testsuite>"+self.case+"</testsuite>")
            self.assertEqual(1, xml.verify(folder, self.target))
