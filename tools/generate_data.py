#!/usr/bin/env python3
"""Генератор ДЕМО-данных для Мед-навигатора.

Клиники, цены, отзывы и слоты здесь синтетические (правила хакатона это разрешают).
Названия частных клиник выдуманы; улицы и районы Бишкека настоящие, координаты приблизительные.
Запуск: python3 tools/generate_data.py  (перезаписывает src/main/resources/data/*.json)
"""
import json
import random
from pathlib import Path

random.seed(44)
OUT = Path(__file__).resolve().parent.parent / "src/main/resources/data"
OUT.mkdir(parents=True, exist_ok=True)

SPECIALTIES = [
    ("therapist", "Терапевт", "Терапевт", "Общие жалобы, температура, слабость, давление, первичный осмотр"),
    ("pediatrician", "Педиатр", "Педиатр", "Любые жалобы у детей до 18 лет"),
    ("cardiologist", "Кардиолог", "Кардиолог", "Сердце, давление, перебои, одышка при нагрузке"),
    ("neurologist", "Невролог", "Невролог", "Головная боль, головокружение, онемение, боль в спине"),
    ("gastroenterologist", "Гастроэнтеролог", "Гастроэнтеролог", "Живот, изжога, стул, печень"),
    ("endocrinologist", "Эндокринолог", "Эндокринолог", "Сахар, щитовидная железа, гормоны, вес"),
    ("ent", "ЛОР", "ЛОР", "Горло, ухо, нос, пазухи"),
    ("ophthalmologist", "Офтальмолог", "Офтальмолог", "Глаза, зрение"),
    ("dermatologist", "Дерматолог", "Дерматолог", "Кожа, сыпь, родинки, волосы"),
    ("gynecologist", "Гинеколог", "Гинеколог", "Женское здоровье, цикл, беременность"),
    ("urologist", "Уролог", "Уролог", "Мочеиспускание, почки (камни), мужское здоровье"),
    ("traumatologist", "Травматолог-ортопед", "Травматолог-ортопед", "Травмы, суставы, переломы, растяжения"),
    ("surgeon", "Хирург", "Хирург", "Острая боль в животе справа, грыжа, нарывы, раны"),
    ("hematologist", "Гематолог", "Гематолог", "Кровь: анемия, тромбоциты, синяки без причины"),
    ("allergist", "Аллерголог", "Аллерголог", "Аллергия, чихание весной, крапивница"),
    ("pulmonologist", "Пульмонолог", "Пульмонолог", "Долгий кашель, одышка, астма"),
    ("nephrologist", "Нефролог", "Нефролог", "Почки, креатинин, отёки"),
    ("rheumatologist", "Ревматолог", "Ревматолог", "Суставы утром, подагра, мочевая кислота"),
    ("psychotherapist", "Психотерапевт", "Психотерапевт", "Тревога, бессонница, подавленность"),
    ("dentist", "Стоматолог", "Тиш доктур", "Зубы, дёсны"),
]

DISTRICTS = {
    "Ленинский": (42.866, 74.565),
    "Октябрьский": (42.842, 74.625),
    "Первомайский": (42.876, 74.598),
    "Свердловский": (42.884, 74.640),
}
STREETS = {
    "Ленинский": ["ул. Ахунбаева", "ул. Байтик Баатыра", "мкр Джал", "ул. Горького", "пр. Манаса"],
    "Октябрьский": ["ул. Ахунбаева", "мкр Асанбай", "мкр Восток-5", "ул. Шабдан Баатыра", "ул. Токтоналиева"],
    "Первомайский": ["пр. Чуй", "ул. Киевская", "ул. Токтогула", "ул. Боконбаева", "ул. Абдрахманова"],
    "Свердловский": ["пр. Жибек Жолу", "ул. Исанова", "ул. Ибраимова", "ул. Шопокова", "ул. Фрунзе"],
}

GOV_SPECS = ["therapist", "pediatrician", "gynecologist", "neurologist", "surgeon",
             "ophthalmologist", "ent", "endocrinologist", "cardiologist", "dentist"]

PRIVATE = [
    ("«Ала-Арча Мед»", ["therapist", "cardiologist", "neurologist", "endocrinologist", "gastroenterologist", "ent"]),
    ("«Тоо Медикал»", ["therapist", "endocrinologist", "gynecologist", "urologist", "dermatologist"]),
    ("«Чынар Клиник»", ["pediatrician", "ent", "allergist", "neurologist", "ophthalmologist"]),
    ("«Береке Мед»", ["therapist", "gastroenterologist", "hematologist", "nephrologist", "rheumatologist"]),
    ("«Бактылуу Бала»", ["pediatrician", "ent", "allergist", "dermatologist", "neurologist"]),
    ("«Сапат Диагностик»", ["therapist", "cardiologist", "endocrinologist", "hematologist", "pulmonologist"]),
    ("«Жибек Мед»", ["gynecologist", "urologist", "endocrinologist", "dermatologist"]),
    ("«Кутман Кардио»", ["cardiologist", "therapist", "neurologist", "nephrologist"]),
    ("«Нур-Көз»", ["ophthalmologist"]),
    ("«Таза Ден»", ["dentist"]),
    ("«Эне-Бала»", ["gynecologist", "pediatrician", "endocrinologist"]),
    ("«Акылман Клиник»", ["neurologist", "psychotherapist", "therapist"]),
    ("«Арстан Ортопед»", ["traumatologist", "surgeon", "rheumatologist", "neurologist"]),
    ("«Медина Плюс»", ["therapist", "gastroenterologist", "endocrinologist", "ent", "dermatologist", "urologist"]),
    ("«Көк-Жар Клиник»", ["therapist", "pediatrician", "gynecologist", "dentist"]),
    ("«Ала-Тоо Лаб и Клиника»", ["therapist", "hematologist", "endocrinologist", "nephrologist"]),
    ("«Тынчтык»", ["psychotherapist", "neurologist"]),
    ("«Бийик Мед»", ["pulmonologist", "allergist", "therapist", "cardiologist"]),
    ("«Жаңы Дем»", ["pulmonologist", "ent", "allergist"]),
    ("«Ыраман Дерма»", ["dermatologist", "allergist"]),
    ("«Сезим Мед»", ["gastroenterologist", "surgeon", "therapist", "urologist"]),
    ("«Нурлан Хирургия»", ["surgeon", "traumatologist", "urologist"]),
    ("«Айкол Мед»", ["therapist", "cardiologist", "endocrinologist", "neurologist", "gastroenterologist", "gynecologist", "pediatrician"]),
    ("«Байтерек Клиник»", ["rheumatologist", "endocrinologist", "therapist", "traumatologist"]),
]
PRICE = {
    "therapist": (700, 1500), "pediatrician": (800, 1600), "cardiologist": (1200, 2500),
    "neurologist": (1200, 2500), "gastroenterologist": (1200, 2300), "endocrinologist": (1200, 2400),
    "ent": (900, 1800), "ophthalmologist": (900, 1800), "dermatologist": (1000, 2000),
    "gynecologist": (1000, 2200), "urologist": (1000, 2200), "traumatologist": (1000, 2000),
    "surgeon": (1000, 2000), "hematologist": (1500, 3000), "allergist": (1200, 2200),
    "pulmonologist": (1300, 2500), "nephrologist": (1500, 2800), "rheumatologist": (1500, 2800),
    "psychotherapist": (2000, 3500), "dentist": (500, 1200),
}

# Отзывы собираются из фраз по аспектам. Сводку «за что хвалят / на что жалуются»
# строит не генератор, а ReviewSummarizer на сервере, по тексту отзывов.
POS = {
    "doctors": ["врач очень внимательный, всё объяснил", "доктор грамотный, сразу понял в чём дело",
                "педиатр нашла подход к ребёнку", "врач выслушал до конца, не торопил"],
    "queue": ["приняли точно по записи", "очереди не было, всё быстро", "ждали всего пять минут"],
    "price": ["цены нормальные, без навязанных анализов", "приём недорогой", "цена соответствует качеству"],
    "staff": ["администраторы вежливые", "медсестра доброжелательная", "персонал приветливый"],
    "clean": ["в клинике чисто и уютно", "чисто, новое оборудование"],
}
NEG = {
    "doctors": ["врач торопился и почти не слушал", "доктор назначил кучу лишних анализов"],
    "queue": ["прождали больше часа, хотя была запись", "огромная очередь", "очень долго ждали в коридоре"],
    "price": ["дорого, ещё и анализы отдельно", "цены выше чем по городу"],
    "staff": ["регистратура грубит", "администратор не отвечает на звонки"],
    "clean": ["в коридоре грязно", "душно и тесно"],
}


def review(profile):
    parts = []
    good, bad = profile
    for aspect in random.sample(list(POS), 2):
        if random.random() < good.get(aspect, 0.7):
            parts.append(random.choice(POS[aspect]))
        else:
            parts.append(random.choice(NEG[aspect]))
    neg = sum(any(p == n for n in NEG[a]) for p in parts for a in NEG)
    rating = max(1, min(5, 5 - neg * 2 + random.choice([0, 0, -1])))
    text = ". ".join(p[0].upper() + p[1:] for p in parts) + "."
    return {"rating": rating, "text": text, "author": random.choice(
        ["Айгерим", "Нурлан", "Жылдыз", "Бакыт", "Елена", "Азамат", "Чолпон", "Тимур", "Асель", "Мээрим", "Ольга", "Эрлан"]) + " (демо)"}


def place(district):
    lat, lon = DISTRICTS[district]
    return round(lat + random.uniform(-0.012, 0.012), 5), round(lon + random.uniform(-0.016, 0.016), 5)


clinics = []
cid = 1
for i, district in enumerate([d for d in DISTRICTS for _ in range(3)]):
    n = [1, 2, 4, 6, 7, 8, 10, 11, 12, 14, 15, 17][i]
    lat, lon = place(district)
    specs = GOV_SPECS[:6] + random.sample(GOV_SPECS[6:], 2)
    profile = ({"doctors": 0.6, "queue": 0.25, "price": 0.95, "staff": 0.4, "clean": 0.4}, {})
    clinics.append({
        "id": cid, "name": f"ЦСМ №{n}", "type": "gov", "district": district,
        "address": f"{random.choice(STREETS[district])}, {random.randint(1, 180)}",
        "lat": lat, "lon": lon, "hours": "Пн–Пт 8:00–17:00, Сб 9:00–13:00",
        "phone": "+996 312 00-00-" + f"{cid:02d}",
        "services": [{"specialty": s, "price": 0, "doctor": None} for s in specs],
        "reviews": [review(profile) for _ in range(random.randint(4, 7))],
        "bookingUrl": "https://mis.med.kg",
    })
    cid += 1

DOCTORS = ["Асанова Г.К.", "Токтогулов Б.А.", "Ким Е.В.", "Мамытова А.Т.", "Сыдыков Н.Ж.", "Петренко О.И.",
           "Абдыкадырова Ж.М.", "Иманалиев Т.С.", "Осмонова Ч.Б.", "Курманбеков Э.Р.", "Белова И.Н.", "Жумабаева А.А."]
for name, specs in PRIVATE:
    district = random.choice(list(DISTRICTS))
    lat, lon = place(district)
    q = random.random()
    profile = ({"doctors": 0.75 + q * 0.2, "queue": 0.4 + q * 0.5, "price": 0.3 + (1 - q) * 0.5,
                "staff": 0.6 + q * 0.3, "clean": 0.8}, {})
    services = []
    for s in specs:
        lo, hi = PRICE[s]
        boost = 1.0 + q * 0.35
        services.append({"specialty": s, "price": int(round(random.uniform(lo, hi) * boost / 50) * 50),
                         "doctor": random.choice(DOCTORS)})
    clinics.append({
        "id": cid, "name": name, "type": "private", "district": district,
        "address": f"{random.choice(STREETS[district])}, {random.randint(1, 220)}",
        "lat": lat, "lon": lon,
        "hours": random.choice(["Пн–Сб 8:00–20:00", "Ежедневно 9:00–21:00", "Пн–Пт 8:30–19:00, Сб 9:00–15:00"]),
        "phone": "+996 555 00-0" + f"{cid:03d}",
        "services": services,
        "reviews": [review(profile) for _ in range(random.randint(5, 10))],
        "bookingUrl": None,
    })
    cid += 1

(OUT / "specialties.json").write_text(json.dumps(
    [{"id": a, "name": b, "nameKg": c, "about": d} for a, b, c, d in SPECIALTIES], ensure_ascii=False, indent=1))
(OUT / "clinics.json").write_text(json.dumps(clinics, ensure_ascii=False, indent=1))
print(f"{len(clinics)} clinics, {len(SPECIALTIES)} specialties")
