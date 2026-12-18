"""Check the pinned model, native runtime and LibRaw archive before unpacking."""
from hashlib import sha256
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
for line in (ROOT / "third_party/SHA256SUMS").read_text().splitlines():
    expected, name = line.split(maxsplit=1)
    if sha256((ROOT / name).read_bytes()).hexdigest() != expected:
        raise SystemExit(f"Checksum mismatch: {name}")
print("Verified bundled dependencies")
