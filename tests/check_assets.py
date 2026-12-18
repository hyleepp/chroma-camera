"""Check dependencies and prevent accidental bundling of private presets or proofs."""
import re
from hashlib import sha256
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
pinned = set()
for line in (ROOT / "third_party/SHA256SUMS").read_text().splitlines():
    expected, name = line.split(maxsplit=1)
    pinned.add(name)
    if sha256((ROOT / name).read_bytes()).hexdigest() != expected:
        raise SystemExit(f"Checksum mismatch: {name}")
library = (ROOT / "src/dev/local/fieldcamera/LookLibrary.java").read_text(encoding="utf-8")
names = dict(re.findall(r'examples\.put\(\s*"([a-f0-9]{64})\.xmp"\s*,\s*"([^"]+)"\s*\)', library))
if len(names) != 2:
    raise SystemExit("Expected two bundled XMP examples")

for path in (ROOT / "assets").rglob("*"):
    if not path.is_file():
        continue
    ext = path.suffix.lower()
    if ext in (".xmp", ".cube", ".dng", ".jpg", ".jpeg", ".png") and path.relative_to(ROOT).as_posix() not in pinned:
        raise SystemExit(f"Unlisted sample or preset: {path.name}")
    if ext == ".xmp":
        digest = sha256(path.read_bytes()).hexdigest()
        if names.pop(digest, None) != path.stem or path.parent != ROOT / "assets/examples":
            raise SystemExit(f"Example content ID / file name mismatch: {path.name}")
if names:
    raise SystemExit("Missing examples: " + ", ".join(names.values()))
print("Verified bundled dependencies")
