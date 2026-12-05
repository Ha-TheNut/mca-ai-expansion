"""Write res/prompts/full/*.txt from the built-in wording in the code (every Prompts.t("key", "text", ...) call).

usage: py -3 scripts/extract_prompts.py   (rerun after changing prompt text in the code)

The full tool descriptions (04-tools.txt) are not written here: the mod writes them from its own tools on first start.
res/prompts/condensed/*.txt are written by hand and never touched by this script.
"""
import os
import re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "src", "com", "mcaaiexpansion")
OUT = os.path.join(ROOT, "res", "prompts", "full")

FILES = [
    ("01-opening.txt", ["opening."], "The opening of every villager prompt: who they are, the greeting and event wrappers, language."),
    ("02-self.txt", ["self.", "job.", "asleep."], "The villager itself: its state, personality, job, and what it is doing. {name} parts are filled in by the mod."),
    ("03-rules.txt", ["rules."], "\"How this works\": the rules sent with each reply (only the ones that fit the tools offered)."),
    ("05-group.txt", ["group."], "Talking to a whole group at once."),
    ("06-promises-quests-dates.txt", ["promise.", "quest.", "date.", "follow."], "Promises, quests, dates and following."),
    ("07-diary.txt", ["diary."], "The diary and the daily thoughts (written by the AI once a day per villager)."),
    ("08-memories.txt", ["memories."], "Rewriting a villager's lasting memories of a player."),
    ("09-background.txt", ["bg."], "Short lines villagers say on their own (greetings, asking for food when hurt, thanks for a rescue)."),
    ("10-addons.txt", ["addons."], "Other mods' features: Immersive Melodies instruments, addon villagers' own concerns, addon Talk-menu options, emotion tags."),
]

ORDER = ["Brain.java", "GroupBrain.java", "Promises.java", "Quests.java", "Dates.java", "Follows.java", "Diary.java", "Bonds.java",
         "Plans.java", "Meals.java", "Rescues.java"]


def lit_end(s, i):
    j = i + 1
    while s[j] != '"':
        j += 2 if s[j] == "\\" else 1
    return j + 1


def unescape(body):
    out, i = [], 0
    while i < len(body):
        c = body[i]
        if c == "\\" and i + 1 < len(body):
            n = body[i + 1]
            out.append({"n": "\n", "t": "\t", '"': '"', "\\": "\\", "'": "'"}.get(n, n))
            i += 2
        else:
            out.append(c)
            i += 1
    return "".join(out)


def text_block(s, i):
    """s[i:i+3] == '\"\"\"': (value, end index)."""
    j = s.index('"""', i + 3)
    raw = s[i + 3:j]
    lines = raw.split("\n")[1:]  # after the opening line break
    indent = min((len(l) - len(l.lstrip()) for l in lines if l.strip()), default=0)
    last = lines[-1] if lines else ""
    if not last.strip():
        indent = min(indent, len(last))
    val = "\n".join(l[indent:] if len(l) >= indent else l.lstrip() for l in lines)
    return unescape(val), j + 3


def ws(s, k):
    while s[k] in " \t\r\n":
        k += 1
    return k


def const_value(src, name):
    m = re.search(r"static final String " + name + r"\s*=\s*", src)
    if not m:
        return None
    v, _ = expr(src, m.end())
    return v


def expr(s, i):
    """A concatenation of literals / text blocks / known constants starting at i: (value or None, end)."""
    parts = []
    k = ws(s, i)
    while True:
        if s.startswith('"""', k):
            v, k = text_block(s, k)
            parts.append(v)
        elif s[k] == '"':
            e = lit_end(s, k)
            parts.append(unescape(s[k + 1:e - 1]))
            k = e
        else:
            m = re.match(r"[A-Za-z_][\w.]*", s[k:])
            if not m:
                return None, k
            name = m.group(0).split(".")[-1]
            val = CONSTS.get(name)
            if val is None:
                return None, k
            parts.append(val)
            k += len(m.group(0))
        k2 = ws(s, k)
        if s[k2] == "+":
            k = ws(s, k2 + 1)
            continue
        if s.startswith(".strip()", k2):
            return "".join(parts).strip(), k2 + len(".strip()")
        return "".join(parts), k


def wrap(text):
    out = []
    for para in text.split("\n"):
        line, lines = "", []
        for w in para.split(" "):
            if line and len(line) + 1 + len(w) > 110 and w != "-":
                lines.append(line)
                line = w
            else:
                line = (line + " " + w) if line else w
        lines.append(line)
        out.append("\n".join(lines))
    # list items stay one per line; other paragraphs get a blank line between them
    res = ""
    for i, para in enumerate(out):
        if i:
            res += "\n" if para.startswith("- ") else "\n\n"
        res += para
    return res


CONSTS = {}
entries = []  # (key, text)
srcs = {}
for root, _, files in os.walk(SRC):
    for f in files:
        if f.endswith(".java"):
            srcs[f] = open(os.path.join(root, f), encoding="utf-8").read().replace("\r\n", "\n")
for f, src in srcs.items():
    for m in re.finditer(r"static final String (\w+)\s*=\s*\"", src):
        v, _ = expr(src, m.end() - 1)
        if v is not None:
            CONSTS[m.group(1)] = v

seen = set()
for f in ORDER + sorted(x for x in srcs if x not in ORDER):
    src = srcs.get(f, "")
    for m in re.finditer(r'Prompts\.t\(\s*"([\w.]+)"\s*,', src):
        key = m.group(1)
        v, _ = expr(src, m.end())
        if v is None:
            print("skipped (not plain text):", f, key)
            continue
        if key not in seen:
            seen.add(key)
            entries.append((key, v))
    if f == "Brain.java":
        jm = re.search(r"JOB_WORK = Map\.ofEntries\((.*?)\);", src, re.S)
        for e in re.finditer(r'Map\.entry\("(\w+)",\s*"((?:[^"\\]|\\.)*)"\)', jm.group(1)):
            entries.append(("job." + e.group(1), unescape(e.group(2))))
            seen.add("job." + e.group(1))

os.makedirs(OUT, exist_ok=True)
used = set()
for name, prefixes, about in FILES:
    with open(os.path.join(OUT, name), "w", encoding="utf-8", newline="\n") as out:
        out.write("# " + about + "\n# Full wording. \"## key\" starts an entry; its lines are joined with spaces, an empty line is a paragraph break,\n")
        out.write("# a line starting with \"- \" is a list item. {name} parts are filled in by the mod: keep them.\n\n")
        for key, text in entries:
            if any(key.startswith(p) for p in prefixes):
                used.add(key)
                out.write("## " + key + "\n" + wrap(text.rstrip("\n")) + "\n\n")
left = [k for k, _ in entries if k not in used]
if left:
    print("keys with no file:", left)
print(len(entries), "entries written to", OUT)
