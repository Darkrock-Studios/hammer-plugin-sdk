"""The JSON every kit's API is written as.

    {"format": 1, "language": "c", "sections": [
      {"name": "hammer_json.h", "doc": "...", "items": [
        {"id": "HammerJson", "kind": "type", "signature": "...", "since": "1.0.0", "doc": "...",
         "members": [{"name": "text", "since": "1.0.0", "doc": "..."}]}]}]}

A section is a C header, a Rust module, or a Kotlin source file, and its items are in source order. `doc` is
Markdown, whose links to other symbols are `[text](#<id>)`. An item that shares the doc comment of the one
above it has `"group": "<id>"`, that one's, and no doc. Kotlin overloads share an id. A Kotlin member may
have a `serialName`, its key in the JSON a plugin is given or returns.
"""
import json
import re
import subprocess

FORMAT = 1


def item(id, kind, signature, doc="", members=(), group=None):
    entry = {"id": id, "kind": kind, "signature": signature}
    if group:
        entry["group"] = group
    else:
        entry["doc"] = doc
    if members:
        entry["members"] = list(members)
    return entry


def member(name, doc="", serial_name=None):
    entry = {"name": name}
    if serial_name:
        entry["serialName"] = serial_name
    entry["doc"] = doc
    return entry


def items(api):
    for section in api["sections"]:
        yield from section["items"]


def undocumented(api):
    """The items that say nothing. A member may, when its type's own comment covers it."""
    return [f"{it['id']} has no doc comment" for it in items(api) if not it.get("group") and not it.get("doc")]


def parse(text):
    return json.loads(text) if text else None


def dump(api):
    return json.dumps(api, indent=1, ensure_ascii=False) + "\n"


def kit_version(root):
    text = (root / "kotlin" / "versions.properties").read_text()
    return re.search(r"^kitVersion=(.+)$", text, re.M)[1].strip()


def last_release(root, path):
    """The file as the last release before this version had it, or None when it had none or there are no tags."""
    current = f"v{kit_version(root)}"
    tags = [tag for tag in _git(root, "tag", "-l", "v*", "--sort=-v:refname").split()
            if tag != current and "-" not in tag]
    return _git(root, "show", f"{tags[0]}:{path}") or None if tags else None


def is_released(root, version):
    return bool(_git(root, "tag", "-l", f"v{version}").strip())


def _git(root, *args):
    return subprocess.run(["git", "-C", str(root), *args], capture_output=True, text=True).stdout


def set_since(api, previous, version):
    """Gives each item and member the kit version it first shipped in: previous's, or version when new.

    Returns the names of the new ones.
    """
    new = []
    before = {}
    for it in items(previous) if previous else ():
        before.setdefault(it["id"], []).append(it)
    now = {}
    for it in items(api):
        now.setdefault(it["id"], []).append(it)
    for id, overloads in now.items():
        for it, old in _pair(overloads, before.get(id, [])):
            _insert_since(it, old["since"] if old else version)
            if not old:
                new.append(id)
            members = {m["name"]: m["since"] for m in (old or {}).get("members", [])}
            for m in it.get("members", []):
                _insert_since(m, members.get(m["name"], version))
                if old and m["name"] not in members:
                    new.append(f"{id}.{m['name']}")
    return new


def _pair(overloads, before):
    """Each overload with the one it was: the one with its signature, or else the next of those left over."""
    left = list(before)
    pairs = []
    for it in overloads:
        same = next((old for old in left if old["signature"] == it["signature"]), None)
        if same:
            left.remove(same)
        pairs.append([it, same])
    for pair in pairs:
        if pair[1] is None and left:
            pair[1] = left.pop(0)
    return pairs


def _insert_since(entry, since):
    doc = entry.pop("doc", None)
    members = entry.pop("members", None)
    entry["since"] = since
    if doc is not None:
        entry["doc"] = doc
    if members is not None:
        entry["members"] = members
