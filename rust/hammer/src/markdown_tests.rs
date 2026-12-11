//! `markdown_text` escapes the shared cases in tests/markdown.txt as the C and Kotlin kits do.

use crate::markdown_text;

fn unescape(s: &str) -> String {
    let mut out = String::new();
    let mut rest = s;
    while let Some(at) = rest.find("\\u{") {
        out.push_str(&rest[..at]);
        let end = at + rest[at..].find('}').unwrap();
        out.push(char::from_u32(u32::from_str_radix(&rest[at + 3..end], 16).unwrap()).unwrap());
        rest = &rest[end + 1..];
    }
    out + rest
}

#[test]
fn markdown_text_escapes_the_shared_cases() {
    let cases = include_str!("../../../tests/markdown.txt");
    for line in cases.lines().filter(|line| !line.is_empty() && !line.starts_with('#')) {
        let (text, expected) = line.split_once('\t').unwrap();
        assert_eq!(markdown_text(&unescape(text)), unescape(expected), "{line}");
    }
}
