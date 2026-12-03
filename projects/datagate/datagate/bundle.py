from filecmp import cmp
import hashlib
import io
import os
from pathlib import Path
import tempfile
import zipfile

from .checks import MAX_INPUT_BYTES
from .contract import MAX_CONTRACT_BYTES, read_limited
from .reconcile import MAX_CONTROL_BYTES
from .validation import Inputs, evaluate, json_bytes


MEMBER_LIMITS = {
    "contract.toml": MAX_CONTRACT_BYTES,
    "candidate.csv": MAX_INPUT_BYTES,
    "baseline.csv": MAX_INPUT_BYTES,
    "control.json": MAX_CONTROL_BYTES,
    "report.json": 1024 * 1024,
}
REQUIRED = {"contract.toml", "candidate.csv", "report.json"}
MAX_ARCHIVE_BYTES = sum(MEMBER_LIMITS.values()) + 64 * 1024


class BundleError(ValueError):
    pass


def publish(destination: Path, inputs: Inputs, report: bytes) -> None:
    members = {"contract.toml": inputs.contract, "candidate.csv": inputs.candidate, "report.json": report}
    if inputs.baseline is not None:
        members["baseline.csv"] = inputs.baseline
    if inputs.control is not None:
        members["control.json"] = inputs.control
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(dir=destination.parent, delete=False) as file:
            temporary = Path(file.name)
            with zipfile.ZipFile(file, "w") as bundle:
                for name, content in sorted(members.items()):
                    entry = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
                    entry.create_system = 3
                    entry.external_attr = 0o100644 << 16
                    bundle.writestr(entry, content)
        try:
            os.link(temporary, destination)
        except FileExistsError:
            if destination.is_symlink() or not destination.is_file() or not cmp(temporary, destination, shallow=False):
                raise ValueError("release path already contains a different file") from None
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def verify(path: Path) -> dict:
    raw = read_limited(path, MAX_ARCHIVE_BYTES, "release")
    try:
        with zipfile.ZipFile(io.BytesIO(raw)) as bundle:
            entries = bundle.infolist()
            names = {entry.filename for entry in entries}
            if len(names) != len(entries) or not REQUIRED.issubset(names) or names - MEMBER_LIMITS.keys():
                raise BundleError("release members do not match the DataGate format")
            for entry in entries:
                if entry.compress_type != zipfile.ZIP_STORED or entry.file_size > MEMBER_LIMITS[entry.filename]:
                    raise BundleError("release member violates format or size limits")
            members = {name: bundle.read(name) for name in names}
        inputs = Inputs(members["contract.toml"], members["candidate.csv"],
                        members.get("baseline.csv"), members.get("control.json"))
        code, report = evaluate(inputs)
    except (zipfile.BadZipFile, RuntimeError, ValueError) as error:
        raise BundleError(str(error)) from None
    if code != 0 or json_bytes(report) != members["report.json"]:
        raise BundleError("release does not reproduce the recorded passing report")
    return {
        "bundle_sha256": hashlib.sha256(raw).hexdigest(),
        "candidate_sha256": report["candidate"]["sha256"],
        "dataset": report["dataset"],
        "outcome": "verified",
        "rows": report["candidate"]["rows"],
    }
