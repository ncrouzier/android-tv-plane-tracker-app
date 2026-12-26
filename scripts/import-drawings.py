#!/usr/bin/env python3
"""Turns Plane Watch's silhouettes into app/src/main/assets/drawings.txt.

    pip install svgelements
    git clone --depth 1 https://github.com/plane-watch/pw-silhouettes
    scripts/import-drawings.py pw-silhouettes

Leaves out the "Reference Artwork" layer that some files have, and any embedded pictures: those belong to others.
Each line is a type code, then its parts. A part is F (filled) or L (line only), then SVG path data.
"""
import os, re, sys, tempfile
import xml.etree.ElementTree as ET
from svgelements import SVG, Path, Shape

SVGNS, INK = "http://www.w3.org/2000/svg", "{http://www.inkscape.org/namespaces/inkscape}"
ET.register_namespace("", SVGNS)
source = sys.argv[1]
out = os.path.join(os.path.dirname(__file__), "../app/src/main/assets/drawings.txt")


def frame(code):
    """The still picture for a type: its own file, or the first frame of a moving one."""
    for name in (code + ".svg", code + "-1.svg"):
        if os.path.exists(os.path.join(source, "silhouettes", name)):
            return os.path.join(source, "silhouettes", name)


def artwork(path):
    root = ET.parse(path).getroot()
    for e in list(root):
        if "reference" in e.get(INK + "label", "").lower():
            root.remove(e)
    # At least one file has a reference picture inside the artwork layer.
    for parent in root.iter():
        for e in [e for e in parent if e.tag.endswith("}image")]:
            parent.remove(e)
    return root


def parts(path):
    with tempfile.NamedTemporaryFile("wb", suffix=".svg") as f:
        ET.ElementTree(artwork(path)).write(f)
        f.flush()
        for s in SVG.parse(f.name).elements():
            if not isinstance(s, Shape) or s.values.get("display") == "none":
                continue
            p = Path(s)
            p.reify()
            p.approximate_arcs_with_cubics()
            d = p.d(relative=False, smooth=False)
            d = re.sub(r"-?\d*\.?\d+(?:e-?\d+)?", lambda m: format(round(float(m[0]), 1), "g"), d)
            filled = s.fill is not None and s.fill.value is not None and s.fill.alpha > 0
            yield ("F" if filled else "L") + d.replace(",", " ")


names = {re.sub(r"(-\d)?\.svg$", "", f) for f in os.listdir(os.path.join(source, "silhouettes"))}
codes = sorted(n for n in names if re.fullmatch(r"[A-Z][A-Z0-9]{2,3}|B190D", n))  # not the parachutist or the fire engine
with open(out, "w") as f:
    f.write("# Adapted from https://github.com/plane-watch/pw-silhouettes by Plane Watch Contributors, CC BY-NC-SA 4.0\n")
    for code in codes:
        drawing = list(parts(frame(code)))
        if not drawing:
            sys.exit(f"{code}: nothing to draw")
        f.write(code.replace("B190D", "B190") + "|" + "|".join(drawing) + "\n")
