"""Собирает базы описаний ошибок для приложения из переведённых партий.

vag_ru.tsv: номера (VAG-COM 5 цифр / P-код / 6 цифр) через |, описание, источник.
sae_ru.tsv: код, описание (общие SAE J2012).
Номера проверяются на согласованность: старый номер 16384 + 1024·цифра + остаток = P-код; 6 цифр = P-код шестнадцатерично.
"""
import glob, json, os, re, sys

SRC, OUT, KT = sys.argv[1], sys.argv[2], sys.argv[3]


def old_to_p(n):
    if 16384 <= n < 16384 + 4 * 1024 and (n - 16384) % 1024 < 1000:
        return "P%d%03d" % ((n - 16384) // 1024, (n - 16384) % 1024)


def read(path):
    for line in open(path, encoding="utf-8"):
        line = line.rstrip("\n")
        if not line.strip(): continue
        k, v = line.split("\t", 1)
        yield k.strip(), v.strip()


RT_KEYS = set(json.load(open(os.path.join(SRC, "rt_clean.json"), encoding="utf-8"))) | {"18115|P1707|005895"}
vag, sae, dropped, n = {}, {}, [], 0
for b in sorted(glob.glob(os.path.join(SRC, "b0*.ru.tsv"))):
    for k, v in read(b):
        n += 1
        ids = k.split("|")
        p = [i for i in ids if re.fullmatch(r"[PBCU][0-9A-F]{4}", i)]
        # номер, противоречащий P-коду (ошибка в источнике), выбрасываем, остальные номера записи оставляем
        good = [i for i in ids if not (
            (re.fullmatch(r"\d{5}", i) and old_to_p(int(i)) and p and old_to_p(int(i)) != p[0]) or
            (re.fullmatch(r"\d{6}", i) and p and p[0][0] == "P" and "P%04X" % int(i) != p[0]))]
        if good != ids: dropped.append(k)
        if k in RT_KEYS: vag.setdefault("|".join(good), (v, "Ross-Tech"))
        else: sae.setdefault(k, v)

for k, v in read(os.path.join(SRC, "extra_vag.ru.tsv")):
    vag.setdefault(k, (v, "DQ200: перечень ремонтников мехатроника"))
for k, v in read(os.path.join(SRC, "u_codes.ru.tsv")):
    sae.setdefault(k, v)
for i in range(1, 13):
    base = 0x3401 + (i - 1) * 8
    for j, (part, what) in enumerate([("впускных клапанов / отключения", "обрыв цепи управления"), ("впускных клапанов / отключения", "цепь управления — работа"),
                                      ("впускных клапанов / отключения", "цепь управления — низкий уровень"), ("впускных клапанов / отключения", "цепь управления — высокий уровень"),
                                      ("выпускных клапанов", "обрыв цепи управления"), ("выпускных клапанов", "цепь управления — работа"),
                                      ("выпускных клапанов", "цепь управления — низкий уровень"), ("выпускных клапанов", "цепь управления — высокий уровень")]):
        code = "P%d" % (3401 + (i - 1) * 8 + j)
        sae.setdefault(code, "Цилиндр %d, управление %s: %s" % (i, part, what))
sae["P2A02"] = "Лямбда-зонд, ряд 1 датчик 3: диапазон / работа"

# прежние ручные описания приложения — только где новых нет
for code, text in re.findall(r'"([PU][0-9A-F]{4})" to "([^"]+)"', open(KT, encoding="utf-8").read()):
    sae.setdefault(code, text)

os.makedirs(OUT, exist_ok=True)
with open(os.path.join(OUT, "vag_ru.tsv"), "w", encoding="utf-8", newline="\n") as f:
    f.write("# Описания кодов ошибок VAG. Номера через |: VAG-COM (5 цифр), P-код, 6 цифр (шестнадцатеричный вид). Названия — по вики Ross-Tech (VCDS), перевод свой.\n")
    for k, (v, s) in vag.items(): f.write(f"{k}\t{v}\t{s}\n")
with open(os.path.join(OUT, "sae_ru.tsv"), "w", encoding="utf-8", newline="\n") as f:
    f.write("# Общие коды SAE J2012 (P0/P2/P3/U0). Основа — открытый список fabiovila/OBDIICodes (MIT), перевод свой.\n")
    for k in sorted(sae): f.write(f"{k}\t{sae[k]}\n")
print("vag", len(vag), "sae", len(sae), "dropped", dropped)
