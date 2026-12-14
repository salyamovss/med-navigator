"""Собирает src/main/resources/data/drugs.json из снимка apteki.kg (tools/apteki_snapshot_raw.json)."""
import json, pathlib
root = pathlib.Path(__file__).resolve().parent.parent
raw = json.loads((root / "tools/apteki_snapshot_raw.json").read_text(encoding="utf-8"))
items, seen = [], set()
for name, slug, note, cat, mn, mx, n, offers, buy_url, buy_label in raw:
    if slug in seen:
        continue
    seen.add(slug)
    items.append({
        "name": name, "url": f"https://apteki.kg/medicine/{slug}", "note": note, "category": cat,
        "minPrice": mn, "maxPrice": mx, "pharmacies": n,
        "offers": [{"pharmacy": p, "address": f"г. Бишкек, {a}", "price": pr,
                    "buyUrl": buy_url, "buyLabel": buy_label} for p, a, pr in offers],
    })
out = {"source": "apteki.kg", "sourceUrl": "https://apteki.kg", "collectedAt": "14.12.2026", "items": items}
(root / "src/main/resources/data/drugs.json").write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")
print(len(items), "препаратов")
