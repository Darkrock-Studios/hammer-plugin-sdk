"""python3 -m unittest discover -s tools/kit_api -p 'test_*.py'"""
import textwrap
import unittest

import c
import kotlin
import model
import rust


def header(text):
    section = c.read_header("hammer_x.h", "// The header.\n\n" + textwrap.dedent(text))
    return {it["id"]: it for it in section["items"]}, section


class CTest(unittest.TestCase):
    def test_reads_each_kind_of_declaration(self):
        items, section = header("""
            #ifndef HAMMER_X_H
            #define HAMMER_X_H

            // A limit.
            #define HAMMER_LIMIT 16 // bytes

            // A call.
            #define HAMMER_CALL(a, b) \\
              hammer_call(a, b)

            // Adds.
            __attribute__((noreturn)) void hammer_add(const char *a,
                                                      int b) {
              if (a) { b++; }
            }

            // A pair.
            typedef struct {
              int a, b; // Both.
              // Its name.
              char name[8];
            } HammerPair;

            // The list.
            static const char *const hammer_list[] = {
              "a",
            };
            #endif
        """)
        self.assertEqual("The header.", section["doc"])
        self.assertEqual({
            "HAMMER_LIMIT": "#define HAMMER_LIMIT 16",
            "HAMMER_CALL": "#define HAMMER_CALL(a, b)",
            "hammer_add": "__attribute__((noreturn)) void hammer_add(const char *a,\n"
                          "                                          int b);",
            "HammerPair": "typedef struct {\n  int a, b;\n  char name[8];\n} HammerPair;",
            "hammer_list": "static const char *const hammer_list[];",
        }, {id: it["signature"] for id, it in items.items()})
        self.assertEqual(
            [("a", "Both."), ("b", "Both."), ("name", "Its name.")],
            [(m["name"], m["doc"]) for m in items["HammerPair"]["members"]],
        )

    def test_a_string_with_slashes_is_not_a_comment(self):
        items, _ = header("""
            // A prefix.
            #define HAMMER_PREFIX "hammer://image/" // no id
        """)
        self.assertEqual('#define HAMMER_PREFIX "hammer://image/"', items["HAMMER_PREFIX"]["signature"])

    def test_adjoining_declarations_share_a_comment(self):
        items, _ = header("""
            // Two.
            void hammer_a(void);
            void hammer_b(void);

            void hammer_c(void);
        """)
        self.assertEqual("hammer_a", items["hammer_b"]["group"])
        self.assertNotIn("group", items["hammer_c"])
        self.assertEqual("", items["hammer_c"]["doc"])

    def test_constants_of_a_nameless_enum_share_its_comment(self):
        items, _ = header("""
            // The classes.
            enum { HAMMER_A, HAMMER_B = 4 };
        """)
        self.assertEqual("The classes.", items["HAMMER_A"]["doc"])
        self.assertEqual("HAMMER_A", items["HAMMER_B"]["group"])

    def test_reads_the_members_of_a_one_line_type_once(self):
        items, _ = header("""
            // A format.
            typedef enum { HAMMER_PLAIN, HAMMER_RICH = 4, HAMMER_FULL } HammerFormat;
        """)
        self.assertEqual(
            ["HAMMER_PLAIN", "HAMMER_RICH", "HAMMER_FULL"], [m["name"] for m in items["HammerFormat"]["members"]]
        )

    def test_leaves_out_internals_and_the_implementation(self):
        items, _ = header("""
            // Internal: a helper.
            void hammer_a(void);
            void hammer_b(void);

            // Public.
            void hammer_c(void);

            #ifdef HAMMER_IMPLEMENTATION
            #ifdef HAMMER_NATIVE
            void hammer_d(void) {}
            #endif
            void hammer_e(void) {}
            #endif

            // After.
            void hammer_f(void);
        """)
        self.assertEqual(["hammer_c", "hammer_f"], list(items))

    def test_a_comment_becomes_markdown(self):
        doc = "Calls hammer_a with a *char and an array[2]:\n\n  hammer_a(x);\n\n  hammer_b(y);\n\nSee `hammer_a`."
        self.assertEqual(
            "Calls [`hammer_a`](#hammer_a) with a \\*char and an array\\[2\\]:\n\n"
            "```c\nhammer_a(x);\n\nhammer_b(y);\n```\n\nSee `hammer_a`.",
            c.markdown(doc, {"hammer_a"}),
        )


class RustTest(unittest.TestCase):
    def markdown(self, docs, links, ids):
        reader = rust.Reader({"index": {}, "root": 0}, None)
        reader.ids = ids
        return reader.markdown({"docs": docs, "links": links}, "hammer::x"), reader.problems

    def test_links_by_id_and_leaves_code_alone(self):
        text, problems = self.markdown(
            "[`Field::a()`]), and `b`, [the call](crate::call), [std::vec], `[i]`\n```\n[`Field::a()`]\n```",
            {"`Field::a()`": 1, "crate::call": 2, "std::vec": 9}, {1: "hammer::Field::a", 2: "hammer::call"},
        )
        self.assertEqual(
            "[`Field::a()`](#hammer::Field::a)), and `b`, [the call](#hammer::call), `std::vec`, `[i]`\n"
            "```\n[`Field::a()`]\n```", text)
        self.assertEqual([], problems)

    def test_reports_a_link_rustdoc_could_not_resolve(self):
        _, problems = self.markdown("[`Gone`], [crate::gone]", {}, {})
        self.assertEqual(
            ["hammer::x links to Gone, which is not there", "hammer::x links to crate::gone, which is not there"], problems)

    def test_a_function_signature_ends_before_its_body(self):
        self.assertEqual("pub fn a(b: [u8; 2]) -> C", rust.Reader.head("pub fn a(b: [u8; 2]) -> C {\n    d\n}"))


class KotlinTest(unittest.TestCase):
    @staticmethod
    def symbol(id, kind, signature, line, doc="Doc.", **more):
        return {"id": id, "kind": kind, "package": "hammer", "file": "A.kt", "line": line, "sourceSet": "common",
                "extension": False, "override": False, "signature": signature, "doc": doc, **more}

    def test_arranges_members_overrides_and_links(self):
        api, problems = kotlin.arrange([
            self.symbol("A.b", "property", "val b: Int", 2),
            self.symbol("A", "class", "class A(\n\tval b: Int,\n)", 1, "Has [`b`](api:hammer.A.b)."),
            self.symbol("A.c", "property", "val c: Int", 3, "", serialName="see"),
            self.symbol("A.d", "function", "override fun d()", 4, "", override=True),
            self.symbol("A.b", "function", "fun A.b()", 5, "See [`b`](api:hammer.A.b), [`e`](api:hammer.ops.e).",
                        extension=True),
            self.symbol("f", "function", "fun f()", 6, "See [`b`](api:hammer.A.b())."),
        ])
        self.assertEqual([], problems)
        a, b, f = api["sections"][0]["items"]
        self.assertEqual("Has `b`.", a["doc"])
        self.assertEqual([
            {"name": "b", "doc": "Doc."},
            {"name": "c", "signature": "val c: Int", "serialName": "see", "doc": ""},
        ], a["members"])
        self.assertEqual("See [`b`](#A), `e`.", b["doc"])
        self.assertEqual("See [`b`](#A.b).", f["doc"])


class SinceTest(unittest.TestCase):
    @staticmethod
    def api(*items):
        return {"sections": [{"items": list(items)}]}

    def test_since_is_the_first_release_with_the_symbol(self):
        before = self.api(model.item("a", "type", "a", "A.", [model.member("x")]), model.item("f", "function", "f(Int)", "F."))
        model.set_since(before, None, "1.0.0")
        now = self.api(
            model.item("a", "type", "a2", "A.", [model.member("x"), model.member("y")]),
            model.item("f", "function", "f(String)", "F."), model.item("f", "function", "f(Int)", "F."),
        )
        self.assertEqual(["a.y", "f"], model.set_since(now, before, "1.1.0"))
        a, string, integer = now["sections"][0]["items"]
        self.assertEqual("1.0.0", a["since"])
        self.assertEqual(["1.0.0", "1.1.0"], [m["since"] for m in a["members"]])
        self.assertEqual("1.1.0", string["since"])
        self.assertEqual("1.0.0", integer["since"])

    def test_reports_an_item_that_says_nothing(self):
        api = self.api(model.item("a", "type", "a"), model.item("b", "type", "b", group="c"))
        self.assertEqual(["a has no doc comment"], model.undocumented(api))


if __name__ == "__main__":
    unittest.main()
