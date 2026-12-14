"""Реестр аптек для заказа лекарств: src/main/resources/data/pharmacies.json.

Источники:
  - tools/overture_pharmacies_raw.json: аптеки Кыргызстана из Overture Maps Places (релиз 2026-11-18,
    лицензия CDLA-Permissive-2.0): название, адрес, координаты, телефон;
  - аптеки из снимка apteki.kg (src/main/resources/data/drugs.json, поле offers): у них есть цены.
Заказ в прототипе обрабатывает демо-кабинет аптеки, реальная аптека его не получает.
"""
import json, pathlib, re
root = pathlib.Path(__file__).resolve().parent.parent
raw = json.loads((root / "tools/overture_pharmacies_raw.json").read_text(encoding="utf-8"))
drugs = json.loads((root / "src/main/resources/data/drugs.json").read_text(encoding="utf-8"))

SKIP = re.compile(r"сайт|пиявк|доктор зина", re.I)
CITY = {"Bishkek": "Бишкек", "Osh": "Ош"}
out, seen = [], set()


def norm_addr(a):
    a = (a or "").strip()
    if a == "113, 4 Gogol St":
        return "ул. Гоголя, 113/4"
    a = re.sub(r"^(\d+[\w/]*),?\s+(.+?)\s+(St|Street|Ave)\.?$", r"\2, \1", a)
    for en, ru in [("Toktogul", "ул. Токтогула"), ("Togolok Moldo", "ул. Тоголок Молдо"), ("Gogol", "ул. Гоголя"),
                   ("Chuy", "пр. Чуй"), ("Sovetskaya st.", "ул. Советская")]:
        a = a.replace(en, ru)
    return "" if a in ("Кыргызстан", "None") or re.fullmatch(r"Bishkek \d+", a) else a


for r in sorted(raw, key=lambda r: -r["confidence"]):
    if SKIP.search(r["name"]) or r["confidence"] < 0.4:
        continue
    name = r["name"].replace("Сеть аптек ", "").replace("«", "").replace("»", "").strip()
    if name.startswith("Аптека Лекарь"):
        name = "Лекарь"
    if name == "Аптека No. 1":
        name = "Аптека №1 (ул. Советская)"
    addr = norm_addr(r["address"])
    if not addr and r["locality"] != "Osh":
        continue  # без адреса аптеку не найти
    city = CITY.get(r["locality"], "Талас" if r["lat"] < 42.6 and r["lon"] < 72.5 else "Бишкек")
    key = (name.split("№")[0].strip(), addr or (round(r["lat"], 3), round(r["lon"], 3)))
    if key in seen:
        continue
    seen.add(key)
    chain = "Неман-Фарм" if "Неман" in name else "Лекарь" if "Лекарь" in name else "Здоровый Мир" if "Здоровый" in name else name
    out.append({"name": name, "chain": chain, "city": city, "address": addr, "lat": r["lat"], "lon": r["lon"],
                "phone": r["phone"] or "", "source": "Overture Maps"})

offers = {}
for d in drugs["items"]:
    for o in d["offers"]:
        offers.setdefault((o["pharmacy"], o["address"]), 0)
        offers[(o["pharmacy"], o["address"])] += 1
for (name, addr), n in sorted(offers.items(), key=lambda kv: -kv[1]):
    out.append({"name": name, "chain": "apteki.kg", "city": "Бишкек", "address": addr.replace("г. Бишкек, ", ""),
                "lat": None, "lon": None, "phone": "", "source": "apteki.kg"})

for i, p in enumerate(out, 1):
    p["id"] = f"ph{i}"
(root / "src/main/resources/data/pharmacies.json").write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")
print(len(out), "аптек")
