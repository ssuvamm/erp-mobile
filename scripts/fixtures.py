"""Extract test fixtures from Frappe and ERPNext checkouts.

Usage: python scripts/fixtures.py <frappe checkout> <erpnext checkout>
"""
import glob
import json
import os
import sys

OUT = os.path.join(os.path.dirname(__file__), "..", "crates", "erp-core", "tests", "fixtures")
DOCTYPES = ["Item", "BOM", "Work Order", "Job Card", "Stock Entry", "Sales Invoice"]
RULES = ("depends_on", "mandatory_depends_on", "read_only_depends_on", "collapsible_depends_on")

metas, expressions = {}, set()
for repo, app in zip(sys.argv[1:3], ("frappe", "erpnext")):
    for path in glob.glob(f"{repo}/{app}/**/doctype/*/*.json", recursive=True):
        with open(path, encoding="utf8") as f:
            doc = json.load(f)
        if not isinstance(doc, dict) or doc.get("doctype") != "DocType":
            continue
        metas[doc["name"]] = doc
        for field in doc.get("fields", []):
            expressions.update(field[k][5:] for k in RULES if (field.get(k) or "").startswith("eval:"))

os.makedirs(OUT, exist_ok=True)
with open(os.path.join(OUT, "expressions.json"), "w", encoding="utf8", newline="\n") as f:
    json.dump(sorted(expressions), f, indent=0, ensure_ascii=False)
for name in DOCTYPES:
    children = [metas[d["options"]] for d in metas[name]["fields"] if d["fieldtype"] in ("Table", "Table MultiSelect")]
    file = name.lower().replace(" ", "_") + ".json"
    with open(os.path.join(OUT, file), "w", encoding="utf8", newline="\n") as f:
        json.dump([metas[name], *children], f, separators=(",", ":"), ensure_ascii=False)
print(len(expressions), "expressions,", len(DOCTYPES), "DocTypes")
