import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest

from datagate.checks import row_drift


EXAMPLES = Path(__file__).resolve().parents[1] / "examples"
CONTRACT = EXAMPLES / "settlements.toml"
BASELINE = EXAMPLES / "baseline.csv"
PASSING = EXAMPLES / "candidate.csv"
REJECTED = EXAMPLES / "rejected.csv"


class DataGateTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)

    def run_cli(self, candidate=PASSING, *, contract=CONTRACT, baseline=BASELINE, report=None):
        args = [sys.executable, "-m", "datagate", "--contract", str(contract), str(candidate)]
        if baseline:
            args.extend(["--baseline", str(baseline)])
        if report:
            args.extend(["--report", str(report)])
        return subprocess.run(args, capture_output=True, check=False)

    def write(self, name, contents):
        path = self.directory / name
        path.write_bytes(contents)
        return path

    def test_clean_batch_is_reproducible_and_drift_is_exact(self):
        first = self.run_cli()
        self.assertEqual(first.returncode, 0, first.stderr)
        self.assertEqual(self.run_cli().stdout, first.stdout)
        report = json.loads(first.stdout)
        self.assertEqual(report["outcome"], "accepted")
        self.assertEqual(report["candidate"]["findings"], [])
        self.assertEqual(report["row_drift"]["change_percent"], "12.50")
        self.assertEqual(report["row_drift"]["baseline_rows"], 8)
        self.assertEqual(report["row_drift"]["candidate_rows"], 9)

    def test_reports_six_dirty_conditions_and_limited_lineage(self):
        result = self.run_cli(REJECTED)
        self.assertEqual(result.returncode, 1, result.stderr)
        data = json.loads(result.stdout)
        found = {issue["code"]: issue["sample_lines"] for issue in data["candidate"]["findings"]}
        self.assertEqual(found, {
            "amount_format": [4],
            "amount_out_of_range": [5],
            "duplicate_primary_key": [3],
            "invalid_date": [4],
            "outside_allowed_values": [6],
            "wrong_column_count": [8],
        })
        self.assertNotIn(b"P005", result.stdout)
        self.assertIsNone(data["row_drift"])

    def test_filters_duplicate_keys_by_both_columns(self):
        lines = BASELINE.read_bytes().splitlines()
        candidate = self.write("keys.csv", b"\n".join(lines + [lines[-1]] * 6) + b"\n")
        result = self.run_cli(candidate)
        self.assertEqual(result.returncode, 1)
        issue, = json.loads(result.stdout)["candidate"]["findings"]
        self.assertEqual(issue["code"], "duplicate_primary_key")
        self.assertEqual(issue["count"], 6)
        self.assertEqual(issue["sample_lines"], [10, 11, 12, 13, 14])

    def test_valid_rows_can_fail_volume_drift_and_exact_boundary_passes(self):
        extra = b"gateway_a,P999,2026-12-01,CNY,1.00,SETTLED\n"
        at_limit = self.write("at_limit.csv", PASSING.read_bytes() + extra)
        self.assertEqual(self.run_cli(at_limit).returncode, 0)
        over = self.write("over.csv", at_limit.read_bytes() + extra.replace(b"P999", b"P998"))
        result = self.run_cli(over)
        self.assertEqual(result.returncode, 1)
        self.assertEqual(json.loads(result.stdout)["row_drift"]["change_percent"], "37.50")
        self.assertFalse(row_drift(50_000, 50_001, 0)["passed"])
        self.assertTrue(row_drift(8, 6, 25)["passed"])

    def test_drift_from_an_explicitly_allowed_empty_baseline(self):
        empty = self.write("zero.csv", BASELINE.read_bytes().splitlines()[0] + b"\n")
        contract = self.write("empty-allowed.toml", CONTRACT.read_bytes().replace(b"min_rows = 1", b"min_rows = 0"))
        unchanged = self.run_cli(empty, contract=contract, baseline=empty)
        self.assertEqual(unchanged.returncode, 0)
        self.assertEqual(json.loads(unchanged.stdout)["row_drift"]["change_percent"], "0.00")
        grown = self.run_cli(PASSING, contract=contract, baseline=empty)
        self.assertEqual(grown.returncode, 1)
        self.assertIsNone(json.loads(grown.stdout)["row_drift"]["change_percent"])

    def test_tracks_multiline_records_and_rejects_unterminated_quotes(self):
        header = BASELINE.read_bytes().splitlines()[0]
        candidate = self.write(
            "multiline.csv",
            header + b'\r\ngateway_a,"P\n001",2026-12-01,CNY,1.00,SETTLED\r\n'
            b'gateway_b,P002,2026-12-01,CNY,1.00,"unclosed',
        )
        result = self.run_cli(candidate)
        self.assertEqual(result.returncode, 1)
        issue, = json.loads(result.stdout)["candidate"]["findings"]
        self.assertEqual((issue["code"], issue["sample_lines"]), ("invalid_csv", [4]))

    def test_rejects_broken_utf8_empty_batches_and_duplicate_headers(self):
        header = BASELINE.read_bytes().splitlines()[0]
        for name, raw, expected in [
            ("broken.csv", b"\xff", "invalid_utf8"),
            ("empty.csv", header + b"\n", "too_few_rows"),
            ("headers.csv", header + b",amount\n", "duplicate_header"),
        ]:
            with self.subTest(name=name):
                result = self.run_cli(self.write(name, raw))
                self.assertEqual(result.returncode, 1)
                codes = [item["code"] for item in json.loads(result.stdout)["candidate"]["findings"]]
                self.assertIn(expected, codes)

    def test_switches_to_exit_two_for_bad_baselines_and_configuration(self):
        result = self.run_cli(baseline=REJECTED)
        self.assertEqual(result.returncode, 2)
        self.assertEqual(json.loads(result.stdout)["outcome"], "invalid_baseline")
        self.assertEqual(self.run_cli(baseline=None).returncode, 2)
        typo = self.write("invalid.toml", CONTRACT.read_bytes().replace(b"min_rows", b"min_roes"))
        self.assertEqual(self.run_cli(contract=typo).returncode, 2)

    def test_report_is_atomic_and_cannot_replace_input(self):
        candidate = self.write("copy.csv", PASSING.read_bytes())
        report = self.directory / "report.json"
        self.assertEqual(self.run_cli(candidate, report=report).returncode, 0)
        self.assertEqual(self.run_cli(REJECTED, report=report).returncode, 1)
        self.assertEqual(json.loads(report.read_text(encoding="utf-8"))["outcome"], "rejected")
        self.assertEqual(self.run_cli(candidate, report=candidate).returncode, 2)
        self.assertEqual(candidate.read_bytes(), PASSING.read_bytes())
        self.assertEqual({file.name for file in self.directory.iterdir()}, {"copy.csv", "report.json"})


if __name__ == "__main__":
    unittest.main()
