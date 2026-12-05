"""Check the prompt files: every full entry reads back exactly as the code's wording, and every condensed key exists in full.

usage: py -3 scripts/check_prompts.py   (after scripts/extract_prompts.py)
The parser below is the same as Prompts.parse in the mod.
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import extract_prompts as ex  # noqa: E402  (re-runs the extraction in memory, writes the same files)


def parse(text):
    out, key, paras, cur = {}, None, [], ""
    for raw in text.replace("\r", "").split("\n"):
        line = raw.strip()
        if line.startswith("## "):
            if key is not None:
                out[key] = "\n".join(paras + ([cur] if cur else []))
            key, paras, cur = line[3:].strip(), [], ""
        elif line.startswith("# ") or line == "#":
            pass
        elif key is not None:
            if not line:
                if cur:
                    paras.append(cur)
                    cur = ""
            else:
                if cur:
                    cur += "\n" if line.startswith("- ") else " "
                cur += line
    if key is not None:
        out[key] = "\n".join(paras + ([cur] if cur else []))
    return out


full = {}
for f in sorted(os.listdir(ex.OUT)):
    full.update(parse(open(os.path.join(ex.OUT, f), encoding="utf-8").read()))
bad = 0
for key, text in ex.entries:
    want = re.sub(r"\n+", "\n", text.strip())  # the mod keeps the built-in text's leading/trailing spaces itself
    got = full.get(key)
    if got != want:
        bad += 1
        print("MISMATCH", key)
        print("  want:", repr(want[:200]))
        print("  got: ", repr((got or "")[:200]))
cdir = os.path.join(ROOT, "res", "prompts", "condensed")
cond = {}
if os.path.isdir(cdir):
    for f in sorted(os.listdir(cdir)):
        cond.update(parse(open(os.path.join(cdir, f), encoding="utf-8").read()))
    tools = set()
    src = open(os.path.join(ex.SRC, "ai", "Tools.java"), encoding="utf-8").read()
    for m in re.finditer(r'register\(tool\("(\w+)"', src):
        tools.add(m.group(1))
    for k in cond:
        if k in full or k.startswith("tool."):
            if k.startswith("tool.") and k.split(".")[1] not in tools | {"group_act", "group_rule", "group_look_around"}:
                print("condensed key for an unknown tool:", k)
            continue
        print("condensed key not in full:", k)
    for k, v in cond.items():
        for ph in set(re.findall(r"\{(\w+)\}", full.get(k, ""))):
            if "{" + ph + "}" not in v:
                print("condensed", k, "lacks {" + ph + "}")
print(len(ex.entries), "entries,", bad, "mismatches;", len(cond), "condensed")
