from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
import zipfile


ROOT = Path(__file__).resolve().parents[1]
EXAMPLES = ROOT / "examples"


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)

    def gate(self, target=None, control=None, candidate=None, report=None):
        args = [
            "--contract", EXAMPLES / "reconciled-settlements.toml",
            "--baseline", EXAMPLES / "baseline.csv",
            "--control", control or EXAMPLES / "control.json",
            candidate or EXAMPLES / "candidate.csv",
        ]
        if target:
            args.extend(["--release", target])
        if report:
            args.extend(["--report", report])
        return subprocess.run([sys.executable, "-m", "datagate", *args],
                              cwd=ROOT, capture_output=True, check=False)

    def verify(self, path):
        return subprocess.run([sys.executable, "-m", "datagate", "verify", path],
                              cwd=self.directory, env={**os.environ, "PYTHONPATH": str(ROOT)},
                              capture_output=True, check=False)

    def test_good_control_and_bundle_replay_are_deterministic(self):
        first = self.directory / "initial.zip"
        second = self.directory / "repeated.zip"
        result = self.gate(first)
        self.assertEqual(result.returncode, 0, result.stderr)
        report = json.loads(result.stdout)
        groups = {row["group"]: row for row in report["reconciliation"]["groups"]}
        self.assertEqual((groups["CNY"]["actual_rows"], groups["CNY"]["actual_amount"]), (5, "474.19"))
        self.assertEqual((groups["HKD"]["actual_rows"], groups["HKD"]["actual_amount"]), (4, "817.40"))
        self.assertEqual(self.gate(second).returncode, 0)
        self.assertEqual(first.read_bytes(), second.read_bytes())
        self.assertEqual(self.gate(first).returncode, 0)
        replay = self.verify(first)
        self.assertEqual(replay.returncode, 0, replay.stderr)
        evidence = json.loads(replay.stdout)
        self.assertEqual(evidence["outcome"], "verified")
        self.assertEqual(evidence["bundle_sha256"], hashlib.sha256(first.read_bytes()).hexdigest())

    def test_same_row_count_can_fail_amount_reconciliation(self):
        target = self.directory / "rejected.zip"
        result = self.gate(target, EXAMPLES / "control-hkd-mismatch.json")
        self.assertEqual(result.returncode, 1)
        report = json.loads(result.stdout)
        self.assertEqual(report["candidate"]["findings"], [])
        self.assertTrue(report["row_drift"]["passed"])
        self.assertFalse(report["reconciliation"]["passed"])
        hkd = next(group for group in report["reconciliation"]["groups"] if group["group"] == "HKD")
        self.assertEqual(hkd["delta"], "-5.00")
        self.assertEqual(hkd["expected_rows"], hkd["actual_rows"])
        self.assertFalse(target.exists())

    def test_byte_binding_rejects_reordered_rows_with_identical_amounts(self):
        original = (EXAMPLES / "candidate.csv").read_bytes().splitlines()
        candidate = self.directory / "reordered.csv"
        candidate.write_bytes(b"\n".join([original[0], *reversed(original[1:])]) + b"\n")
        result = self.gate(candidate=candidate)
        self.assertEqual(result.returncode, 1)
        check = json.loads(result.stdout)["reconciliation"]
        self.assertFalse(check["binding_matches"])
        self.assertTrue(all(group["passed"] for group in check["groups"]))

    def test_invalid_control_and_missing_group(self):
        original = (EXAMPLES / "control.json").read_text(encoding="utf-8")
        control = self.directory / "control.json"
        control.write_text(original.replace('"version": 1', '"version": 1, "version": 1'), encoding="utf-8")
        self.assertEqual(self.gate(control=control).returncode, 2)
        data = json.loads(original)
        data["totals"].pop()
        control.write_text(json.dumps(data), encoding="utf-8")
        result = self.gate(control=control)
        self.assertEqual(result.returncode, 1)
        hkd = next(group for group in json.loads(result.stdout)["reconciliation"]["groups"] if group["group"] == "HKD")
        self.assertIsNone(hkd["expected_amount"])
        self.assertEqual(hkd["actual_amount"], "817.40")

    def test_modified_reports_and_extra_members_fail_replay(self):
        original = self.directory / "original.zip"
        self.assertEqual(self.gate(original).returncode, 0)
        with zipfile.ZipFile(original) as archive:
            members = {item.filename: archive.read(item) for item in archive.infolist()}
        for changes in [{"report.json": b"{}"}, {"extra.txt": b"unexpected"}]:
            with self.subTest(changes=changes):
                modified = self.directory / "modified.zip"
                with zipfile.ZipFile(modified, "w") as archive:
                    for filename, data in (members | changes).items():
                        archive.writestr(filename, data)
                self.assertEqual(self.verify(modified).returncode, 1)

    def test_release_path_supports_concurrent_identical_writes_and_preserves_a_different_file(self):
        concurrent = self.directory / "concurrent.zip"
        with ThreadPoolExecutor(max_workers=2) as pool:
            attempts = list(pool.map(self.gate, [concurrent, concurrent]))
        self.assertEqual([attempt.returncode for attempt in attempts], [0, 0])
        self.assertEqual(self.verify(concurrent).returncode, 0)
        occupied = self.directory / "occupied.zip"
        occupied.write_bytes(b"another delivery")
        self.assertEqual(self.gate(occupied).returncode, 2)
        self.assertEqual(occupied.read_bytes(), b"another delivery")

    def test_release_failure_does_not_create_or_replace_an_accepted_report(self):
        release = self.directory / "occupied.zip"
        release.write_bytes(b"previous delivery")
        report = self.directory / "report.json"
        self.assertEqual(self.gate(release, report=report).returncode, 2)
        self.assertFalse(report.exists())
        report.write_bytes(b"previous report")
        self.assertEqual(self.gate(release, report=report).returncode, 2)
        self.assertEqual(report.read_bytes(), b"previous report")
        self.assertEqual(set(self.directory.iterdir()), {release, report})

    def test_both_outputs_are_written_after_success_and_zip_contains_the_same_report(self):
        release = self.directory / "accepted.zip"
        report = self.directory / "report.json"
        self.assertEqual(self.gate(release, report=report).returncode, 0)
        with zipfile.ZipFile(release) as archive:
            self.assertEqual(archive.read("report.json"), report.read_bytes())
        self.assertEqual(self.verify(release).returncode, 0)

    def test_inaccessible_report_location_stops_publication(self):
        release = self.directory / "accepted.zip"
        for report in (self.directory, self.directory / "missing" / "report.json"):
            with self.subTest(report=report):
                self.assertEqual(self.gate(release, report=report).returncode, 2)
                self.assertFalse(release.exists())


if __name__ == "__main__":
    unittest.main()
