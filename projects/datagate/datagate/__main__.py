import argparse
import json
import os
from pathlib import Path
import sys
import tempfile

from .checks import check_csv, row_drift
from .contract import read_contract


def write_report(destination: Path, text: str) -> None:
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(
            mode="w", encoding="utf-8", newline="\n", dir=destination.parent, delete=False,
        ) as file:
            temporary = Path(file.name)
            file.write(text)
        os.replace(temporary, destination)
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Validate a CSV batch against a versioned TOML data contract.")
    parser.add_argument("candidate", type=Path, help="candidate CSV batch")
    parser.add_argument("--contract", type=Path, required=True, help="version 1 TOML contract")
    parser.add_argument("--baseline", type=Path, help="previously accepted CSV for row-count comparison")
    parser.add_argument("--report", type=Path, help="write JSON to this path instead of stdout")
    args = parser.parse_args(argv)
    inputs = [path for path in (args.candidate, args.contract, args.baseline) if path is not None]
    try:
        if args.report and args.report.resolve() in {path.resolve() for path in inputs}:
            raise ValueError("report path must differ from all input paths")
        contract = read_contract(args.contract)
        drift_limit = contract.max_row_change_percent
        if (args.baseline is None) != (drift_limit is None):
            raise ValueError("--baseline is required exactly when max_row_change_percent is set")

        baseline = check_csv(contract, args.baseline) if args.baseline is not None else None
        candidate = check_csv(contract, args.candidate)
        drift = None
        if drift_limit is not None and baseline is not None and not baseline.findings and not candidate.findings:
            drift = row_drift(baseline.rows, candidate.rows, drift_limit)
        if baseline is not None and baseline.findings:
            status, outcome = 2, "invalid_baseline"
        elif candidate.findings or (drift is not None and not drift["passed"]):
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
        payload = json.dumps(report, ensure_ascii=False, indent=2, sort_keys=True) + "\n"
        if args.report:
            write_report(args.report, payload)
        else:
            sys.stdout.write(payload)
        return status
    except (OSError, ValueError, RuntimeError) as error:
        print(f"datagate: {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
