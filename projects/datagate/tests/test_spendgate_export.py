import csv
import hashlib
import io
import json
from pathlib import Path
import unittest

from datagate.contract import ContractError, parse_contract
from datagate.validation import Inputs, evaluate


CONTRACT = (Path(__file__).resolve().parents[1] / "examples" / "spendgate-export.toml").read_bytes()
HEADER = (
    "period", "department", "request_id", "requester", "title", "status", "requested_amount", "approved_amount",
    "submitted_at", "final_at", "final_by",
)


def gate(*rows, totals=None):
    stream = io.StringIO(newline="")
    writer = csv.writer(stream)
    writer.writerow(HEADER)
    writer.writerows(rows)
    candidate = stream.getvalue().encode("utf-8-sig")
    control = json.dumps({
        "version": 1, "dataset": "spendgate_monthly", "candidate_sha256": hashlib.sha256(candidate).hexdigest(),
        "totals": [{"group": "Engineering", "rows": len(rows), "amount": "13.50"}] if totals is None else totals,
    }).encode()
    return evaluate(Inputs(CONTRACT, candidate, control=control))


def export_row(request_id, title, status, requested, approved):
    return ("2026-12-01", "Engineering", request_id, "林宇", title, status, requested, approved,
            "2026-12-02T01:00:00Z", "2026-12-02T02:00:00Z", "mei")


class SpendGateExportTest(unittest.TestCase):
    def test_preserves_unicode_spacing_in_an_exported_title(self):
        code, report = gate(export_row("P001", "\u00a0采购技术资料\u202f", "APPROVED", "13.50", "13.50"))
        self.assertEqual(code, 0)
        self.assertTrue(report["reconciliation"]["passed"])

    def test_only_the_free_text_column_accepts_surrounding_space(self):
        code, report = gate(export_row(" P001", "采购技术资料", "APPROVED", "13.50", "13.50"))
        self.assertEqual(code, 1)
        self.assertEqual(report["candidate"]["findings"][0]["column"], "request_id")

    def test_detects_per_row_amount_errors_that_cancel_out_in_the_control_total(self):
        code, report = gate(
            export_row("P001", "采购技术资料", "APPROVED", "13.50", "12.50"),
            export_row("P002", "已撤回申请", "WITHDRAWN", "3.20", "1.00"),
        )
        self.assertEqual(code, 1)
        self.assertEqual(report["candidate"]["findings"], [{
            "code": "row_check.approved_amount_by_status", "column": "approved_amount",
            "count": 2, "sample_lines": [2, 3],
        }])

    def test_accepts_the_same_total_when_each_request_is_consistent(self):
        code, report = gate(
            export_row("P001", "采购技术资料", "APPROVED", "13.50", "13.50"),
            export_row("P002", "已撤回申请", "WITHDRAWN", "3.20", "0.00"),
        )
        self.assertEqual(code, 0)
        self.assertTrue(report["reconciliation"]["passed"])

    def test_accepts_a_header_only_month_and_checks_its_byte_binding(self):
        code, report = gate(totals=[])
        self.assertEqual(code, 0)
        self.assertEqual(report["candidate"]["rows"], 0)
        self.assertEqual(report["reconciliation"]["groups"], [])
        self.assertTrue(report["reconciliation"]["binding_matches"])

    def test_empty_control_totals_cannot_validate_a_nonempty_export(self):
        code, report = gate(export_row("P001", "采购资料", "APPROVED", "13.50", "13.50"), totals=[])
        self.assertEqual(code, 1)
        self.assertFalse(report["reconciliation"]["passed"])

    def test_rejects_misconfigured_references_in_row_rules(self):
        incorrect = CONTRACT.replace(b'equals_column = "requested_amount"', b'equals_column = "absent_column"')
        with self.assertRaisesRegex(ContractError, "required column"):
            parse_contract(incorrect)


if __name__ == "__main__":
    unittest.main()
