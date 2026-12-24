"""Convert a lens-bench lens into a LensTool2 prescription.

lens-bench (https://anvcor.github.io/lens-bench) keeps one JSON file per lens
under data/lenses/. The lens KEY is the "id" field of that file, which is also
the file name without ".json", e.g. leica-apo-summicron-sl-35mm-f2-asph.
Use --find to search for keys.

The output follows the layout described in Documentation/LENSTOOL2.md. Glass
index and Abbe number are taken from Documentation/GLASS_CATALOGS.md, so the
values written match what LensTool2 resolves for the named glass.

usage:
  lensbench_import.py --find summicron-sl
  lensbench_import.py KEY [options]

examples:
  lensbench_import.py leica-apo-summicron-sl-35mm-f2-asph --fno 2 \\
      --name "Leica Apo-Summicron-SL 35 f/2" \\
      --patent-from jfotoptix/leica-sl-apo-summicron-50mm-f2/US11199683_Example01.txt \\
      --example 3 --out-dir jfotoptix/leica-sl-apo-summicron-35mm-f2

Limits:
  * Zooms are not supported. One configuration is written (--config, default
    0). It must be focused at infinity. Configurations that change a radius
    are rejected.
  * A catalog glass with an index/Abbe offset (NAME~dnd~dvd) is rejected.
  * Even aspheres only. Odd-power (ODD, XODD) and diffractive (DOE) surfaces
    are rejected.
  * The stop must be a separate plane surface in air.
  * The stop diameter is computed from a paraxial trace at the d line for the
    f-number written to the file.
"""
import argparse
import json
import math
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
CATALOG_SUFFIXES = ("hoya", "ohara", "schott", "hikari", "corning", "sumita", "cdgm")
PATENT_KEYS = ("country", "number", "example", "year applied", "inventors",
               "current assignee", "original assignee", "link")


def die(msg):
    sys.exit("error: " + msg)


def load_catalogs(path):
    """name -> (catalog, nd text, vd text); first catalog listed wins, as in LensTool2."""
    by_name, by_cat, cat = {}, {}, None
    for line in open(path, encoding="utf8"):
        m = re.match(r"## (\S+)\s*$", line)
        if m:
            cat = m.group(1)
            continue
        if not cat or not line.startswith("| "):
            continue
        c = [x.strip() for x in line.strip().strip("|").split("|")]
        try:
            float(c[1]), float(c[2])
        except (ValueError, IndexError):
            continue
        entry = (cat, c[1], c[2])
        by_name.setdefault(c[0], entry)
        by_cat[(c[0], cat.lower())] = entry
    if not by_name:
        die("no glasses found in " + path)
    return by_name, by_cat


class Material:
    def __init__(self, nd, vd, nd_text, vd_text, name=None, catalog=None):
        self.nd, self.vd = nd, vd
        self.nd_text, self.vd_text = nd_text, vd_text
        self.name, self.catalog = name, catalog


def parse_material(token, by_name, by_cat, overrides, warnings):
    """lens-bench material column: '-', NAME, NAME_CATALOG, NAME~dnd~dvd, nd/vd, or a MIL code."""
    t = token.strip()
    if t in ("-", "") or t.lower() == "air":
        return None
    if t in overrides:
        nd, vd = overrides[t]
        return Material(nd, vd, repr(nd), repr(vd))
    if "~" in t:
        die(f"glass '{t}' is a catalog glass with an index/Abbe offset, which is not supported; "
            f"supply it with --glass \"{t}=nd,vd\"")
    if "/" in t:
        p = t.split("/")
        try:
            nd, vd = float(p[0]), float(p[1])
            return Material(nd, vd, repr(nd), repr(vd))
        except ValueError:
            pass
    mil = re.sub(r"[.\s]", "", t)
    if re.fullmatch(r"\d{6}", mil):
        nd, vd = 1 + int(mil[:3]) / 1000.0, int(mil[3:]) / 10.0
        return Material(nd, vd, repr(nd), repr(vd))
    entry = by_name.get(t)
    name = t
    if entry is None and "_" in t:
        head, suffix = t.rsplit("_", 1)
        if suffix.lower() in CATALOG_SUFFIXES:
            entry, name = by_cat.get((head, suffix.lower())), head
    if entry is None:
        die(f"glass '{t}' is not in GLASS_CATALOGS.md; supply it with --glass \"{t}=nd,vd\"")
    return Material(float(entry[1]), float(entry[2]), entry[1], entry[2], name, entry[0])


def plain(text):
    """Source digits, with lens-bench's long decimal form (0.0000428...) rewritten."""
    f = float(text)
    if f != 0 and abs(f) < 1e-3 and "e" not in text.lower():
        return repr(f)
    return text


def parse_rows(tx, by_name, by_cat, overrides, warnings):
    surfs = []
    for n, line in enumerate(tx.split("\n"), 1):
        tk = line.split()
        if not tk:
            continue
        if len(tk) < 3:
            die(f"surface {n}: cannot parse '{line}'")
        for bad in ("ODD", "XODD", "DOE"):
            if any(x.upper() == bad for x in tk[4:]):
                die(f"surface {n}: {bad} surfaces are not supported")
        radius = None if tk[0].lower() in ("inf", "infinity") or float(tk[0]) == 0 else float(tk[0])
        sd = None
        if len(tk) > 3 and tk[3] != "-":
            sd = float(tk[3])
        conic = tk[4] if len(tk) > 4 else None
        coeffs = tk[5:]
        surfs.append(dict(R=radius, R_text=tk[0], T=float(tk[1]),
                          mat=parse_material(tk[2], by_name, by_cat, overrides, warnings),
                          sd=sd, conic=conic, coeffs=coeffs,
                          aspheric=bool(coeffs) or (conic is not None and float(conic) != 0)))
    return surfs


def trace(surfs, first, last):
    """Paraxial marginal ray, unit height, object at infinity, over surfaces [first, last)."""
    y, u, n, heights = 1.0, 0.0, 1.0, []
    for i in range(first, last):
        s = surfs[i]
        n2 = s["mat"].nd if s["mat"] else 1.0
        c = 0.0 if s["R"] is None else 1.0 / s["R"]
        heights.append(y)
        u = (n * u - y * c * (n2 - n)) / n2
        if i < last - 1:
            y += s["T"] * u
        n = n2
    return -1.0 / (n * u), heights


def read_patent(path):
    info, section = {}, None
    for line in open(path, encoding="utf8"):
        line = line.rstrip("\r\n")
        if line.startswith("["):
            section = line.strip()
        elif section == "[patent info]" and "\t" in line:
            k, v = line.split("\t", 1)
            info[k.strip()] = v.strip()
    if not info:
        die("no [patent info] section in " + path)
    return info


def find(lens_dir, text):
    index = os.path.join(os.path.dirname(lens_dir), "index.js")
    names = {}
    if os.path.exists(index):
        for m in re.finditer(r'\{"id":"([^"]+)","name":"([^"]*)"', open(index, encoding="utf8").read()):
            names[m.group(1)] = m.group(2)
    words = text.lower().split()
    for f in sorted(os.listdir(lens_dir)):
        if not f.endswith(".json"):
            continue
        key = f[:-5]
        hay = (key + " " + names.get(key, "")).lower()
        if all(w in hay for w in words):
            print(f"{key}\t{names.get(key, '')}")


def main():
    ap = argparse.ArgumentParser(description="Convert a lens-bench lens into a LensTool2 prescription.",
                                 epilog="KEY is the lens-bench id: the file name under data/lenses without .json.")
    ap.add_argument("key", nargs="?", help="lens-bench lens id")
    ap.add_argument("--find", metavar="TEXT", help="list keys whose id or name contains every word of TEXT")
    ap.add_argument("--lens-bench", metavar="DIR", default=os.environ.get("LENS_BENCH") or os.path.join(os.path.dirname(REPO), "lens-bench"),
                    help="lens-bench checkout (default: $LENS_BENCH, else ../lens-bench beside this repository)")
    ap.add_argument("--out-dir", metavar="DIR", help="folder to write into (default: jfotoptix/KEY beside this script)")
    ap.add_argument("--out-name", metavar="FILE", help="file name (default: <patent number>_Example<nn>.txt, else KEY.txt)")
    ap.add_argument("--stdout", action="store_true", help="print the prescription instead of writing a file")
    ap.add_argument("--force", action="store_true", help="overwrite an existing file")
    ap.add_argument("--name", help="lens name for the title and report (default: the lens-bench name)")
    ap.add_argument("--focal-length", type=float, help="focal length to record (default: the mm figure in the lens name, else the computed EFL)")
    ap.add_argument("--fno", type=float, help="f-number to record (default: the lens-bench value)")
    ap.add_argument("--angle-of-view", type=float, help="full angle of view in degrees (default: derived from the lens-bench field)")
    ap.add_argument("--image-circle", type=float, help="image circle diameter in mm (default: twice the lens-bench image height)")
    ap.add_argument("--config", type=int, default=0, help="lens-bench configuration index (default 0)")
    ap.add_argument("--glass", action="append", default=[], metavar="NAME=nd,vd", help="index and Abbe number for a material not in the catalogs; repeatable")
    ap.add_argument("--status", choices=("TODO", "Candidate", "Accepted"), help="status row for [report data]")
    ap.add_argument("--patent-from", metavar="FILE", help="copy [patent info] from an existing prescription")
    for k in PATENT_KEYS:
        ap.add_argument("--" + k.replace(" ", "-"), dest="p_" + k.replace(" ", "_"), help=f"[patent info] {k}")
    a = ap.parse_args()

    lens_dir = os.path.join(a.lens_bench, "data", "lenses")
    if not os.path.isdir(lens_dir):
        die(f"{lens_dir} not found; pass --lens-bench")
    if a.find is not None:
        find(lens_dir, a.find)
        return
    if not a.key:
        ap.error("KEY or --find is required")
    src = os.path.join(lens_dir, a.key + ".json")
    if not os.path.exists(src):
        die(f"no lens '{a.key}' in {lens_dir}; try --find")
    j = json.load(open(src, encoding="utf8"))

    overrides = {}
    for g in a.glass:
        try:
            name, v = g.split("=", 1)
            nd, vd = (float(x) for x in v.split(","))
        except ValueError:
            die(f"--glass expects NAME=nd,vd, got '{g}'")
        overrides[name.strip()] = (nd, vd)

    warnings = []
    by_name, by_cat = load_catalogs(os.path.join(REPO, "Documentation", "GLASS_CATALOGS.md"))
    surfs = parse_rows(j["tx"], by_name, by_cat, overrides, warnings)
    n = len(surfs)

    # selected configuration
    cfgs = j.get("cfgs") or []
    cfg = {}
    if cfgs:
        if not 0 <= a.config < len(cfgs):
            die(f"--config {a.config} is out of range; the lens has {len(cfgs)} configurations")
        cfg = cfgs[a.config]
        if cfg.get("rdy"):
            die("the configuration changes a radius, which is not supported")
        if cfg.get("obj") is not None:
            die(f"configuration {a.config} ('{cfg.get('title')}') is focused at {cfg['obj']} mm, not infinity")
        for k, v in (cfg.get("thi") or {}).items():
            surfs[int(k)]["T"] = v
    elif a.config:
        die("the lens has no configurations")
    if j.get("objd") is not None and not cfgs:
        die(f"the lens is focused at {j['objd']} mm, not infinity")

    stop = j.get("stop")
    if not stop or not 1 <= stop <= n:
        die("the lens does not identify a stop surface")
    stop -= 1
    if surfs[stop]["R"] is not None or surfs[stop]["mat"] or (stop > 0 and surfs[stop - 1]["mat"]):
        die(f"the stop is on surface {stop + 1}, which is not a separate plane surface in air")

    sd = j.get("sdDraw") or j.get("sdAp") or []
    for i, s in enumerate(surfs):
        if i < len(sd) and sd[i] is not None:
            s["sd"] = sd[i]
        if s["sd"] is None and i != stop:
            die(f"surface {i + 1} has no semi-diameter")

    efl, heights = trace(surfs, 0, n)
    fno = a.fno or cfg.get("fno") or j.get("fno")
    if not fno:
        die("the lens has no f-number; pass --fno")
    stop_diameter = heights[stop] * efl / fno

    name = a.name or j.get("name") or a.key
    focal = a.focal_length
    if focal is None:
        m = re.search(r"(\d+(?:\.\d+)?)\s*mm", name, re.I) or re.search(r"(\d+(?:\.\d+)?)\s*mm", j.get("name") or "", re.I)
        focal = float(m.group(1)) if m else round(efl, 1)
    fov, fmode = j.get("fov"), j.get("fmode")
    aov = a.angle_of_view
    if aov is None:
        if not fov:
            die("the lens has no field; pass --angle-of-view")
        aov = round(2 * fov if fmode == "angle" else 2 * math.degrees(math.atan(fov / efl)), 1)
    circle = a.image_circle
    if circle is None and fmode == "height" and fov:
        circle = round(2 * fov, 4)

    # patent info
    patent = read_patent(a.patent_from) if a.patent_from else {}
    for k in PATENT_KEYS:
        v = getattr(a, "p_" + k.replace(" ", "_"))
        if v is not None:
            patent[k] = v
    if patent.get("number") and "country" not in patent:
        m = re.match(r"[A-Za-z]{2}", patent["number"])
        if m:
            patent["country"] = m.group(0).upper()
    number, example = patent.get("number"), patent.get("example")

    title = name
    if number:
        title = f"{number} Example {example} ({name})" if example else f"{number} ({name})"

    # a plane parallel plate in front of the image is the sensor cover glass
    cover = n >= 3 and surfs[-2]["R"] is None and surfs[-1]["R"] is None and surfs[-2]["mat"] and not surfs[-1]["mat"]

    out = ["[descriptive data]", f"title\t{title}", "[constants]", "[variable distances]",
           f"Focal Length\t{focal}", f"Angle of View\t{aov}", f"F-Number\t{float(fno)}"]
    if circle is not None:
        out.append(f"Image Height\t{circle}")
    out += ["Magnification\t0", f"Bf\t{round(float(surfs[-1]['T']), 10)}", "[lens data]"]
    asph = []
    for i, s in enumerate(surfs):
        sid, t, m = i + 1, repr(round(float(s["T"]), 10)), s["mat"]
        if i == stop:
            out.append(f"{sid}\tAS\t{t}\t\t{stop_diameter:.4f}")
            continue
        radius = "CG" if cover and i >= n - 2 else ("Infinity" if s["R"] is None else s["R_text"])
        d = float(round(2 * s["sd"], 4))
        if m is None:
            out.append(f"{sid}\t{radius}\t{t}\t\t{d}")
        elif m.name:
            out.append(f"{sid}\t{radius}\t{t}\t{m.nd_text}\t{d}\t{m.vd_text}\t{m.name}\t{m.catalog}")
        else:
            out.append(f"{sid}\t{radius}\t{t}\t{m.nd_text}\t{d}\t{m.vd_text}")
        if s["aspheric"]:
            if s["R"] is None:
                die(f"surface {sid} is an aspheric plane, which is not supported")
            asph.append("\t".join([str(sid), s["R_text"], plain(s["conic"])] + [plain(x) for x in s["coeffs"]]))
    out.append("[aspherical data]")
    out += asph
    out += ["[notes]", f"Specs from lens-bench (https://anvcor.github.io/lens-bench), lens {a.key}"]
    if patent:
        out.append("[patent info]")
        out += [f"{k}\t{patent[k]}" for k in PATENT_KEYS if k in patent]
    out += ["[report data]", f"lens name\t{name} (via lens-bench)"]
    if a.status:
        out.append(f"status\t{a.status}")
    text = "\n".join(out) + "\n"

    for w in warnings:
        print("warning: " + w, file=sys.stderr)
    print(f"{a.key}: {n} surfaces, {len(asph)} aspheric, EFL {efl:.3f} mm at the d line, "
          f"stop diameter {stop_diameter:.4f} mm at f/{fno:g}", file=sys.stderr)
    if len(cfgs) > 1:
        print(f"configuration {a.config} ('{cfg.get('title')}') of {len(cfgs)} written", file=sys.stderr)

    if a.stdout:
        sys.stdout.write(text)
        return
    out_dir = a.out_dir or os.path.join(HERE, "jfotoptix", a.key)
    out_name = a.out_name
    if not out_name:
        if number and example and str(example).isdigit():
            out_name = f"{number}_Example{int(example):02d}.txt"
        else:
            out_name = (number or a.key) + ".txt"
    path = os.path.join(out_dir, out_name)
    if os.path.exists(path) and not a.force:
        die(f"{path} exists; pass --force to overwrite")
    os.makedirs(out_dir, exist_ok=True)
    with open(path, "w", encoding="utf8", newline="\n") as f:
        f.write(text)
    print("wrote " + path, file=sys.stderr)


if __name__ == "__main__":
    main()
