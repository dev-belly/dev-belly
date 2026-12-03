import argparse
from contextlib import contextmanager
import os
from pathlib import Path
import sys
import tempfile

from .bundle import BundleError, publish, verify
from .checks import MAX_INPUT_BYTES
from .contract import MAX_CONTRACT_BYTES, read_limited
from .reconcile import MAX_CONTROL_BYTES
from .validation import Inputs, evaluate, json_bytes


@contextmanager
def staged_report(destination: Path | None, content: bytes):
    if destination is None:
        yield
        return
    if destination.is_dir():
        raise IsADirectoryError(f"report path is a directory: {destination}")
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(dir=destination.parent, delete=False) as file:
            temporary = Path(file.name)
            file.write(content)
        yield
        os.replace(temporary, destination)
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def verify_command(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(prog="datagate verify", description="Replay a DataGate release from its bundled inputs.")
    parser.add_argument("release", type=Path)
    args = parser.parse_args(argv)
    try:
        sys.stdout.buffer.write(json_bytes(verify(args.release)))
        return 0
    except BundleError as error:
        print(f"datagate: {error}", file=sys.stderr)
        return 1
    except (OSError, ValueError) as error:
        print(f"datagate: {error}", file=sys.stderr)
        return 2


def main(argv: list[str] | None = None) -> int:
    argv = sys.argv[1:] if argv is None else argv
    if argv and argv[0] == "verify":
        return verify_command(argv[1:])
    parser = argparse.ArgumentParser(
        description="Validate a CSV batch against a versioned TOML data contract.",
        epilog="Run python -m datagate verify RELEASE.zip to replay an accepted release.",
    )
    parser.add_argument("candidate", type=Path, help="candidate CSV batch")
    parser.add_argument("--contract", type=Path, required=True, help="version 1 TOML contract")
    parser.add_argument("--baseline", type=Path, help="previously accepted CSV for row-count comparison")
    parser.add_argument("--control", type=Path, help="independent control totals JSON for reconciliation")
    parser.add_argument("--report", type=Path, help="write JSON to this path instead of stdout")
    parser.add_argument("--release", type=Path, help="publish a replayable ZIP after acceptance")
    args = parser.parse_args(argv)
    try:
        inputs = {path.resolve() for path in (args.candidate, args.contract, args.baseline, args.control) if path is not None}
        outputs = [path.resolve() for path in (args.report, args.release) if path is not None]
        if inputs.intersection(outputs) or len(outputs) != len(set(outputs)):
            raise ValueError("each output path must differ from all input paths and other outputs")
        sources = Inputs(
            read_limited(args.contract, MAX_CONTRACT_BYTES, "contract"),
            read_limited(args.candidate, MAX_INPUT_BYTES, "candidate CSV"),
            read_limited(args.baseline, MAX_INPUT_BYTES, "baseline CSV") if args.baseline is not None else None,
            read_limited(args.control, MAX_CONTROL_BYTES, "control") if args.control is not None else None,
        )
        status, report = evaluate(sources)
        payload = json_bytes(report)
        with staged_report(args.report, payload):
            if args.release and status == 0:
                publish(args.release, sources, payload)
        if args.report is None:
            sys.stdout.buffer.write(payload)
        return status
    except (OSError, ValueError, RuntimeError) as error:
        print(f"datagate: {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
