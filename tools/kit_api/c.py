"""Reads the C kit's API from its headers.

A `//` block directly above a declaration is its comment. One that directly follows another of its kind,
with no comment or blank line between, shares that one's. A struct member's comment is above it or at its
line's end. In a comment, lines indented by two spaces are code. A comment starting `Internal:` marks what
only the kit uses, which is left out, as is everything inside `#ifdef HAMMER_IMPLEMENTATION`.
"""
import re

import model

INTERNAL = "Internal:"
# Generated, and private to hammer_text.h.
SKIPPED_HEADERS = {"hammer_word_classes.h"}
SYMBOL = re.compile(r"\b(?:hammer_\w+|Hammer[A-Z]\w*|HAMMER_\w+)\b(?!\.h)")


def read(root):
    sections = []
    for path in sorted((root / "c" / "include").glob("hammer*.h"), key=lambda p: (p.name != "hammer.h", p.name)):
        if path.name not in SKIPPED_HEADERS:
            sections.append(read_header(path.name, path.read_text()))
    api = {"format": model.FORMAT, "language": "c", "sections": sections}
    problems = model.undocumented(api)
    ids = {it["id"] for it in model.items(api)}
    for section in sections:
        section["doc"] = markdown(section["doc"], ids)
        for it in section["items"]:
            for entry in [it, *it.get("members", [])]:
                if "doc" in entry:
                    entry["doc"] = markdown(entry["doc"], ids - {it["id"]}, {it["id"]})
    return api, problems


def read_header(name, text):
    lines = text.split("\n")
    at = 0
    while at < len(lines) and lines[at].startswith("//"):
        at += 1
    section = {"name": name, "doc": uncomment(lines[:at]), "items": []}
    guard = re.sub(r"\W", "_", name).upper()
    found = {}
    comment, previous = [], None
    implementation = 0  # how many #ifs deep in an implementation block
    while at < len(lines):
        line = lines[at]
        if implementation:
            implementation += bool(re.match(r"#\s*if", line)) - bool(re.match(r"#\s*endif", line))
            at += 1
            continue
        if re.match(r"#\s*ifdef HAMMER_IMPLEMENTATION\b", line):
            implementation = 1
        elif line.startswith("//"):
            comment.append(line)
            at += 1
            continue
        elif not line.strip():
            previous = None
        else:
            declared, at = declaration(lines, at)
            if declared and declared[0]["id"] != guard:
                doc = uncomment(comment)
                shares = not doc and previous and previous["kind"] == declared[0]["kind"]
                group = previous["group"] if shares else None
                for it in declared:
                    it["group"], it["doc"] = group, doc
                    group = group or it["id"]
                    previous = it
                    if it["id"] not in found:
                        found[it["id"]] = it
                previous = {"kind": declared[0]["kind"], "group": group}
            elif line.startswith("#"):
                at += 1
                continue  # a guard between a comment and its declaration
        comment = []
        at += 1
    internal = {it["id"] for it in found.values() if not it["group"] and it["doc"].startswith(INTERNAL)}
    for it in found.values():
        if it["id"] not in internal and it["group"] not in internal:
            members = [model.member(n, d) for n, d in it["members"]]
            section["items"].append(model.item(it["id"], it["kind"], it["signature"], it["doc"], members, it["group"]))
    return section


def declaration(lines, at):
    """What is declared from line `at`, as items yet to be given their comment, and the line it ends on."""
    line = lines[at]
    macro = re.match(r"#define (\w+)(\([^)]*\))?", line)
    if macro:
        start = at
        while lines[at].endswith("\\"):
            at += 1
        value = "" if macro[2] or at > start else uncommented(line[macro.end():])
        return [declared(macro[1], "macro", macro[0] + value)], at
    if line.startswith("#") or re.match(r'\s|\}|extern "C"', line):
        return [], at
    if re.match(r"(typedef )?(struct|enum|union)\b[^;(]*\{", line):
        end = at
        while not re.search(r"\}\s*\w*\s*;", uncommented(lines[end])):
            end += 1
        name = re.search(r"\}\s*(\w*)\s*;", lines[end])[1] or re.match(r"(?:typedef )?\w+ (\w*)", line)[1]
        body = members(lines[at:end + 1])
        if name:
            signature = "\n".join(without_comments(lines[at:end + 1]))
            return [declared(name, "type", signature, body)], end
        return [declared(n, "constant", n) for n, _ in body], end  # an enum with no name
    start = at
    while not re.search(r"[;{]", uncommented(lines[at])):
        at += 1
    text = "\n".join(uncommented(it) for it in lines[start:at + 1])
    imported = re.match(r"EXTISM_IMPORT(?:_USER)?\([^)]*\)\s*", text)
    text = text[imported.end():] if imported else text
    if "(" not in text.split("=")[0].split("{")[0] or re.match(r"typedef\b", text):
        name = re.search(r"(\w+)(\[[^\]]*\])*\s*[=;]", text)
        while not uncommented(lines[at]).endswith(";"):
            at += 1
        return [declared(name[1], "variable", re.split(r"\s*[=;]", text)[0] + ";")], at
    head = re.split(r"\s*[{;]", text)[0]
    name = re.search(r"(\w+)\s*\(", re.sub(r"__attribute__\(\(.*?\)\)", "", head))[1]
    if "{" in text and not re.search(r"\}\s*$", text):
        while lines[at] != "}":
            at += 1
    return [declared(name, "function", head + ";")], at


def declared(id, kind, signature, members=()):
    return {"id": id, "kind": kind, "signature": signature, "members": members}


def uncommented(line):
    """The line without the comment at its end, if any. A // in a string starts none."""
    return re.match(r'(?:"(?:\\.|[^"\\])*"|(?!//).)*', line)[0].rstrip()


def without_comments(lines):
    return [uncommented(line) for line in lines if not re.match(r"\s*//", line) and line.strip()]


def members(lines):
    """The (name, comment) of each member between a struct's or enum's braces."""
    found, comment = [], []
    body = [re.sub(r"^[^{]*\{", "", lines[0]), *lines[1:]]
    body[-1] = re.sub(r"\}[^}]*$", "", body[-1])
    for line in body:
        code, _, trailing = line.partition("//")
        if not code.strip():
            comment = comment + ["//" + trailing] if trailing else []
            continue
        names = re.findall(r"(\w+)(?:\[[^\]]*\])?\s*(?:=[^,;]*)?(?=[,;]|$)", code.strip().rstrip(",;"))
        doc = uncomment(comment + (["//" + trailing] if trailing else []))
        found += [(name, doc) for name in names]
        comment = []
    return found


def uncomment(lines):
    return "\n".join(re.sub(r"^\s*// ?", "", line).rstrip() for line in lines).strip("\n")


def markdown(doc, ids, own=frozenset()):
    """A comment as Markdown: indented lines fenced, symbols linked, and anything it would format escaped."""
    out, code = [], []

    def flush():
        while code and not code[-1]:
            code.pop()
        if code:
            # A table of exports or the like, a name and two spaces then its text, is not C.
            first = code[0][2:]
            language = "text" if re.match(r"\w+  +\S", first) else "json" if first.startswith('{"') else "c"
            if out and out[-1]:
                out.append("")
            out.extend([f"```{language}", *(line[2:] for line in code), "```", ""])
            code.clear()

    listed = False
    for line in doc.split("\n"):
        if line.startswith("  ") and not listed or code and not line:
            code.append(line)
            continue
        flush()
        if line or not out or out[-1]:
            out.append(inline(line, ids, own))
        listed = line.startswith("- ") or listed and line.startswith("  ")
    flush()
    return "\n".join(out).strip()


def inline(text, ids, own):
    # A backtick with a space on both sides is the character itself.
    parts = re.split(r"(`(?! )[^`]+`)", text)
    return "".join(part if n % 2 else _escape(part, ids, own) for n, part in enumerate(parts))


def _escape(text, ids, own):
    out, at = [], 0
    for match in SYMBOL.finditer(text):
        if match[0] in ids or match[0] in own:
            out.append(_plain(text[at:match.start()]))
            out.append(f"`{match[0]}`" if match[0] in own else f"[`{match[0]}`](#{match[0]})")
            at = match.end()
    return "".join(out) + _plain(text[at:])


def _plain(text):
    text = re.sub(r"[\\`*<\[\]]", r"\\\g<0>", text)
    return re.sub(r"(?<!\w)_|_(?!\w)", r"\\_", text)
