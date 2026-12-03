import csv
from dataclasses import asdict, dataclass, field
from decimal import Decimal, ROUND_HALF_UP
import hashlib
import io
from pathlib import Path

from .contract import Contract, read_limited


MAX_INPUT_BYTES = 16 * 1024 * 1024
SAMPLE_LINES = 5


@dataclass
class Finding:
    code: str
    column: str | None = None
    count: int = 0
    sample_lines: list[int] = field(default_factory=list)


@dataclass
class Batch:
    sha256: str
    rows: int = 0
    findings: dict[tuple[str, str | None], Finding] = field(default_factory=dict)
    totals: dict[str, tuple[int, int]] = field(default_factory=dict)

    def flag(self, code: str, line: int | None = None, column: str | None = None) -> None:
        finding = self.findings.setdefault((code, column), Finding(code, column))
        finding.count += 1
        if line is not None and len(finding.sample_lines) < SAMPLE_LINES:
            finding.sample_lines.append(line)

    def report(self) -> dict:
        issues = sorted(self.findings.values(), key=lambda issue: (issue.code, issue.column or ""))
        return {"sha256": self.sha256, "rows": self.rows, "findings": [asdict(issue) for issue in issues]}


def check_csv(contract: Contract, path: Path) -> Batch:
    return check_csv_bytes(contract, read_limited(path, MAX_INPUT_BYTES, "CSV"))


def check_csv_bytes(contract: Contract, raw: bytes) -> Batch:
    batch = Batch(hashlib.sha256(raw).hexdigest())
    try:
        text = raw.decode("utf-8-sig")
    except UnicodeDecodeError:
        batch.flag("invalid_utf8")
        return batch

    reader = csv.reader(io.StringIO(text, newline=""), strict=True)
    try:
        header = next(reader)
    except StopIteration:
        batch.flag("missing_header", 1)
        return batch
    except csv.Error:
        batch.flag("invalid_csv", 1)
        return batch

    positions = {name: index for index, name in enumerate(header)}
    expected = {column.name for column in contract.columns}
    if len(positions) != len(header):
        batch.flag("duplicate_header", 1)
    for missing in sorted(expected - positions.keys()):
        batch.flag("missing_column", 1, missing)
    if positions.keys() - expected:
        batch.flag("unexpected_column", 1)
    if batch.findings:
        return batch

    seen = set()
    while True:
        line = reader.line_num + 1
        try:
            row = next(reader)
        except StopIteration:
            break
        except csv.Error:
            batch.flag("invalid_csv", line)
            break

        batch.rows += 1
        if len(row) != len(header):
            batch.flag("wrong_column_count", line)
            continue
        parsed = {}
        for column in contract.columns:
            try:
                parsed[column.name] = column.parse(row[positions[column.name]])
            except ValueError as error:
                batch.flag(str(error), line, column.name)
        if all(name in parsed for name in contract.primary_key):
            key = tuple(parsed[name] for name in contract.primary_key)
            if key in seen:
                batch.flag("duplicate_primary_key", line)
            seen.add(key)
        if len(parsed) != len(contract.columns):
            continue
        for rule in contract.row_checks:
            if not rule.passes(parsed):
                batch.flag("row_check." + rule.name, line, rule.column)
        if contract.reconcile is not None:
            group = parsed[contract.reconcile.group]
            amount = parsed[contract.reconcile.amount]
            count, total = batch.totals.get(group, (0, 0))
            batch.totals[group] = count + 1, total + amount

    if batch.rows < contract.min_rows:
        batch.flag("too_few_rows")
    return batch


def row_drift(previous: int, current: int, max_percent: int) -> dict:
    difference = abs(current - previous) * 100
    if previous:
        percentage = str((Decimal(difference) / previous).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP))
    else:
        percentage = "0.00" if current == 0 else None
    return {
        "baseline_rows": previous,
        "candidate_rows": current,
        "change_percent": percentage,
        "max_change_percent": max_percent,
        "passed": difference <= previous * max_percent,
    }
