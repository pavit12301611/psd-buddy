#!/usr/bin/env python3
"""Convert Android VectorDrawable XML (the phone's Kiki faces & emotes) to SVG.

The phone app draws its mascot as vector drawables; Android pathData is SVG
path syntax, so this copies the geometry 1:1 into SVGs the GNOME Shell
extension can render — the exact same face as the phone.

Usage: python3 vector2svg.py <drawable.xml> [<drawable.xml> ...] --out <dir>
"""
import re
import sys
from pathlib import Path
from xml.etree import ElementTree as ET

A = "{http://schemas.android.com/apk/res/android}"


def color(value: str):
    """#AARRGGBB or #RRGGBB → (fill, opacity)."""
    if not value:
        return None, 1.0
    value = value.lstrip("#")
    if len(value) == 8:
        alpha = int(value[:2], 16) / 255.0
        return "#" + value[2:], round(alpha, 3)
    return "#" + value, 1.0


def attr(node, name, default=None):
    return node.get(A + name, default)


def convert(src: Path) -> str:
    root = ET.fromstring(src.read_text())
    vw = attr(root, "viewportWidth", "68")
    vh = attr(root, "viewportHeight", "68")
    parts = []

    def walk(node, transform=""):
        tag = node.tag.split("}")[-1]
        if tag == "group":
            tx = attr(node, "translateX", "0")
            ty = attr(node, "translateY", "0")
            sx = attr(node, "scaleX", "1")
            sy = attr(node, "scaleY", "1")
            rot = attr(node, "rotation", "0")
            cx = attr(node, "pivotX", "0")
            cy = attr(node, "pivotY", "0")
            t = transform
            t += f" translate({tx},{ty})"
            if rot and rot != "0":
                t += f" rotate({rot},{cx},{cy})"
            if sx != "1" or sy != "1":
                t += f" scale({sx},{sy})"
            parts.append(f'<g transform="{t.strip()}">')
            for child in node:
                walk(child, "")
            parts.append("</g>")
        elif tag == "path":
            data = attr(node, "pathData")
            if not data:
                return
            fill, fop = color(attr(node, "fillColor"))
            stroke, sop = color(attr(node, "strokeColor"))
            sw = attr(node, "strokeWidth")
            cap = {"round": "round", "square": "square"}.get(attr(node, "strokeLineCap", ""), "")
            join = {"round": "round", "bevel": "bevel"}.get(attr(node, "strokeLineJoin", ""), "")
            attrs = [f'd="{data}"']
            if fill:
                attrs.append(f'fill="{fill}"')
                if fop != 1.0:
                    attrs.append(f'fill-opacity="{fop}"')
            else:
                attrs.append('fill="none"')
            if stroke:
                attrs.append(f'stroke="{stroke}"')
                if sop != 1.0:
                    attrs.append(f'stroke-opacity="{sop}"')
                if sw:
                    attrs.append(f'stroke-width="{sw}"')
                if cap:
                    attrs.append(f'stroke-linecap="{cap}"')
                if join:
                    attrs.append(f'stroke-linejoin="{join}"')
            parts.append("<path " + " ".join(attrs) + "/>")
        else:
            for child in node:
                walk(child, transform)

    for child in root:
        walk(child)
    body = "\n  ".join(parts)
    return (f'<svg xmlns="http://www.w3.org/2000/svg" '
            f'viewBox="0 0 {vw} {vh}" width="{vw}" height="{vh}">\n  {body}\n</svg>\n')


def main() -> int:
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    out = Path("faces")
    if "--out" in sys.argv:
        out = Path(sys.argv[sys.argv.index("--out") + 1])
        args = [a for a in args if a != str(out)]
    out.mkdir(parents=True, exist_ok=True)
    for name in args:
        src = Path(name)
        svg = convert(src)
        target = out / (src.stem + ".svg")
        target.write_text(svg)
        print(f"{src.name} -> {target}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
