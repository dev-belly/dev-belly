from dataclasses import dataclass
import json

from .checks import check_csv_bytes, row_drift
from .contract import parse_contract
from .reconcile import compare, read_controls


@dataclass(frozen=True)
class Inputs:
    contract: bytes
    candidate: bytes
    baseline: bytes | None = None
    control: bytes | None = None


def evaluate(inputs: Inputs) -> tuple[int, dict]:
    contract = parse_contract(inputs.contract)
    drift_limit = contract.max_row_change_percent
    if (inputs.baseline is None) != (drift_limit is None):
        raise ValueError("--baseline is required exactly when max_row_change_percent is set")
    if (inputs.control is None) != (contract.reconcile is None):
        raise ValueError("--control is required exactly when the contract declares reconcile")

    baseline = check_csv_bytes(contract, inputs.baseline) if inputs.baseline is not None else None
    candidate = check_csv_bytes(contract, inputs.candidate)
    drift = None
    reconciliation = None
    if drift_limit is not None and baseline is not None and not baseline.findings and not candidate.findings:
        drift = row_drift(baseline.rows, candidate.rows, drift_limit)
    if inputs.control is not None:
        declared_hash, expected = read_controls(inputs.control, contract)
        if not candidate.findings:
            reconciliation = compare(inputs.control, declared_hash, expected, candidate)

    if baseline is not None and baseline.findings:
        status, outcome = 2, "invalid_baseline"
    elif (
        candidate.findings
        or (drift is not None and not drift["passed"])
        or (reconciliation is not None and not reconciliation["passed"])
    ):
        status, outcome = 1, "rejected"
    else:
        status, outcome = 0, "accepted"

    report = {
        "report_version": 1,
        "dataset": contract.dataset,
        "outcome": outcome,
        "contract_sha256": contract.sha256,
        "baseline": baseline.report() if baseline is not None else None,
        "candidate": candidate.report(),
        "row_drift": drift,
    }
    if contract.reconcile is not None:
        report["reconciliation"] = reconciliation
    return status, report


def json_bytes(value: dict) -> bytes:
    return (json.dumps(value, ensure_ascii=False, indent=2, sort_keys=True) + "\n").encode("utf-8")
