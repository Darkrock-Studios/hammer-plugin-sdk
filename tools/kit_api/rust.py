"""Reads the Rust kit's API from rustdoc's JSON.

Signatures are the source's own text. `ops`'s functions and types are left out: they are Hammer's operations,
which api/operations.json describes.
"""
import json
import os
import re
import subprocess

import model

# rustdoc's JSON is unstable: its format changes with the compiler, so both are pinned together.
TOOLCHAIN = "1.98.1"
JSON_FORMAT = 60
TARGET = "wasm32-unknown-unknown"
GENERATED = {"hammer::ops"}


def read(root):
    target = root / "rust" / "target" / "kit-api"
    subprocess.run(
        ["cargo", *toolchain(), "rustdoc", "--quiet", "--package", "hammer-plugin-kit", "--lib", "--target", TARGET,
         "--", "-Z", "unstable-options", "--output-format", "json", "--cap-lints", "allow"],
        cwd=root / "rust", check=True,
        env={**os.environ, "RUSTC_BOOTSTRAP": "1", "CARGO_TARGET_DIR": str(target)},
    )
    doc = json.loads((target / TARGET / "doc" / "hammer.json").read_text())
    if doc["format_version"] != JSON_FORMAT:
        raise SystemExit(f"rustdoc's JSON is format {doc['format_version']}, not {JSON_FORMAT}")
    return Reader(doc, lambda name: (root / "rust" / name).read_text()).read()


def toolchain():
    """Names the pinned toolchain for rustup, unless the one in use is that version."""
    version = subprocess.run(["rustc", "--version"], capture_output=True, text=True, check=True).stdout
    return [] if version.split()[1] == TOOLCHAIN else [f"+{TOOLCHAIN}"]


class Reader:
    def __init__(self, doc, source):
        self.index = doc["index"]
        self.root = doc["root"]
        self.source = source
        self.files = {}
        self.sections = []
        self.ids = {}  # a rustdoc item's id to the id its link leads to
        self.raw = []  # (entry, rustdoc item, the entry's id), to turn into Markdown once every id is known
        self.problems = []

    def read(self):
        self.module(self.index[str(self.root)], "hammer")
        api = {"format": model.FORMAT, "language": "rust", "sections": self.sections}
        self.problems += model.undocumented(api)
        for entry, item, own in self.raw:
            entry["doc"] = self.markdown(item, own)
        return api, self.problems

    def module(self, module, path):
        section = {"name": path, "doc": module["docs"] or ""}
        self.sections.append(section)
        self.ids[module["id"]] = path
        self.raw.append((section, module, path))
        section["items"] = []
        if path in GENERATED:
            return
        children = [self.index[str(id)] for id in module["inner"]["module"]["items"]]
        for item in sorted((it for it in children if it["span"]), key=self.position):
            kind = next(iter(item["inner"]))
            if kind == "module":
                self.module(item, f"{path}::{item['name']}")
            elif kind not in ("use", "impl", "extern_crate"):
                self.item(section, item, kind, f"{path}::{item['name']}")

    def position(self, item):
        # Child modules come after the module's own items.
        return "module" in item["inner"], item["span"]["filename"], item["span"]["begin"]

    def item(self, section, item, kind, id):
        inner = item["inner"][kind]
        entry = model.item(id, kind, self.signature(item, kind), item["docs"] or "", [])
        section["items"].append(entry)
        self.ids[item["id"]] = id
        self.raw.append((entry, item, id))
        members = []
        for child in self.members(inner, kind):
            entry_member = model.member(child["name"], child["docs"] or "")
            members.append(entry_member)
            self.ids[child["id"]] = id
            self.raw.append((entry_member, child, id))
            # A variant's own fields.
            for field in self.fields(child["inner"].get("variant", {}).get("kind")):
                self.ids[field["id"]] = id
                named = model.member(f"{child['name']}.{field['name']}", field["docs"] or "")
                members.append(named)
                self.raw.append((named, field, id))
        if members:
            entry["members"] = members
        for block in inner.get("impls", []) if isinstance(inner, dict) else []:
            block = self.index[str(block)]["inner"]["impl"]
            if block["trait"] or block["blanket_impl"]:
                continue
            for method in block["items"]:
                method = self.index[str(method)]
                if method["visibility"] == "public":
                    self.item(section, method, next(iter(method["inner"])), f"{id}::{method['name']}")

    def members(self, inner, kind):
        if kind == "enum":
            return [self.index[str(id)] for id in inner["variants"]]
        return [it for it in self.fields(inner["kind"]) if it["visibility"] == "public"] if kind == "struct" else []

    def fields(self, kind):
        plain = (kind.get("plain") or kind.get("struct")) if isinstance(kind, dict) else None
        return [self.index[str(id)] for id in plain["fields"]] if plain else []

    def signature(self, item, kind):
        span = item["span"]
        lines = self.files.setdefault(span["filename"], self.source(span["filename"]).split("\n"))
        (first, start), (last, end) = span["begin"], span["end"]
        text = lines[first - 1:last]
        text[-1] = text[-1][:end]
        text[0] = text[0][:start - 1].replace("\t", "    ") + text[0][start - 1:]
        indent = len(text[0]) - len(text[0].lstrip())
        text = [line[indent:] for line in text if not re.match(r"\s*(//|#\[(serde|doc|inline|must_use))", line)]
        text = "\n".join(line.rstrip() for line in text if line.strip())
        return self.head(text) if kind == "function" else text

    @staticmethod
    def head(text):
        depth = 0
        for at, char in enumerate(text):
            depth += (char in "([") - (char in ")]")
            if char == "{" and depth == 0:
                return text[:at].rstrip()
        return text

    def markdown(self, item, own):
        links = {name.strip("`"): id for name, id in item["links"].items()}

        def link(match):
            text, target = match[1], match[2] or match[1]
            target = target.strip("`")
            if target not in links:
                if (text.startswith("`") or "::" in target) and not re.match(r"https?:|#", target):
                    self.problems.append(f"{own} links to {target}, which is not there")
                return match[0]
            id = self.ids.get(links[target])
            code = text if match[2] else "`" + re.sub(r"^(crate::|\w+@)", "", text.strip("`")) + "`"
            return f"[{code}](#{id})" if id and id != own else code

        # Code that is not a link's text is matched first, to leave it as it is.
        text = re.sub(
            r"^```.*?^```$|``.+?``|\[(`[^`]+`|[^\]`]+)\](?:\(([^)\s]+)\))?|`[^`]+`",
            lambda match: link(match) if match[1] else match[0],
            item["docs"] or "", flags=re.M | re.S,
        )
        return re.sub(r"^```ignore$", "```rust", text, flags=re.M).strip()
