#!/usr/bin/env python3
"""Makes app/src/main/assets/towns.txt, which flight search uses, from OurAirports' airports.csv (public domain).

    curl -O https://raw.githubusercontent.com/davidmegginson/ourairports-data/main/airports.csv
    python3 scripts/import-towns.py airports.csv > app/src/main/assets/towns.txt

Each line: ICAO code|IATA code|town|airport|other names|latitude|longitude
"""
import csv
import re
import sys

for a in csv.DictReader(open(sys.argv[1], encoding="utf-8")):
    icao = a.get("icao_code") or a["ident"]
    if a["scheduled_service"] != "yes" or not re.fullmatch("[A-Z][A-Z0-9]{3}", icao):
        continue
    town = re.split(r"[(,/]", a["municipality"])[0].strip()
    # Names in other alphabets cannot be typed on most TVs.
    others = [k.strip() for k in a["keywords"].split(",") if k.strip().isascii()][:6]
    cells = [icao, a["iata_code"], town, a["name"], ",".join(filter(None, others)), f"{float(a['latitude_deg']):.2f}", f"{float(a['longitude_deg']):.2f}"]
    print("|".join(c.replace("|", " ") for c in cells))
