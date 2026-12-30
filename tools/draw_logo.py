"""Draw Biscuit's logo: a scalloped biscuit whose dimples are a remote's arrow pad. Writes the Android drawables."""
import math
from pathlib import Path

RES = Path(__file__).resolve().parent.parent / "app/src/main/res/drawable"
HEAD = '''<!-- Written by tools/draw_logo.py -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{w}dp" android:height="{w}dp" android:viewportWidth="108" android:viewportHeight="108">
'''


def f(x):
    return f"{x:.2f}".rstrip("0").rstrip(".")


def biscuit(radius, scallops=16):
    """Rounded bumps around a circle."""
    points = [(54 + radius * math.cos(2 * math.pi * i / scallops - math.pi / 2),
               54 + radius * math.sin(2 * math.pi * i / scallops - math.pi / 2)) for i in range(scallops)]
    bump = f(radius * math.sin(math.pi / scallops) * 1.12)
    path = f"M{f(points[0][0])},{f(points[0][1])}"
    for x, y in points[1:] + points[:1]:
        path += f"A{bump},{bump} 0,0 1,{f(x)} {f(y)}"
    return path + "z"


def circle(x, y, r):
    return f"M{f(x - r)},{f(y)}a{f(r)},{f(r)} 0,1 1,{f(2 * r)} 0a{f(r)},{f(r)} 0,1 1,{f(-2 * r)} 0z"


def fill(color, path, extra=""):
    return f'    <path android:fillColor="{color}" android:pathData="{path}"{extra} />\n'


def dimples(scale):
    d, r = 15 * scale, 3.4 * scale
    return "".join(circle(54 + x * d, 54 + y * d, r) for x, y in ((0, -1), (1, 0), (0, 1), (-1, 0))) + circle(54, 54, 6 * scale)


def logo(scale):
    r = 29 * scale
    return (fill("#C98235", biscuit(r)) + fill("#F2B45A", biscuit(r * 0.93)) + fill("#F9CB82", circle(54, 54, r * 0.79))
            + fill("#7A4517", dimples(scale)))


(RES / "biscuit.xml").write_text(HEAD.format(w=108) + logo(1.7) + "</vector>\n", encoding="ascii", newline="\n")
(RES / "ic_launcher_front.xml").write_text(HEAD.format(w=108) + logo(0.98) + "</vector>\n", encoding="ascii", newline="\n")
(RES / "ic_launcher_mono.xml").write_text(
    HEAD.format(w=108) + fill("#FFFFFF", biscuit(28.4) + dimples(0.98), ' android:fillType="evenOdd"') + "</vector>\n",
    encoding="ascii", newline="\n")
(RES / "ic_launcher_back.xml").write_text(
    '<shape xmlns:android="http://schemas.android.com/apk/res/android">\n'
    '    <gradient android:angle="270" android:startColor="#3B2A1F" android:endColor="#1B1512" />\n</shape>\n',
    encoding="ascii", newline="\n")
