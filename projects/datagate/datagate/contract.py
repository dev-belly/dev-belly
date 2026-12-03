from __future__ import annotations

from dataclasses import dataclass
from datetime import date
import hashlib
from pathlib import Path
import re
import tomllib


NAME = re.compile(r"[a-z][a-z0-9_]{0,63}")
AMOUNT = re.compile(r"-?[0-9]{1,10}\.[0-9]{2}")
ISO_DATE = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}")
TYPES = {"text", "date", "amount"}
MAX_CONTRACT_BYTES = 64 * 1024


class ContractError(ValueError):
    pass


def cents(value: str) -> int:
    if not AMOUNT.fullmatch(value):
        raise ValueError("amount_format")
    return int(value.replace(".", ""))


@dataclass(frozen=True)
class Column:
    name: str
    kind: str
    required: bool
    allowed: frozenset[str]
    minimum: int | None
    maximum: int | None
    preserve_whitespace: bool = False

    def parse(self, value: str) -> str | int | None:
        if value == "":
            if self.required:
                raise ValueError("missing_value")
            return None
        if "\x00" in value or (not self.preserve_whitespace and value != value.strip()):
            raise ValueError("invalid_text")
        if self.kind == "date":
            try:
                if not ISO_DATE.fullmatch(value):
                    raise ValueError
                date.fromisoformat(value)
            except ValueError:
                raise ValueError("invalid_date") from None
        if self.allowed and value not in self.allowed:
            raise ValueError("outside_allowed_values")
        if self.kind != "amount":
            return value
        amount = cents(value)
        if (self.minimum is not None and amount < self.minimum) or (
            self.maximum is not None and amount > self.maximum
        ):
            raise ValueError("amount_out_of_range")
        return amount


@dataclass(frozen=True)
class Contract:
    dataset: str
    columns: tuple[Column, ...]
    primary_key: tuple[str, ...]
    min_rows: int
    max_row_change_percent: int | None
    sha256: str
    reconcile: Reconciliation | None = None
    row_checks: tuple[RowCheck, ...] = ()


@dataclass(frozen=True)
class Reconciliation:
    group: str
    amount: str
    allowed_groups: frozenset[str]


@dataclass(frozen=True)
class RowCheck:
    name: str
    column: str
    when_column: str
    when_equals: str | int
    equals_column: str
    otherwise_equals: str | int

    def passes(self, row: dict) -> bool:
        expected = row[self.equals_column] if row[self.when_column] == self.when_equals else self.otherwise_equals
        return row[self.column] == expected


def read_limited(path: Path, limit: int, label: str) -> bytes:
    with path.open("rb") as source:
        data = source.read(limit + 1)
    if len(data) > limit:
        raise ValueError(f"{label} exceeds the {limit:,}-byte input limit")
    return data


def read_contract(path: Path) -> Contract:
    return parse_contract(read_limited(path, MAX_CONTRACT_BYTES, "contract"))


def parse_contract(data: bytes) -> Contract:
    spec = tomllib.loads(data.decode("utf-8"))
    permitted = {
        "version", "dataset", "primary_key", "columns", "min_rows", "max_row_change_percent",
        "reconcile", "row_checks",
    }
    if spec.keys() - permitted:
        raise ContractError("unknown top-level contract field")
    if type(spec.get("version")) is not int or spec["version"] != 1:
        raise ContractError("version must be 1")
    dataset = spec.get("dataset")
    if not isinstance(dataset, str) or not NAME.fullmatch(dataset):
        raise ContractError("dataset must be a lowercase ASCII identifier")

    columns = spec.get("columns")
    if not isinstance(columns, list) or not 1 <= len(columns) <= 64:
        raise ContractError("declare between 1 and 64 columns")
    parsed = tuple(parse_column(column) for column in columns)
    names = {column.name for column in parsed}
    if len(names) != len(parsed):
        raise ContractError("column names must be unique")

    primary_key = spec.get("primary_key")
    required = {column.name for column in parsed if column.required}
    if (
        not isinstance(primary_key, list)
        or not primary_key
        or not all(isinstance(value, str) and value in required for value in primary_key)
        or len(set(primary_key)) != len(primary_key)
    ):
        raise ContractError("primary_key must list distinct required column names")

    min_rows = spec.get("min_rows", 1)
    if type(min_rows) is not int or min_rows < 0:
        raise ContractError("min_rows must be a non-negative integer")
    drift = spec.get("max_row_change_percent")
    if drift is not None and (type(drift) is not int or not 0 <= drift <= 1000):
        raise ContractError("max_row_change_percent must be an integer from 0 to 1000")

    reconcile = parse_reconciliation(spec["reconcile"], parsed) if "reconcile" in spec else None
    checks = parse_row_checks(spec.get("row_checks", []), parsed)
    return Contract(dataset, parsed, tuple(primary_key), min_rows, drift, hashlib.sha256(data).hexdigest(),
                    reconcile, checks)


def parse_row_checks(spec: list, columns: tuple[Column, ...]) -> tuple[RowCheck, ...]:
    if not isinstance(spec, list):
        raise ContractError("row_checks must be an array of tables")
    fields = {"name", "column", "when_column", "when_equals", "equals_column", "otherwise_equals"}
    required = {column.name: column for column in columns if column.required}
    checks = {}
    for item in spec:
        if not isinstance(item, dict) or set(item) != fields or not all(isinstance(v, str) for v in item.values()):
            raise ContractError("each row check must declare six string fields")
        name = item["name"]
        if not NAME.fullmatch(name) or name in checks:
            raise ContractError("row check names must be distinct lowercase ASCII identifiers")
        column = required.get(item["column"])
        when = required.get(item["when_column"])
        equals = required.get(item["equals_column"])
        if column is None or when is None or equals is None or column.kind != equals.kind:
            raise ContractError(f"{name}: references must name required columns and compared columns must share a type")
        try:
            condition = when.parse(item["when_equals"])
            otherwise = column.parse(item["otherwise_equals"])
        except ValueError:
            raise ContractError(f"{name}: row check literals must satisfy their column types") from None
        checks[name] = RowCheck(name, column.name, when.name, condition, equals.name, otherwise)
    return tuple(checks.values())


def parse_reconciliation(spec: dict, columns: tuple[Column, ...]) -> Reconciliation:
    if not isinstance(spec, dict) or set(spec) != {"group_by", "amount"}:
        raise ContractError("reconcile must declare group_by and amount")
    group_by, amount_name = spec["group_by"], spec["amount"]
    if not isinstance(group_by, str) or not isinstance(amount_name, str):
        raise ContractError("reconcile column names must be strings")
    by_name = {column.name: column for column in columns}
    group, amount = by_name.get(group_by), by_name.get(amount_name)
    if group is None or group.kind != "text" or not group.required or not group.allowed:
        raise ContractError("reconcile.group_by must be a required text column with allowed values")
    if amount is None or amount.kind != "amount" or not amount.required:
        raise ContractError("reconcile.amount must be a required amount column")
    return Reconciliation(group_by, amount_name, group.allowed)


def parse_column(spec: dict) -> Column:
    permitted = {"name", "type", "required", "allowed", "min", "max", "preserve_whitespace"}
    if not isinstance(spec, dict) or spec.keys() - permitted:
        raise ContractError("unknown column field")
    name = spec.get("name")
    if not isinstance(name, str) or not NAME.fullmatch(name):
        raise ContractError("column names must be lowercase ASCII identifiers")
    kind = spec.get("type")
    if not isinstance(kind, str) or kind not in TYPES:
        raise ContractError(f"{name}: type must be text, date or amount")
    required = spec.get("required", True)
    if type(required) is not bool:
        raise ContractError(f"{name}: required must be a boolean")
    preserve_whitespace = spec.get("preserve_whitespace", False)
    if type(preserve_whitespace) is not bool or (preserve_whitespace and kind != "text"):
        raise ContractError(f"{name}: preserve_whitespace is a text-column boolean")
    allowed = spec.get("allowed", [])
    if (
        not isinstance(allowed, list)
        or ("allowed" in spec and (kind != "text" or not allowed))
        or not all(
            isinstance(value, str) and value.strip() == value and value and "\x00" not in value
            for value in allowed
        )
    ):
        raise ContractError(f"{name}: allowed must be a list of non-empty text values on a text column")
    minimum, maximum = spec.get("min"), spec.get("max")
    if any(value is not None for value in (minimum, maximum)):
        if kind != "amount":
            raise ContractError(f"{name}: min and max apply to amounts")
        try:
            minimum = cents(minimum) if minimum is not None else None
            maximum = cents(maximum) if maximum is not None else None
        except (TypeError, ValueError):
            raise ContractError(f"{name}: min and max must be strings with two decimal places") from None
        if minimum is not None and maximum is not None and minimum > maximum:
            raise ContractError(f"{name}: min must be less than or equal to max")
    return Column(name, kind, required, frozenset(allowed), minimum, maximum, preserve_whitespace)
