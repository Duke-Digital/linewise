"""Convert the Project Gutenberg text of The Pirates of Penzance into Fountain, for app screenshots.

Usage: python3 -I to_fountain.py <in.txt> <out.fountain>
"""
import re
import sys

src = open(sys.argv[1], encoding="utf-8").read().replace("\r", "").split("\n")
start = next(i for i, l in enumerate(src) if l.strip() == "ACT I" and not l.startswith(" "))
lines = src[start:]

CUE = re.compile(r"^  ([A-Z][A-Z .'&-]*(?: and [A-Z][A-Z .'&-]*)*):\s*(.*)$")
out = [
    "Title: The Pirates of Penzance",
    "Credit: or, The Slave of Duty",
    "Author: W. S. Gilbert and Arthur Sullivan",
    "Notes: Text from Project Gutenberg (public domain).",
    "",
]


def indent(l):
    return len(l) - len(l.lstrip(" "))


def is_heading(l):
    s = l.strip()
    return indent(l) >= 8 and s and not re.search(r"[a-z]", s) and "  " not in s


def is_columns(l):
    return indent(l) >= 6 and re.search(r"\S\s{6,}\S", l.strip()) and not re.search(r"[a-z]", l)


in_song = False
i = 0
while i < len(lines):
    l = lines[i]
    s = l.strip()
    if not s:
        i += 1
        continue
    if s in ("ACT I", "ACT II") and indent(l) == 0:
        out += [f"# {s}", ""]
        in_song = False
        i += 1
        continue
    if s.startswith("END OF"):
        out += [f"> {s} <", ""]
        in_song = False
        i += 1
        continue
    if is_columns(l):
        # Side-by-side parts: keep the block as action.
        block = []
        while i < len(lines) and lines[i].strip():
            block.append(lines[i].strip())
            i += 1
        out += ["!" + " / ".join(block), ""]
        continue
    if is_heading(l):
        out += [f"### {s.title().replace('—', ' — ').replace('  ', ' ')}", ""]
        in_song = True
        i += 1
        continue
    if s.startswith("("):
        text = [s]
        depth = s.count("(") - s.count(")")
        i += 1
        while depth > 0 and i < len(lines) and lines[i].strip():
            text.append(lines[i].strip())
            depth += lines[i].count("(") - lines[i].count(")")
            i += 1
        para = " ".join(text)
        if para.startswith("(") and para.endswith(")"):
            para = para[1:-1]
        out += ["!" + para, ""]
        in_song = False
        continue
    m = CUE.match(l)
    if m:
        name, first = m.group(1).strip(), m.group(2)
        body = [first] if first else []
        i += 1
        while i < len(lines) and lines[i].strip() and not CUE.match(lines[i]) and not is_heading(lines[i]):
            body.append(lines[i])
            i += 1
        conts = [b for b in body[1:]] if first else body[1:]
        prose = any(b.strip()[:1].islower() and indent(b) <= 13 for b in conts)
        if prose:
            in_song = False
        out.append(f"@{name.upper()}" if " and " in name else name)
        if in_song and not prose:
            sung = []
            for b in body:
                t = b.strip()
                if sung and t[:1].islower():
                    sung[-1] += " " + t
                else:
                    sung.append(t)
            out += ["~" + t for t in sung]
        else:
            out.append(" ".join(b.strip() for b in body))
        out.append("")
        continue
    # Uncued lines (chorus text under a heading): action, kept line by line as lyrics are.
    block = []
    while i < len(lines) and lines[i].strip() and not CUE.match(lines[i]) and not is_heading(lines[i]):
        block.append(lines[i].strip())
        i += 1
    out += ["!" + " ".join(block), ""]

text = "\n".join(out) + "\n"
text = re.sub(r"([.!?;)])  +", r"\1 ", text).replace("- of-", "-of-")
open(sys.argv[2], "w", encoding="utf-8").write(text)
