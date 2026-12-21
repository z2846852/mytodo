"""Ensure shipped builds contain no Cocoon demo content or old fallback."""
from pathlib import Path
import re

root = Path("app/src/main/assets/cocoon")
assert not (root / "facts-v1.json").exists()
old = (root / "legacy-demo-sha256.txt").read_text().splitlines()
assert len(old) == len(set(old)) == 103
assert all(re.fullmatch(r"[a-f0-9]{64}", row) for row in old)
src = Path("app/src/main/java/com/z2846852/mysoul/HorizonLocal.kt").read_text()
assert '?: return emptyList()' in src and 'facts_catalog_verified_remote_v2' in src
assert 'assets.open("cocoon/facts-v1.json")' not in src and 'HorizonFacts.entries' not in src
print("No Cocoon demos shipped; retained exact legacy-display fingerprints only.")
