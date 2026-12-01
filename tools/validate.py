#!/usr/bin/env python3
"""Validate Health Connect Bridge payload files (zero dependencies, Python 3.8+).

    python3 tools/validate.py FILE [FILE ...]          # check each file
    python3 tools/validate.py --inbox 2026-11-30.json  # also require the inbox rules (single day, name == date)
    echo '{...}' | python3 tools/validate.py -          # read stdin
    python3 tools/validate.py --link FILE               # print a one-tap link for a valid file

Checks the JSON Schema in spec/schema/v1 (a self-contained interpreter for the keywords that schema
uses: type, enum, const, required, properties, pattern, format=date, min/max, minItems/maxItems,
maxLength, items, $ref, if/then/else) plus the rules JSON Schema can't express (at most 6 meals of
one type per day, distinct dates in a bundle, inbox file name = date). Exit code 0 = all valid.
"""
import base64, datetime, json, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
SCHEMA_PATH = os.path.join(HERE, "..", "spec", "schema", "v1", "health-connect-bridge.schema.json")
MAX_PER_TYPE = 6
KNOWN_DAY = {"$schema", "spec", "date", "v", "source", "meals"}
KNOWN_MEAL = {"type", "kcal", "protein_g", "carbs_g", "fat_g", "fiber_g", "sugar_g", "sodium_mg", "name", "time"}
KNOWN_BUNDLE = {"$schema", "spec", "source", "days"}


def type_ok(value, t):
    if t == "null": return value is None
    if t == "boolean": return isinstance(value, bool)
    if t == "object": return isinstance(value, dict)
    if t == "array": return isinstance(value, list)
    if t == "string": return isinstance(value, str)
    if t == "number": return isinstance(value, (int, float)) and not isinstance(value, bool)
    if t == "integer":
        return (isinstance(value, int) and not isinstance(value, bool)) or (isinstance(value, float) and value.is_integer())
    return False


class Validator:
    def __init__(self, schema):
        self.root = schema

    def resolve(self, ref):
        if not ref.startswith("#/"): raise ValueError("only local $ref supported: " + ref)
        node = self.root
        for part in ref[2:].split("/"): node = node[part]
        return node

    def check(self, s, v, path, errs):
        if "$ref" in s:
            self.check(self.resolve(s["$ref"]), v, path, errs)
        if "if" in s:
            probe = []
            self.check(s["if"], v, path, probe)
            branch = s.get("then") if not probe else s.get("else")
            if branch is not None: self.check(branch, v, path, errs)
        if "type" in s:
            types = s["type"] if isinstance(s["type"], list) else [s["type"]]
            if not any(type_ok(v, t) for t in types):
                errs.append(f"{path}: must be {' or '.join(types)}, got {json.dumps(v)[:40]}")
                return
        if "const" in s and v != s["const"]:
            errs.append(f"{path}: must be {json.dumps(s['const'])}, got {json.dumps(v)}")
        if "enum" in s and v not in s["enum"]:
            errs.append(f"{path}: must be one of {', '.join(map(str, s['enum']))}, got {json.dumps(v)}")
        if isinstance(v, str):
            if "maxLength" in s and len(v) > s["maxLength"]:
                errs.append(f"{path}: longer than {s['maxLength']} characters")
            if "pattern" in s and not re.search(s["pattern"], v):
                errs.append(f"{path}: {json.dumps(v)} has the wrong format")
            elif s.get("format") == "date":
                try: datetime.date.fromisoformat(v)
                except ValueError: errs.append(f"{path}: {json.dumps(v)} is not a real calendar date")
        if type_ok(v, "number"):
            if "minimum" in s and v < s["minimum"]: errs.append(f"{path}: must be >= {s['minimum']}, got {v}")
            if "maximum" in s and v > s["maximum"]: errs.append(f"{path}: must be <= {s['maximum']}, got {v}")
        if isinstance(v, dict):
            for k in s.get("required", []):
                if k not in v: errs.append(f"{path}: missing required '{k}'")
            for k, sub in s.get("properties", {}).items():
                if k in v: self.check(sub, v[k], f"{path}.{k}", errs)
        if isinstance(v, list):
            if "minItems" in s and len(v) < s["minItems"]: errs.append(f"{path}: needs at least {s['minItems']} item(s)")
            if "maxItems" in s and len(v) > s["maxItems"]: errs.append(f"{path}: at most {s['maxItems']} items")
            if "items" in s:
                for i, item in enumerate(v): self.check(s["items"], item, f"{path}[{i}]", errs)


def semantic(doc, errs, warns):
    """Rules outside JSON Schema. Only runs on structurally valid documents."""
    days = doc["days"] if "days" in doc else [doc]
    prefix = "$.days" if "days" in doc else None
    if prefix:
        for k in doc:
            if k not in KNOWN_BUNDLE: warns.append(f"$.{k}: unknown property (ignored)")
        seen = {}
        for i, d in enumerate(days):
            if d["date"] in seen: errs.append(f"$.days[{i}].date: {d['date']} already used by $.days[{seen[d['date']]}]")
            seen.setdefault(d["date"], i)
    for i, d in enumerate(days):
        base = f"{prefix}[{i}]" if prefix else "$"
        for k in d:
            if k not in KNOWN_DAY: warns.append(f"{base}.{k}: unknown property (ignored)")
        counts = {}
        for j, m in enumerate(d["meals"]):
            counts[m["type"]] = counts.get(m["type"], 0) + 1
            if counts[m["type"]] == MAX_PER_TYPE + 1:
                errs.append(f"{base}.meals[{j}]: more than {MAX_PER_TYPE} '{m['type']}' entries in one day")
            for k in m:
                if k not in KNOWN_MEAL: warns.append(f"{base}.meals[{j}].{k}: unknown property (ignored; typo?)")
        if "v" not in d:
            warns.append(f"{base}: no 'v'; always include v = current Unix time (seconds) so corrections apply")


def validate_text(text, name=None, inbox=False, schema=None):
    """Returns (errors, warnings)."""
    schema = schema or json.load(open(SCHEMA_PATH, encoding="utf-8"))
    errs, warns = [], []
    try:
        doc = json.loads(text)
    except json.JSONDecodeError as e:
        return [f"not valid JSON: {e}"], []
    Validator(schema).check(schema, doc, "$", errs)
    if errs: return errs, warns
    semantic(doc, errs, warns)
    if inbox:
        if "days" in doc: errs.append("$: inbox files must contain one day, not a bundle")
        elif name is not None:
            base = os.path.basename(name)
            if not re.fullmatch(r"\d{4}-\d{2}-\d{2}\.json", base):
                errs.append(f"file name {base!r} must be YYYY-MM-DD.json")
            elif base[:10] != doc["date"]:
                errs.append(f"file name {base!r} does not match date {doc['date']}")
    return errs, warns


def link_for(text, scheme="hcbridge"):
    compact = json.dumps(json.loads(text), separators=(",", ":"), ensure_ascii=False)
    return f"{scheme}://import?d=" + base64.urlsafe_b64encode(compact.encode()).decode().rstrip("=")


def main(argv):
    inbox = "--inbox" in argv
    link = "--link" in argv
    files = [a for a in argv if a not in ("--inbox", "--link")]
    if not files:
        print(__doc__.strip()); return 2
    bad = 0
    for f in files:
        text = sys.stdin.read() if f == "-" else open(f, encoding="utf-8").read()
        errs, warns = validate_text(text, None if f == "-" else f, inbox)
        label = "stdin" if f == "-" else f
        if errs:
            bad += 1
            print(f"INVALID {label}")
            for e in errs: print(f"  error: {e}")
        else:
            print(f"OK      {label}")
            if link: print("  " + link_for(text))
        for w in warns: print(f"  warning: {w}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
