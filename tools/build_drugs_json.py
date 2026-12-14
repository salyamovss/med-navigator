"""Собирает src/main/resources/data/drugs.json из снимка apteki.kg (tools/apteki_snapshot_raw.json).

Фото упаковок (если есть на apteki.kg) лежат в static/img/drugs/<slug>.jpg, уменьшены до 240 px.
"""
import json, pathlib
root = pathlib.Path(__file__).resolve().parent.parent
raw = json.loads((root / "tools/apteki_snapshot_raw.json").read_text(encoding="utf-8"))
img_dir = root / "src/main/resources/static/img/drugs"

GROUPS_KG = ["Оору жана ысытма", "Антибиотиктер жана вируска каршы", "Жүрөк жана кан басым", "Ашказан жана ичеги",
             "Аллергия, жөтөл, мурун", "Гормондор, витаминдер, минералдар", "Антисептиктер жана сырттан колдонуучу"]
GROUPS = {
    "Боль и температура": ["Парацетамол", "Ибупрофен", "Диклофенак", "Дротаверин"],
    "Антибиотики и противовирусные": ["Амоксициллин", "Азитромицин", "Цефтриаксон", "Ацикловир"],
    "Сердце и давление": ["Амлодипин", "Эналаприл", "Бисопролол", "Аторвастатин", "Изосорбид", "Клопидогрел"],
    "Желудок и кишечник": ["Омепразол", "Лоперамид", "Панкреатин", "Урсодезоксихолевая", "Лебенин", "Сахаромицеты"],
    "Аллергия, кашель, нос": ["Цетиризин", "Лоратадин", "Амброксол", "Монтелукаст", "Морская вода", "Ксилометазолин"],
    "Гормоны, витамины, минералы": ["Метформин", "Левотироксин", "Холекальциферол", "Магний", "Глицин", "Фолиевая", "Калия йодид"],
    "Антисептики и местные": ["Мирамистин", "Хлоргексидин", "Хлорамфеникол", "Тобрамицин", "Канефрон"],
}
FORMS = [("таблет", "Таблетки"), ("капсул", "Капсулы"), ("сироп", "Сироп"), ("суспенз", "Суспензия"),
         ("спрей", "Спрей"), ("капли", "Капли"), ("мазь", "Мазь"), ("ампул", "Ампулы"), ("суппоз", "Суппозитории"),
         ("порош", "Порошок"), ("раствор", "Раствор"), ("гр", "Порошок"), ("мл", "Раствор")]


def group(inn):
    for g, keys in GROUPS.items():
        if any(inn.startswith(k) for k in keys):
            return g
    return "Другое"


items, seen = [], set()
for name, slug, note, cat, mn, mx, n, offers, buy_url, buy_label in raw:
    if slug in seen:
        continue
    seen.add(slug)
    inn, _, form = (p.strip() for p in note.partition("·"))
    if not form:
        low = name.lower()
        form = next((f for k, f in FORMS if k in low), "")
    items.append({
        "name": name, "slug": slug, "url": f"https://apteki.kg/medicine/{slug}", "note": f"{inn} · {form}",
        "category": cat, "group": group(inn),
        "image": f"/img/drugs/{slug}.jpg" if (img_dir / f"{slug}.jpg").exists() else None,
        "minPrice": mn, "maxPrice": mx, "pharmacies": n,
        "offers": [{"pharmacy": p, "address": f"г. Бишкек, {a}", "price": pr,
                    "buyUrl": buy_url, "buyLabel": buy_label} for p, a, pr in offers],
    })
out = {"source": "apteki.kg", "sourceUrl": "https://apteki.kg", "collectedAt": "14.12.2026",
       "groups": list(GROUPS), "groupsKg": GROUPS_KG, "items": items}
(root / "src/main/resources/data/drugs.json").write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")
print(len(items), "препаратов,", sum(1 for i in items if i["image"]), "с фото")
