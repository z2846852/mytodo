#!/usr/bin/env python3
"""Offline shape test for the complete initial Cocoon deck (no credentials/network)."""
import json
import re
from pathlib import Path
from urllib.parse import urlparse

p = Path(__file__).resolve().parents[1] / "app/src/main/assets/cocoon/facts-v1.json"
deck = json.loads(p.read_text("utf-8"))
assert deck["schema"] == 1
facts = deck["facts"]
assert len(facts) == 100, len(facts)
assert len({f["id"] for f in facts}) == 100
assert len({f["title"].strip() for f in facts}) == 100
assert len({f["topic"] for f in facts}) >= 7
for fact in facts:
    assert re.fullmatch(r"fact-[a-z0-9-]{1,80}", fact["id"]), fact["id"]
    for key, limit in [("keyword", 8), ("title", 120), ("detail", 2000), ("topic", 20)]:
        assert 0 < len(fact[key].strip()) <= limit, (fact["id"], key)
    for key in ("source", "extraSource"):
        if key in fact or key == "source":
            url = urlparse(fact[key])
            assert url.scheme == "https" and url.hostname and not url.username, fact["id"]
assert {"fact-pension-deposit", "fact-gold-drawdown-2026", "fact-hk-deposit-price"} <= {f["id"] for f in facts}
print("Verified 100 distinct sourced Cocoon cards and the original stable card IDs.")
