"""Convert a lens-bench lens into a LensTool2 prescription.

lens-bench (https://anvcor.github.io/lens-bench) keeps one JSON file per lens
under data/lenses/. The lens KEY is the "id" field of that file, which is also
the file name without ".json", e.g. leica-apo-summicron-sl-35mm-f2-asph.
Use --find to search for keys.

The patent lens-bench names is looked up on the PhotonsToPhotos Optical Bench.
If it is there, that prescription is the baseline and lens-bench supplies glass
names and corrections; every number changed is listed. The original is saved
unchanged under its Optical Bench name, and the amended version beside it with a
-lens-bench suffix. If it is not there, the prescription is built from
lens-bench alone, without the suffix. --no-obench skips the lookup.

The output follows the layout described in Documentation/LENSTOOL2.md. Glass
index and Abbe number are taken from Documentation/GLASS_CATALOGS.md, so the
values written match what LensTool2 resolves for the named glass.

usage:
  lensbench_import.py --find summicron-sl
  lensbench_import.py KEY [options]

examples, from the repository root:
  lensbench_import.py sony-fe-70-200mm-f2-8-gm-oss-ii --out-dir Examples/jfotoptix/sony-70-200
  lensbench_import.py leica-apo-summicron-sl-35mm-f2-asph --fno 2 \\
      --name "Leica Apo-Summicron-SL 35 f/2" \\
      --patent-from Examples/jfotoptix/leica-sl-apo-summicron-50mm-f2/US11199683_Example01.txt \\
      --example 3 --out-dir Examples/jfotoptix/leica-sl-apo-summicron-35mm-f2

Zooms: only the shortest and longest focal lengths, focused at infinity, are
taken from lens-bench. They are selected by the scenarios row. With a baseline,
the airspaces of its other columns stay as published.

Limits:
  * The object must be at infinity. Configurations that change a radius are
    rejected.
  * The baseline must have the same surfaces and stop position as lens-bench. A
    cover glass that only lens-bench has is added.
  * A catalog glass with an index/Abbe offset (NAME~dnd~dvd) is rejected.
  * Even aspheres only. Odd-power (ODD, XODD) and diffractive (DOE) surfaces
    are rejected.
  * The stop must be a separate plane surface in air.
  * Without a baseline the stop diameter is computed from a paraxial trace at
    the d line for the f-number written to the file.
"""
import argparse
import json
import math
import os
import re
import sys
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.normpath(os.path.join(HERE, "..", "..", "..", ".."))     # HERE is rayoptics/src/main/python
CATALOG_SUFFIXES = ("hoya", "ohara", "schott", "hikari", "corning", "sumita", "cdgm")
OBENCH = "https://www.photonstophotos.net/GeneralTopics/Lenses/OpticalBench/"
FOCAL_MATCH = 0.03      # how far the two sources may differ in focal length
ZOOM_RATIO = 1.05       # focal length range above which a lens is a zoom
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
            float(c[1]), float(c[2]), float(c[3])
        except (ValueError, IndexError):
            continue
        entry = (cat, c[1], c[2], float(c[3]))
        by_name.setdefault(c[0], entry)
        by_cat[(c[0], cat.lower())] = entry
    if not by_name:
        die("no glasses found in " + path)
    return by_name, by_cat


class Material:
    def __init__(self, nd, vd, nd_text, vd_text, name=None, catalog=None, ne=None):
        self.nd, self.vd = nd, vd
        self.nd_text, self.vd_text = nd_text, vd_text
        self.name, self.catalog, self.ne = name, catalog, ne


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
    return Material(float(entry[1]), float(entry[2]), entry[1], entry[2], name, entry[0], entry[3])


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


def load_index(lens_dir):
    """lens-bench id -> index entry."""
    path = os.path.join(os.path.dirname(lens_dir), "index.js")
    if not os.path.exists(path):
        return {}
    text = open(path, encoding="utf8").read()
    entries, _ = json.JSONDecoder().raw_decode(text[text.index("["):])
    return {e["id"]: e for e in entries}


def find(lens_dir, text):
    index = load_index(lens_dir)
    words = text.lower().split()
    for f in sorted(os.listdir(lens_dir)):
        if not f.endswith(".json"):
            continue
        key = f[:-5]
        name = index.get(key, {}).get("name", "")
        if all(w in (key + " " + name).lower() for w in words):
            print(f"{key}\t{name}")


# ---------------------------------------------------------------- Optical Bench

def fetch(url):
    """Bytes at url, or None if it does not exist."""
    try:
        req = urllib.request.Request(url, headers={"User-Agent": "lensbench_import"})
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.read()
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        die(f"{url} returned HTTP {e.code}; --no-obench skips the Optical Bench")
    except OSError as e:
        die(f"could not reach {url}: {e}; --no-obench skips the Optical Bench")


def decode(raw):
    return (raw or b"").decode("utf8", errors="replace")


def patent_parts(text):
    """(country, digits) with punctuation, kind code and leading zeros removed."""
    t = text.upper().strip()
    m = re.fullmatch(r"JP\W*(\d{2})-(\d{6})\W*A\W*\((\d{4})\)", t)      # JP,07-318801,A(1995)
    if m:
        return "JP", m.group(3) + m.group(2)
    m = re.fullmatch(r"([A-Z]{2})(\d+)([A-Z]\d?)?", re.sub(r"[^A-Z0-9]", "", t))
    if not m:
        return None
    country, digits = m.group(1), m.group(2)
    if country == "US" and re.fullmatch(r"20\d{8}", digits):            # US2019018229
        digits = digits[:4] + "0" + digits[4:]
    return country, digits.lstrip("0")


def obench_number(parts):
    """The way the Optical Bench writes a patent number."""
    country, digits = parts
    if country == "US" and len(digits) < 9:
        return "US" + digits.zfill(9)
    if country in ("JP", "WO") and len(digits) == 10:
        return f"{country}{digits[:4]}-{digits[4:]}"
    return country + digits


def example_number(text):
    m = re.match(r"\s*0*(\d+)", str(text or ""))
    return int(m.group(1)) if m else None


def find_baseline(patent, example):
    """(file name, original bytes, description) from the Optical Bench, or None."""
    parts = patent_parts(patent)
    if not parts:
        print(f"patent '{patent}' is not in a form that can be looked up", file=sys.stderr)
        return None
    hub = decode(fetch(OBENCH + "OpticalBenchHub.htm"))
    listed = {}
    for m in re.finditer(r"PatentID: '([^']*)', ExampleID: '([^']*)', TaleID: '([^']*)', Description: '((?:[^'\\]|\\.)*)'", hub):
        pid, eid, tale, desc = m.groups()
        if patent_parts(pid) == parts:
            name = "_".join(x for x in (pid, eid, tale) if x) + ".txt"
            listed.setdefault(name, (example_number(eid.replace("Example", "")), desc.replace("\\'", "'")))
    if not listed and not hub.count("PatentID"):
        die("the Optical Bench Hub page has an unexpected layout; --no-obench skips it")
    names = [n for n, (ex, _) in listed.items() if example is None or ex == example]
    if len(names) > 1:
        die("several Optical Bench files match; choose one with --obench-file:\n  "
            + "\n  ".join(f"{n}  {listed[n][1]}" for n in names))
    if not names and example is not None:
        # many published files are not listed on the hub
        stem = f"{obench_number(parts)}_Example{example:02d}"
        names = [stem + "P.txt", stem + ".txt"]
    for n in names:
        raw = fetch(OBENCH + "Data/" + n)
        if "[lens data]" in decode(raw):
            return n, raw, listed.get(n, (None, None))[1]
    if listed:
        print("the Optical Bench has other examples of this patent: " + ", ".join(sorted(listed)), file=sys.stderr)
    return None


class Baseline:
    """An Optical Bench prescription, edited in place and written back out."""

    def __init__(self, text):
        self.sections = []
        for line in text.lstrip("\ufeff").splitlines():
            line = line.rstrip()
            if line.startswith("["):
                self.sections.append((line, []))
            elif line and self.sections:
                self.sections[-1][1].append(line.split("\t"))
        self.vars = self.section("[variable distances]")
        self.rows = self.section("[lens data]")
        self.rows[:] = [r for r in self.rows if not r[0].startswith("#")]
        self.asph = self.section("[aspherical data]")
        self.columns = max([len(r) - 1 for r in self.vars] or [0])
        self.changes = []

    def section(self, name, create=True):
        for n, rows in self.sections:
            if n == name:
                return rows
        rows = []
        if create:
            self.sections.append((name, rows))
        return rows

    def var(self, name):
        return next((r for r in self.vars if r[0] == name), None)

    def number(self, name, col):
        r = self.var(name)
        try:
            v = float(r[col + 1])
            return v if math.isfinite(v) else None
        except (TypeError, ValueError, IndexError):
            return None

    def put(self, name, col, text):
        r = self.var(name)
        if r is None:
            r = [name]
            self.vars.append(r)
        r += ["undefined"] * (self.columns + 1 - len(r))
        r[col + 1] = text

    def infinity_columns(self):
        out = []
        for c in range(self.columns):
            if self.number("Focal Length", c) is None:
                continue
            if self.var("Magnification"):
                ok = self.number("Magnification", c) == 0
            elif self.var("d0"):
                r = self.var("d0")
                ok = len(r) > c + 1 and r[c + 1].strip().lower() == "infinity"
            else:
                ok = True
            if ok:
                out.append(c)
        return out

    def text(self):
        out = []
        for name, rows in self.sections:
            out.append(name)
            out += ["\t".join(r) for r in rows]
        return "\n".join(out) + "\n"


def same(a, b):
    return math.isclose(a, b, rel_tol=1e-9)     # relative only: aspheric terms are tiny


def length(v):
    return repr(float(f"{float(v):.12g}"))


def is_cover(surfs):
    """A plane parallel plate in front of the image is the sensor cover glass."""
    return (len(surfs) >= 3 and surfs[-2]["R"] is None and surfs[-1]["R"] is None
            and surfs[-2]["mat"] is not None and surfs[-1]["mat"] is None)


def merge(base, surfs, stop, ends):
    """Apply lens-bench values to the baseline. ends is a list of (column, configuration)."""
    n, rows = len(surfs), base.rows
    change = lambda what, old, new: base.changes.append(f"{what}: {old} -> {new}")
    if len(rows) == n - 2 and is_cover(surfs):
        plate, tail = surfs[-2], surfs[-1]
        gap = ends[0][1]["T"][n - 1]
        if any(not same(e["T"][n - 1], gap) for _, e in ends):
            die("the gap behind the cover glass changes with zoom, which is not supported")
        last = rows[-1]
        name = "d" + last[0]
        if base.var(name):
            die(f"the Optical Bench file already has a variable '{name}'")
        # published back focus is in air; the plate and the gap behind it now take up part of it
        taken = plate["T"] / plate["mat"].nd + gap
        old = base.var(last[2])
        if old:
            old[0] = name
            for c in range(1, len(old)):
                try:
                    old[c] = length(float(old[c]) - taken)
                except ValueError:
                    pass
        else:
            for c in range(base.columns):
                base.put(name, c, length(float(last[2]) - taken))
        last[2] = name
        for c in range(base.columns):
            base.put("Bf", c, length(gap))
        first = max(int(r[0]) for r in rows if r[0].isdigit()) + 1
        rows.append([str(first), "CG", length(plate["T"]), plate["mat"].nd_text, repr(2 * plate["sd"]), plate["mat"].vd_text])
        rows.append([str(first + 1), "CG", "Bf", "", repr(2 * tail["sd"])])
        base.changes.append(f"added the lens-bench cover glass as surfaces {first} and {first + 1}; "
                            f"back focus of every column reduced by {taken:.4f}")
    if len(rows) != n:
        die(f"the Optical Bench file has {len(rows)} surfaces and lens-bench has {n}; "
            "they cannot be merged. --no-obench uses lens-bench alone")
    where = [i for i, r in enumerate(rows) if r[1] == "AS"]
    if where != [stop]:
        die(f"the stop is surface {[i + 1 for i in where]} in the Optical Bench file and {stop + 1} in lens-bench; "
            "they cannot be merged. --no-obench uses lens-bench alone")

    even_a2 = any(r[0] == "AsphericalA2" for r in base.section("[constants]"))
    if any(r[0] == "AsphericalOddCount" and float(r[1]) > 0 for r in base.section("[constants]")):
        die("the Optical Bench file has odd-power aspheres, which are not supported")

    for i, (r, s) in enumerate(zip(rows, surfs)):
        sid, m = r[0], s["mat"]
        r += [""] * (6 - len(r))
        flat = r[1] in ("AS", "FS", "CG", "Infinity") or float(r[1]) == 0
        if flat != (s["R"] is None):
            die(f"surface {sid}: radius is {r[1]} in the Optical Bench file and {s['R_text']} in lens-bench; they cannot be merged")
        if not flat and not same(float(r[1]), s["R"]):
            change(f"surface {sid} radius", r[1], s["R_text"])
            r[1] = s["R_text"]
        # thickness, for each end
        values = [e["T"][i] for _, e in ends]
        if base.var(r[2]) is None:
            try:
                fixed = float(r[2])
            except ValueError:
                die(f"surface {sid}: thickness '{r[2]}' is not a number or a variable")
            if all(same(v, values[0]) for v in values):
                if not same(fixed, values[0]):
                    change(f"surface {sid} thickness", r[2], length(values[0]))
                    r[2] = length(values[0])
            else:
                old, r[2] = r[2], "d" + sid
                for c in range(base.columns):
                    base.put(r[2], c, old)
        if base.var(r[2]) is not None:
            for (c, _), v in zip(ends, values):
                old = base.number(r[2], c)
                if old is None or not same(old, v):
                    change(f"{r[2]} column {c}", base.var(r[2])[c + 1] if old is not None else "undefined", length(v))
                    base.put(r[2], c, length(v))
        # glass
        if bool(r[3].strip()) != (m is not None):
            die(f"surface {sid} is glass in only one of the two sources; they cannot be merged")
        if m:
            index = float(r[3])
            if min(abs(index - x) for x in (m.nd, m.ne or m.nd)) > 5e-4:
                change(f"surface {sid} index", r[3], f"{m.nd_text} ({m.name or 'no glass name'})")
            r[3], r[5] = m.nd_text, m.vd_text
            r[6:] = [m.name, m.catalog] if m.name else []
        # asphere
        a = next((x for x in base.asph if x[0] == sid), None)
        if s["aspheric"]:
            if s["R"] is None:
                die(f"surface {sid} is an aspheric plane, which is not supported")
            new = [plain(s["conic"])] + (["0"] if even_a2 else []) + [plain(x) for x in s["coeffs"]]
            if a is None:
                change(f"surface {sid} asphere", "none", " ".join(new))
                base.asph.append([sid, r[1]] + new)
            else:
                a[1] = r[1]
                a += [""] * (2 + len(new) - len(a))
                for k in range(2, len(a)):
                    was = float(a[k] or 0)
                    now = new[k - 2] if k - 2 < len(new) else "0"
                    if not same(was, float(now)):
                        what = "conic" if k == 2 else f"A{2 * (k - 2) + (0 if even_a2 else 2)}"
                        change(f"surface {sid} {what}", a[k] or "0", now)
                        a[k] = now
        elif a is not None and any(float(x or 0) != 0 for x in a[2:]):
            change(f"surface {sid} asphere", " ".join(a[2:]).strip(), "none")
            base.asph.remove(a)


# ---------------------------------------------------------------- configurations

def configuration(surfs, cfg):
    """Surface thicknesses, focal length and ray heights of one lens-bench configuration."""
    if cfg.get("rdy"):
        die(f"configuration '{cfg.get('title')}' changes a radius, which is not supported")
    t = [s["T"] for s in surfs]
    for k, v in (cfg.get("thi") or {}).items():
        t[int(k)] = v
    efl, heights = trace([dict(s, T=x) for s, x in zip(surfs, t)], 0, len(surfs))
    return dict(cfg=cfg, T=t, efl=efl, heights=heights)


def choose_ends(j, surfs, wanted):
    """One configuration for a prime, the shortest and longest for a zoom; all at infinity."""
    cfgs = j.get("cfgs") or []
    if not cfgs:
        if wanted:
            die("the lens has no configurations")
        if j.get("objd") is not None:
            die(f"the lens is focused at {j['objd']} mm, not infinity")
        return [configuration(surfs, {})]
    if wanted is not None:
        if not 0 <= wanted < len(cfgs):
            die(f"--config {wanted} is out of range; the lens has {len(cfgs)} configurations")
        if cfgs[wanted].get("obj") is not None:
            die(f"configuration {wanted} ('{cfgs[wanted].get('title')}') is focused at {cfgs[wanted]['obj']} mm, not infinity")
        return [configuration(surfs, cfgs[wanted])]
    far = [configuration(surfs, c) for c in cfgs if c.get("obj") is None]
    if not far:
        die("no configuration is focused at infinity")
    short, long = min(far, key=lambda e: e["efl"]), max(far, key=lambda e: e["efl"])
    if long["efl"] / short["efl"] > ZOOM_RATIO:
        return [short, long]
    return [far[0]]


def match_columns(base, ends):
    """The baseline column for each end, by focal length."""
    cols = base.infinity_columns()
    if not cols:
        die("the Optical Bench file has no column with a focal length and the object at infinity; --no-obench skips it")
    focal = lambda c: base.number("Focal Length", c)
    short, long = min(cols, key=focal), max(cols, key=focal)
    out = []
    for e in ends:
        c = min((short, long) if len(ends) == 2 else cols, key=lambda c: abs(focal(c) - e["efl"]))
        if abs(focal(c) / e["efl"] - 1) > FOCAL_MATCH:
            die(f"the lens-bench focal length {e['efl']:.2f} mm matches no Optical Bench column (nearest {focal(c)} mm); "
                "--no-obench uses lens-bench alone")
        out.append(c)
    if len(set(out)) != len(out):
        die("the two zoom ends match the same Optical Bench column; --no-obench uses lens-bench alone")
    return out


def pair(text):
    try:
        v = [float(x) for x in text.split(",")]
    except ValueError:
        v = []
    if len(v) not in (1, 2):
        raise argparse.ArgumentTypeError("expected a number, or two separated by a comma for a zoom")
    return v


def scenario_names(ends, entry, name, fnos):
    """Marketing focal length and aperture of each zoom end, e.g. 70mm f2.8."""
    spec = entry.get("spec") or {}
    m = re.search(r"(\d+(?:\.\d+)?)\s*-\s*(\d+(?:\.\d+)?)", str(spec.get("focal") or "")) \
        or re.search(r"(\d+(?:\.\d+)?)\s*-\s*(\d+(?:\.\d+)?)\s*mm", name, re.I)
    focal = list(m.groups()) if m else [f"{e['efl']:.0f}" for e in ends]
    stops = re.findall(r"\d+(?:\.\d+)?", str(spec.get("aperture") or "")) or [f"{f:g}" for f in fnos]
    return [f"{focal[0]}mm f{stops[0]}", f"{focal[1]}mm f{stops[-1]}"]


def main():
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(encoding="utf8")     # lens-bench names may contain Chinese
    ap = argparse.ArgumentParser(description="Convert a lens-bench lens into a LensTool2 prescription.",
                                 epilog="KEY is the lens-bench id: the file name under data/lenses without .json.")
    ap.add_argument("key", nargs="?", help="lens-bench lens id")
    ap.add_argument("--find", metavar="TEXT", help="list keys whose id or name contains every word of TEXT")
    ap.add_argument("--lens-bench", metavar="DIR", default=os.environ.get("LENS_BENCH") or os.path.join(os.path.dirname(REPO), "lens-bench"),
                    help="lens-bench checkout (default: $LENS_BENCH, else ../lens-bench beside this repository)")
    ap.add_argument("--no-obench", action="store_true", help="do not look for a baseline on the Optical Bench")
    ap.add_argument("--obench-file", metavar="NAME", help="Optical Bench file to use as the baseline, e.g. JP2023-039817_Example02P; "
                                                          "a local file is also accepted")
    ap.add_argument("--out-dir", metavar="DIR", help="folder to write into (default: Examples/jfotoptix/KEY in this repository)")
    ap.add_argument("--out-name", metavar="FILE", help="file name (default: the Optical Bench name with a -lens-bench suffix, else <patent number>_Example<nn>.txt, else KEY.txt)")
    ap.add_argument("--stdout", action="store_true", help="print the prescription instead of writing a file")
    ap.add_argument("--force", action="store_true", help="overwrite an existing output file; a saved Optical Bench original is never overwritten")
    ap.add_argument("--name", help="lens name for the report (default: the Optical Bench description, else the lens-bench name)")
    ap.add_argument("--focal-length", type=pair, metavar="F[,F]", help="focal length to record; two values for a zoom")
    ap.add_argument("--fno", type=pair, metavar="N[,N]", help="f-number to record; two values for a zoom")
    ap.add_argument("--angle-of-view", type=pair, metavar="A[,A]", help="full angle of view in degrees; two values for a zoom")
    ap.add_argument("--image-circle", type=float, help="image circle diameter in mm")
    ap.add_argument("--config", type=int, help="write this single lens-bench configuration (default: 0, or both ends of a zoom)")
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
    if a.no_obench and a.obench_file:
        ap.error("--no-obench and --obench-file are alternatives")
    src = os.path.join(lens_dir, a.key + ".json")
    if not os.path.exists(src):
        die(f"no lens '{a.key}' in {lens_dir}; try --find")
    j = json.load(open(src, encoding="utf8"))
    entry = load_index(lens_dir).get(a.key, {})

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

    ends = choose_ends(j, surfs, a.config)
    zoom = len(ends) == 2

    def given(values, option):
        if values is None:
            return [None] * len(ends)
        if len(values) != len(ends):
            die(f"{option} needs {len(ends)} value(s) for this lens")
        return values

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

    # baseline
    found = None
    if a.obench_file and os.path.exists(a.obench_file):
        with open(a.obench_file, "rb") as f:
            found = os.path.basename(a.obench_file), f.read(), None
    elif a.obench_file:
        fname = a.obench_file if a.obench_file.endswith(".txt") else a.obench_file + ".txt"
        raw = fetch(OBENCH + "Data/" + fname)
        if "[lens data]" not in decode(raw):
            die(f"{fname} is not on the Optical Bench")
        found = fname, raw, None
    elif not a.no_obench:
        lookup = number or (entry.get("spec") or {}).get("patent")
        ex = example_number(example)
        if ex is None and a.p_example is None:
            m = re.search(r"(?:实施例|Example|Embodiment)\s*0*(\d+)", entry.get("originNote") or "", re.I)
            ex = int(m.group(1)) if m else None
        if lookup:
            found = find_baseline(lookup, ex)
            if not found:
                if ex:
                    print(f"{lookup} example {ex} was not found on the Optical Bench; using lens-bench alone", file=sys.stderr)
                else:
                    print(f"{lookup} is not listed on the Optical Bench Hub and lens-bench gives no example number; using lens-bench "
                          "alone. The file may still exist: try --obench-file PATENT_ExampleNN", file=sys.stderr)
        else:
            print("lens-bench names no patent; using lens-bench alone", file=sys.stderr)

    fnos = [g or e["cfg"].get("fno") or j.get("fno") for g, e in zip(given(a.fno, "--fno"), ends)]
    if not all(fnos):
        die("the lens has no f-number; pass --fno")
    fmode = j.get("fmode")

    def angle(e, circle=None):
        if circle:
            return round(2 * math.degrees(math.atan(circle / 2 / e["efl"])), 2 if zoom else 1)
        fov = e["cfg"].get("fov") or (j.get("fov") if fmode != "angle" or not zoom else None)
        if not fov:
            die("the lens has no field for this configuration; pass --angle-of-view")
        return round(2 * fov if fmode == "angle" else 2 * math.degrees(math.atan(fov / e["efl"])), 2 if zoom else 1)

    if found:
        text = with_baseline(a, j, entry, found, surfs, stop, ends, patent, fnos, given, angle)
    else:
        text = from_lens_bench(a, j, entry, surfs, stop, ends, patent, fnos, given, angle)

    for w in warnings:
        print("warning: " + w, file=sys.stderr)
    for e, f in zip(ends, fnos):
        title = e["cfg"].get("title")
        print(f"{a.key}: {n} surfaces, EFL {e['efl']:.3f} mm at the d line, f/{f:g}"
              + (f", configuration '{title}'" if title else ""), file=sys.stderr)

    if a.stdout:
        sys.stdout.write(text)
        return
    out_dir = a.out_dir or os.path.join(REPO, "Examples", "jfotoptix", a.key)
    out_name = a.out_name
    if not out_name:
        if found:
            out_name = "-lens-bench".join(os.path.splitext(found[0]))
        elif number and example and str(example).isdigit():
            out_name = f"{number}_Example{int(example):02d}.txt"
        else:
            out_name = (number or a.key) + ".txt"
    path = os.path.join(out_dir, out_name)
    if os.path.exists(path) and not a.force:
        die(f"{path} exists; pass --force to overwrite")
    if found and os.path.normcase(out_name) == os.path.normcase(found[0]):
        die(f"--out-name {out_name} is the name of the Optical Bench original; choose another")
    os.makedirs(out_dir, exist_ok=True)
    if found:
        save_original(os.path.join(out_dir, found[0]), found[1])
    with open(path, "w", encoding="utf8", newline="\n") as f:
        f.write(text)
    print("wrote " + path, file=sys.stderr)


def save_original(path, raw):
    """Keep the Optical Bench file as downloaded. An existing file is left alone: it may have been edited."""
    if not os.path.exists(path):
        with open(path, "wb") as f:
            f.write(raw)
        print("wrote " + path + " (original)", file=sys.stderr)
        return
    with open(path, "rb") as f:
        if f.read().replace(b"\r\n", b"\n") != raw.replace(b"\r\n", b"\n"):
            print(f"warning: {path} exists and differs from the Optical Bench original; it was not changed", file=sys.stderr)


def with_baseline(a, j, entry, found, surfs, stop, ends, patent, fnos, given, angle):
    fname, raw, description = found
    base = Baseline(decode(raw))
    name = a.name or description or j.get("name") or a.key
    columns = match_columns(base, ends)
    print(f"baseline: Optical Bench {fname}", file=sys.stderr)
    merge(base, surfs, stop, list(zip(columns, ends)))

    if a.image_circle is not None:
        for c in range(base.columns):
            base.put("Image Height", c, repr(a.image_circle))
    circle = base.number("Image Height", 0)
    options = (("Focal Length", given(a.focal_length, "--focal-length"), lambda i: round(ends[i]["efl"], 2)),
               ("F-Number", given(a.fno, "--fno"), lambda i: fnos[i]),
               ("Angle of View", given(a.angle_of_view, "--angle-of-view"), lambda i: angle(ends[i], circle)))
    for key, values, default in options:
        for i, c in enumerate(columns):
            old = base.number(key, c)
            if values[i] is None and old is not None and old > 0:
                continue
            new = values[i] if values[i] is not None else default(i)
            base.changes.append(f"{key} column {c}: {'undefined' if old is None else old} -> {new}")
            base.put(key, c, str(new))

    base.section("[notes]").append([f"Optical Bench {fname}, with glass names and corrections from lens-bench "
                                    f"(https://anvcor.github.io/lens-bench), lens {a.key}"])
    if patent:
        info = base.section("[patent info]")
        info[:] = [[k, patent[k]] for k in PATENT_KEYS if k in patent]
    report = base.section("[report data]")
    report[:] = [["lens name", name]]
    if len(ends) == 2 or columns[0] != 0:
        report.append(["scenarios"] + [str(c) for c in columns])
        report.append(["names"] + (scenario_names(ends, entry, name, fnos) if len(ends) == 2 else [name]))
    if a.status:
        report.append(["status", a.status])

    print(f"{len(base.changes)} change(s) to the baseline:", file=sys.stderr)
    for c in base.changes:
        print("  " + c, file=sys.stderr)
    return base.text()


def from_lens_bench(a, j, entry, surfs, stop, ends, patent, fnos, given, angle):
    n, zoom = len(surfs), len(ends) == 2
    name = a.name or j.get("name") or a.key
    focal = given(a.focal_length, "--focal-length")
    if zoom:
        focal = [f if f is not None else round(e["efl"], 2) for f, e in zip(focal, ends)]
    elif focal[0] is None:
        m = re.search(r"(\d+(?:\.\d+)?)\s*mm", name, re.I) or re.search(r"(\d+(?:\.\d+)?)\s*mm", j.get("name") or "", re.I)
        focal = [float(m.group(1)) if m else round(ends[0]["efl"], 1)]
    aov = [v if v is not None else angle(e) for v, e in zip(given(a.angle_of_view, "--angle-of-view"), ends)]
    circle = a.image_circle
    if circle is None and j.get("fmode") == "height" and j.get("fov"):
        circle = round(2 * j["fov"], 4)
    stops = [e["heights"][stop] * e["efl"] / f for e, f in zip(ends, fnos)]

    number, example = patent.get("number"), patent.get("example")
    title = name
    if number:
        title = f"{number} Example {example} ({name})" if example else f"{number} ({name})"

    row = lambda key, values: key + "\t" + "\t".join(str(v) for v in values)
    out = ["[descriptive data]", f"title\t{title}", "[constants]", "[variable distances]",
           row("Focal Length", focal), row("Angle of View", aov), row("F-Number", [float(f) for f in fnos])]
    if circle is not None:
        out.append(row("Image Height", [circle] * len(ends)))
    out.append(row("Magnification", [0] * len(ends)))
    gaps = {}
    for i in range(n - 1):
        if any(not same(e["T"][i], ends[0]["T"][i]) for e in ends):
            gaps[i] = f"d{i + 1}"
            out.append(row(gaps[i], [length(e["T"][i]) for e in ends]))
    out.append(row("Bf", [length(e["T"][-1]) for e in ends]))
    if zoom:
        gaps[n - 1] = "Bf"
        out.append(row("Aperture Diameter", [f"{d:.4f}" for d in stops]))
    out.append("[lens data]")

    cover = is_cover(surfs)
    asph = []
    for i, s in enumerate(surfs):
        sid, t, m = i + 1, gaps.get(i) or length(ends[0]["T"][i]), s["mat"]
        if i == stop:
            out.append(f"{sid}\tAS\t{t}\t\t{stops[0]:.4f}")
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
    if zoom:
        out += ["scenarios\t0\t1", row("names", scenario_names(ends, entry, name, fnos))]
    if a.status:
        out.append(f"status\t{a.status}")
    return "\n".join(out) + "\n"


if __name__ == "__main__":
    main()
