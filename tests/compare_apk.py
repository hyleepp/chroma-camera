"""Compare APK contents, excluding container timestamps and signature records."""
import re
import sys
from hashlib import sha256
from zipfile import ZipFile


def payload(path):
    entries = {}
    with ZipFile(path) as apk:
        for item in apk.infolist():
            if re.fullmatch(r"META-INF/(MANIFEST\.MF|[A-Za-z0-9_-]+\.(SF|RSA|DSA|EC))", item.filename):
                continue
            if item.filename in entries:
                raise SystemExit(f"Duplicate APK entry: {item.filename}")
            entries[item.filename] = sha256(apk.read(item)).digest()
    if not {"AndroidManifest.xml", "classes.dex", "resources.arsc"} <= entries.keys():
        raise SystemExit("Missing required Android entries")
    return entries


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("Usage: python3 tests/compare_apk.py built.apk published.apk")
    left, right = map(payload, sys.argv[1:])
    different = sorted(name for name in left.keys() | right.keys() if left.get(name) != right.get(name))
    if different:
        raise SystemExit("Different or missing entries:\n" + "\n".join(different))
    print(f"All {len(left)} payload entries match. Verify the signing certificate separately.")
