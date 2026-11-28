#!/usr/bin/env python3
"""Check the connected-test XML against the requested source methods."""
import argparse
from collections import Counter
import importlib.util
from pathlib import Path
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location("compatibility", Path(__file__).with_name("test-compatibility.py"))
compatibility = importlib.util.module_from_spec(spec)
spec.loader.exec_module(compatibility)


def verify(folder, targets):
    expected = compatibility.expected_tests([t.removeprefix("com.poyal.perilog.") for t in targets.split(",")])
    actual = Counter()
    for path in folder.rglob("TEST-*.xml"):
        root = ET.parse(path).getroot()
        for suite in root.iter("testsuite"):
            for field in ("failures", "errors", "skipped"):
                if int(suite.get(field, 0)) != 0:
                    raise ValueError(f"{path}: {field}={suite.get(field)}")
        for case in root.iter("testcase"):
            key = (case.get("classname"), case.get("name"))
            if any(case.find(tag) is not None for tag in ("skipped", "failure", "error")):
                raise ValueError(f"Unsuccessful test: {key}")
            actual[key] += 1
    if not expected or actual != Counter(expected):
        raise ValueError(f"Missing {sorted(expected - actual.keys())}, "
                         f"unexpected {sorted(actual.keys() - expected)}, "
                         f"duplicates {[k for k, n in actual.items() if n > 1]}")
    return len(expected)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--default-targets", action="store_true")
    parser.add_argument("folder", nargs="?", type=Path)
    parser.add_argument("targets", nargs="?")
    args = parser.parse_args()
    if args.default_targets:
        print(",".join("com.poyal.perilog." + cls for cls in compatibility.FULL))
    elif args.folder and args.targets:
        print(f"{verify(args.folder, args.targets)} expected test results verified")
    else:
        parser.error("Specify a report folder and targets, or --default-targets")
