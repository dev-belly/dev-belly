import hashlib
import json
import re

from .checks import Batch
from .contract import Contract


MAX_CONTROL_BYTES = 64 * 1024
SHA256 = re.compile(r"[0-9a-f]{64}")
CONTROL_AMOUNT = re.compile(r"-?[0-9]{1,19}\.[0-9]{2}")


def unique_keys(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("control file contains duplicate JSON keys")
        result[key] = value
    return result


def read_controls(raw: bytes, contract: Contract) -> tuple[str, dict[str, tuple[int, int]]]:
    spec = json.loads(raw.decode("utf-8"), object_pairs_hook=unique_keys)
    if not isinstance(spec, dict) or set(spec) != {"version", "dataset", "candidate_sha256", "totals"}:
        raise ValueError("control file must contain version, dataset, candidate_sha256 and totals")
    if type(spec["version"]) is not int or spec["version"] != 1 or spec["dataset"] != contract.dataset:
        raise ValueError("control file version or dataset does not match")
    declared_hash = spec["candidate_sha256"]
    if not isinstance(declared_hash, str) or not SHA256.fullmatch(declared_hash):
        raise ValueError("control file candidate_sha256 must be a lowercase SHA-256")

    rows = spec["totals"]
    if not isinstance(rows, list) or (not rows and contract.min_rows > 0):
        raise ValueError("empty control totals require a contract that permits empty batches")
    totals = {}
    allowed = contract.reconcile.allowed_groups
    for row in rows:
        if not isinstance(row, dict) or set(row) != {"group", "rows", "amount"}:
            raise ValueError("each control total must contain group, rows and amount")
        group, count, amount = row["group"], row["rows"], row["amount"]
        if not isinstance(group, str) or group not in allowed or group in totals:
            raise ValueError("control groups must be distinct allowed values")
        if type(count) is not int or count < 1 or not isinstance(amount, str) or not CONTROL_AMOUNT.fullmatch(amount):
            raise ValueError("control totals require a positive row count and a two-decimal amount string")
        totals[group] = count, int(amount.replace(".", ""))
    return declared_hash, totals


def decimal_string(cents: int) -> str:
    whole, fraction = divmod(abs(cents), 100)
    return ("-" if cents < 0 else "") + f"{whole}.{fraction:02d}"


def compare(raw: bytes, declared_hash: str, expected: dict, candidate: Batch) -> dict:
    comparisons = []
    for group in sorted(expected.keys() | candidate.totals.keys()):
        actual = candidate.totals.get(group)
        control = expected.get(group)
        comparisons.append({
            "group": group,
            "expected_rows": control[0] if control else None,
            "actual_rows": actual[0] if actual else None,
            "expected_amount": decimal_string(control[1]) if control else None,
            "actual_amount": decimal_string(actual[1]) if actual else None,
            "delta": decimal_string(actual[1] - control[1]) if actual and control else None,
            "passed": actual == control,
        })
    binding_matches = declared_hash == candidate.sha256
    return {
        "control_sha256": hashlib.sha256(raw).hexdigest(),
        "declared_candidate_sha256": declared_hash,
        "binding_matches": binding_matches,
        "groups": comparisons,
        "passed": binding_matches and all(result["passed"] for result in comparisons),
    }
