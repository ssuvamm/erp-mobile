"""Turn Frappe's Lucide sprite into the compact icon table the app draws from.

Usage: python scripts/icons.py <frappe checkout>/frappe/public/icons/lucide/icons.svg

Each output line is "name<TAB>path data". Lucide icons are 24x24 outlines with one stroke style, so
the shapes can be merged into one path. Icons are ISC licensed, see docs/NOTICES.md.
"""
import os
import re
import sys

OUT = os.path.join(os.path.dirname(__file__), "..", "android", "app", "src", "main", "assets", "icons.tsv")


NUMBER = r"[-+]?(?:\d*\.\d+|\d+\.?)(?:e[-+]?\d+)?"


def absolute_start(d):
    """A path may open with a relative "m". Once merged behind another path that would shift it."""
    d = d.strip()
    if not d.startswith("m"):
        return d
    x, y, rest = re.match(rf"m\s*({NUMBER})[\s,]*({NUMBER})[\s,]*(.*)", d, re.S).groups()
    # Further number pairs after "m" are relative lines.
    return f"M{x} {y}" + ("l" if re.match(NUMBER, rest) else "") + rest


def shape_path(tag, a):
    n = {k: float(v) for k, v in a.items() if re.fullmatch(r"-?[\d.]+", v)}
    if tag == "path":
        return absolute_start(a["d"])
    if tag == "line":
        return f"M{a['x1']} {a['y1']}L{a['x2']} {a['y2']}"
    if tag in ("polyline", "polygon"):
        return "M" + a["points"].replace(",", " ") + ("Z" if tag == "polygon" else "")
    if tag in ("circle", "ellipse"):
        rx, ry = (n["r"], n["r"]) if tag == "circle" else (n["rx"], n["ry"])
        cx, cy = n["cx"], n["cy"]
        return f"M{cx - rx:g} {cy:g}a{rx:g} {ry:g} 0 1 0 {2 * rx:g} 0a{rx:g} {ry:g} 0 1 0 {-2 * rx:g} 0Z"
    x, y, w, h = n.get("x", 0), n.get("y", 0), n["width"], n["height"]
    r = min(n.get("rx", n.get("ry", 0)), w / 2, h / 2)
    if not r:
        return f"M{x:g} {y:g}h{w:g}v{h:g}h{-w:g}Z"
    arc = f"a{r:g} {r:g} 0 0 1 "
    return (f"M{x + r:g} {y:g}h{w - 2 * r:g}{arc}{r:g} {r:g}v{h - 2 * r:g}{arc}{-r:g} {r:g}"
            f"h{2 * r - w:g}{arc}{-r:g} {-r:g}v{2 * r - h:g}{arc}{r:g} {-r:g}Z")


def main():
    with open(sys.argv[1], encoding="utf8") as f:
        sprite = f.read()
    lines = []
    for name, body in re.findall(r'<symbol[^>]*id="icon-([^"]+)">(.*?)</symbol>', sprite, re.S):
        shapes = re.findall(r"<(path|circle|rect|line|polyline|polygon|ellipse)\b([^>]*)/>", body)
        attrs = [(tag, dict(re.findall(r'([\w-]+)="([^"]*)"', raw))) for tag, raw in shapes]
        # A few extras are filled 16px shapes in another style. They would draw wrong as outlines.
        if not attrs or any("transform" in a or a.get("stroke") == "none" for _, a in attrs):
            continue
        lines.append(name + "\t" + " ".join(shape_path(t, a) for t, a in attrs))
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf8", newline="\n") as f:
        f.write("\n".join(sorted(lines)))
    print(len(lines), "icons,", os.path.getsize(OUT) // 1024, "KB")


main()
