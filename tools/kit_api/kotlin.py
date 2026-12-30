"""Arranges the Kotlin kit's API, which Dokka and kotlin/dokka-json read from its source.

A class's properties and an enum's entries are its members; one its signature does not show has its own
`signature`. An override is left out, being documented where it is declared, unless the class's signature shows
it. So is `hammer.ops`: it is Hammer's operations, which api/operations.json describes. A section's
`sourceSet` is `common` for what works in tests and in Hammer, `wasmWasi` in Hammer alone, or `jvm` in tests
alone.
"""
import json
import re
import subprocess

import model

PACKAGE = "hammer"


def read(root):
    subprocess.run(
        ["./gradlew", "--quiet", ":hammer-plugin-kit:dokkaGeneratePublicationHtml"], cwd=root / "kotlin", check=True
    )
    return arrange(json.loads((root / "kotlin/hammer/build/dokka/html/kotlin.json").read_text()))


def arrange(symbols):
    sections, items, owners = {}, {}, {}
    problems = []
    raw = []  # (entry, its item's id), whose links to resolve once every id is known
    for symbol in sorted(symbols, key=lambda s: (s["package"], s["sourceSet"], s["file"], s["line"])):
        if "unread" in symbol:
            problems.append(f"{symbol['id']}'s comment has a @{symbol['unread'].lower()}: say it in its description")
        prefix = symbol["package"].removeprefix(PACKAGE).lstrip(".")
        id = f"{prefix}.{symbol['id']}" if prefix else symbol["id"]
        full = f"{symbol['package']}.{symbol['id']}{'()' if symbol['extension'] else ''}"
        parent = items.get(id.rpartition(".")[0])
        if symbol["override"] and not (parent and shown(symbol["id"].rpartition(".")[2], parent["signature"])):
            continue
        if parent and symbol["kind"] in ("property", "entry") and not symbol["extension"]:
            name = symbol["id"].rpartition(".")[2]
            entry = model.member(name, symbol["doc"], symbol.get("serialName"))
            if not shown(name, parent["signature"]):
                entry = {"name": name, "signature": symbol["signature"], **entry}
            parent.setdefault("members", []).append(entry)
            owners[full] = parent["id"]
            raw.append((entry, parent["id"]))
            continue
        entry = model.item(id, symbol["kind"], symbol["signature"], symbol["doc"])
        where = symbol["package"], symbol["sourceSet"], symbol["file"]
        section = sections.setdefault(where, {
            "name": f"{prefix}/{symbol['file']}" if prefix else symbol["file"],
            "sourceSet": symbol["sourceSet"], "doc": "", "items": [],
        })
        section["items"].append(entry)
        if symbol["kind"] == "class":
            items[id] = entry
        owners.setdefault(full, id)
        raw.append((entry, id))
    api = {"format": model.FORMAT, "language": "kotlin", "sections": list(sections.values())}
    problems += model.undocumented(api)
    for entry, own in raw:
        entry["doc"] = link(entry["doc"], owners, own)
    return api, problems


def shown(name, signature):
    return re.search(rf"\b(val|var) {re.escape(name)}\b", signature) or \
        signature.startswith("enum class") and re.search(rf"[{{,] {re.escape(name)}\b", signature)


def link(doc, owners, own):
    def target(match):
        id = owners.get(match[2].replace(".Companion", ""))
        return f"[{match[1]}](#{id})" if id and id != own else match[1]
    return re.sub(r"\[(`[^`]*`)\]\(api:([^()]*(?:\(\))?)\)", target, doc)
