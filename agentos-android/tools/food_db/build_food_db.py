#!/usr/bin/env python3
"""AGENTOS_NUTRITION_PLAN.md Phase 3 — builds AgentOS's on-device food database.

Inputs (USDA FoodData Central, public domain / CC0 — https://fdc.nal.usda.gov/download-datasets):
  --fndds  unzipped FoodData_Central_survey_food_csv_2024-10-31   (foods as eaten, with portions)
  --sr     unzipped FoodData_Central_sr_legacy_food_csv_2018-04    (ingredients, for recipes)
  --recipes tools/food_db/indian_recipes.tsv                       (dishes FNDDS lacks)
  --aliases tools/food_db/aliases.tsv                              (what people say → food id)
Outputs (app/src/main/assets/food/):
  foods.tsv     id, source, name, then per-100 g: kcal protein carbs sugar fat satFat transFat fibre cholesterolMg sodiumMg
  portions.tsv  id, description, grams
  aliases.tsv   alias, id
Stdlib only. Run from agentos-android/:
  python3 tools/food_db/build_food_db.py --fndds <dir> --sr <dir>
"""
import argparse
import csv
import os
import sys

NUTRIENTS = [  # (USDA nutrient id, column)
    (1008, "kcal"), (1003, "protein"), (1005, "carbs"), (2000, "sugar"), (1004, "fat"),
    (1258, "satFat"), (1257, "transFat"), (1079, "fibre"), (1253, "cholesterolMg"), (1093, "sodiumMg"),
]
IDS = {n for n, _ in NUTRIENTS}
# FNDDS's food_nutrient.csv uses the older nutrient numbers (208 = energy…), SR Legacy the ids.
NUMBER_TO_ID = {208: 1008, 203: 1003, 205: 1005, 269: 2000, 204: 1004, 606: 1258, 605: 1257, 291: 1079, 601: 1253, 307: 1093}


def read_foods(d):
    return {r["fdc_id"]: r["description"] for r in csv.DictReader(open(os.path.join(d, "food.csv"), encoding="utf-8"))}


def read_nutrients(d, wanted_ids=None):
    out = {}
    for r in csv.DictReader(open(os.path.join(d, "food_nutrient.csv"), encoding="utf-8")):
        fid = r["fdc_id"]
        if wanted_ids is not None and fid not in wanted_ids:
            continue
        nid = int(r["nutrient_id"])
        nid = NUMBER_TO_ID.get(nid, nid)
        if nid in IDS and r["amount"] != "":
            out.setdefault(fid, {})[nid] = float(r["amount"])
    return out


def fmt(v):
    if v is None:
        return ""
    s = f"{v:.3f}".rstrip("0").rstrip(".")
    return s if s else "0"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--fndds", required=True)
    ap.add_argument("--sr", required=True)
    ap.add_argument("--recipes", default="tools/food_db/indian_recipes.tsv")
    ap.add_argument("--aliases", default="tools/food_db/aliases.tsv")
    ap.add_argument("--out", default="app/src/main/assets/food")
    a = ap.parse_args()

    fndds_foods = read_foods(a.fndds)
    fndds_nut = read_nutrients(a.fndds)
    sr_foods = read_foods(a.sr)

    recipes = []
    for line in open(a.recipes, encoding="utf-8"):
        if line.startswith("#") or not line.strip() or line.startswith("id\t"):
            continue
        rid, name, aliases, yield_g, portions, ingredients, note = line.rstrip("\n").split("\t")
        parts = [p.split(":") for p in ingredients.split(",")]
        recipes.append((rid, name, float(yield_g), portions, [(i, float(g)) for i, g in parts], note))
    needed_sr = {i for r in recipes for i, _ in r[4] if i in sr_foods}
    sr_nut = read_nutrients(a.sr, needed_sr)

    os.makedirs(a.out, exist_ok=True)
    rows, portion_rows = [], []
    for fid, desc in fndds_foods.items():
        n = fndds_nut.get(fid, {})
        if 1008 not in n:
            continue
        rows.append([f"fndds:{fid}", "FNDDS", desc] + [fmt(n.get(i)) for i, _ in NUTRIENTS])
    for r in csv.DictReader(open(os.path.join(a.fndds, "food_portion.csv"), encoding="utf-8")):
        if r["fdc_id"] in fndds_foods and r["gram_weight"] and r["portion_description"]:
            portion_rows.append([f"fndds:{r['fdc_id']}", r["portion_description"], fmt(float(r["gram_weight"]))])

    for rid, name, yield_g, portions, ingredients, note in recipes:
        total = {i: 0.0 for i in IDS}
        known = {i: True for i in IDS}
        for fid, grams in ingredients:
            src = sr_nut.get(fid) if fid in sr_foods else fndds_nut.get(fid)
            if src is None:
                sys.exit(f"recipe {rid}: unknown USDA id {fid}")
            if 1008 not in src:
                sys.exit(f"recipe {rid}: {fid} has no energy value")
            for i in IDS:
                if i in src:
                    total[i] += src[i] * grams / 100.0
                elif i not in (1257, 2000):  # trans fat / sugars are often unmeasured for ingredients
                    known[i] = known[i] and grams < 0.5
        per100 = {i: (total[i] * 100.0 / yield_g if known[i] else None) for i in IDS}
        rows.append([f"recipe:{rid}", "RECIPE", name] + [fmt(per100[i]) for i, _ in NUTRIENTS])
        for p in portions.split("|"):
            desc, grams = p.rsplit("=", 1)
            portion_rows.append([f"recipe:{rid}", desc.strip(), grams.strip()])

    header = ["id", "source", "name"] + [c for _, c in NUTRIENTS]
    with open(os.path.join(a.out, "foods.tsv"), "w", encoding="utf-8", newline="") as f:
        f.write("# USDA FoodData Central (FNDDS 2021-2023, release 2024-10-31; SR Legacy 2018-04), public domain (CC0), "
                "plus AgentOS recipes (tools/food_db/indian_recipes.tsv) computed from USDA ingredients. Values per 100 g.\n")
        f.write("\t".join(header) + "\n")
        for row in rows:
            f.write("\t".join(c.replace("\t", " ") for c in row) + "\n")
    # Aliases: the authored table plus each recipe's own; every target must exist.
    ids = {r[0] for r in rows}
    alias_rows = []
    for line in open(a.aliases, encoding="utf-8"):
        if line.startswith("#") or not line.strip() or line.startswith("alias\t"):
            continue
        alias, fid = line.rstrip("\n").split("\t")
        alias_rows.append([alias.strip().lower(), fid.strip()])
    for line in open(a.recipes, encoding="utf-8"):
        if line.startswith("#") or not line.strip() or line.startswith("id\t"):
            continue
        cols = line.rstrip("\n").split("\t")
        alias_rows += [[al.strip().lower(), f"recipe:{cols[0]}"] for al in cols[2].split("|") if al.strip()]
    seen = {}
    for alias, fid in alias_rows:
        if fid not in ids:
            sys.exit(f"alias {alias!r} points at unknown food {fid}")
        if alias in seen and seen[alias] != fid:
            sys.exit(f"alias {alias!r} points at both {seen[alias]} and {fid}")
        seen[alias] = fid
    with open(os.path.join(a.out, "aliases.tsv"), "w", encoding="utf-8", newline="") as f:
        f.write("alias\tid\n")
        for alias, fid in sorted(seen.items()):
            f.write(f"{alias}\t{fid}\n")
    print(f"{len(seen)} aliases")
    with open(os.path.join(a.out, "portions.tsv"), "w", encoding="utf-8", newline="") as f:
        f.write("id\tdescription\tgrams\n")
        for row in portion_rows:
            f.write("\t".join(c.replace("\t", " ") for c in row) + "\n")
    print(f"{len(rows)} foods ({len(recipes)} recipes), {len(portion_rows)} portions -> {a.out}")
    for rid, name, *_ in recipes:
        row = next(r for r in rows if r[0] == f"recipe:{rid}")
        print(f"  {name:32} " + " ".join(f"{c}={v}" for (_, c), v in zip(NUTRIENTS, row[3:]) if c in ("kcal", "protein", "carbs", "fat", "sodiumMg")))


if __name__ == "__main__":
    main()
