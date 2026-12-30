//! Image references in Markdown. Hammer shows a project image as `![image](hammer://image/<id>)`, or
//! with the destination in angle brackets, `<hammer://image/<id>>`. The alt text means nothing: Hammer
//! shows the image's own name. A reference may carry the image's layout after a `?`,
//! `hammer://image/<id>?w=50&align=left`, which [parse_layout] reads: its width as a percentage of the text
//! width, and the side it sits against.
//!
//! ```ignore
//! let scene = ops::scene::read(&project, id)?;
//! for image_id in hammer::images::find_ids(&scene.markdown) {
//!     let image = ops::image::get(&project, image_id)?;
//!     hammer::log::info(&format!("{}.{}: {} bytes", image.name, image.extension, image.content.len()));
//! }
//! ```

/// What every image reference starts with.
pub const PREFIX: &str = "hammer://image/";

/// The reference to the image `image_id`, `hammer://image/<id>`, for Markdown such as `![image](…)`.
pub fn reference(image_id: i32) -> String {
    format!("{PREFIX}{image_id}")
}

/// The side of the text an image sits against; an image without one is centred.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Align {
    /// Against the left, `left`.
    Left,
    /// Against the right, `right`.
    Right,
}

impl Align {
    /// How a reference and a prose block spell the side: `left` or `right`.
    pub fn key(self) -> &'static str {
        match self {
            Align::Left => "left",
            Align::Right => "right",
        }
    }

    /// The side a key spells, ignoring case; none for anything but `left` and `right`.
    pub fn from_key(key: &str) -> Option<Align> {
        [Align::Left, Align::Right].into_iter().find(|align| align.key().eq_ignore_ascii_case(key))
    }
}

/// How an image is laid out on its line. None is each part's default: 70% of the text width, and centred.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Layout {
    /// The width, from 1 to 100 percent of the text width.
    pub width_percent: Option<u8>,
    /// The side it sits against.
    pub align: Option<Align>,
}

impl Layout {
    /// `value` as a width when it is from 1 to 100, as Hammer reads one; none for anything else,
    /// which takes the default.
    pub fn width(value: i64) -> Option<u8> {
        u8::try_from(value).ok().filter(|width| (1..=100).contains(width))
    }
}

/// The reference to the image `image_id` laid out as `layout`, such as `hammer://image/12?w=50&align=left`:
/// each setting only when it is set, so a default layout is the plain [`reference()`].
pub fn reference_with_layout(image_id: i32, layout: Layout) -> String {
    let mut settings = Vec::new();
    if let Some(width) = layout.width_percent {
        settings.push(format!("w={width}"));
    }
    if let Some(align) = layout.align {
        settings.push(format!("align={}", align.key()));
    }
    if settings.is_empty() {
        reference(image_id)
    } else {
        format!("{}?{}", reference(image_id), settings.join("&"))
    }
}

/// The image id a reference names: `hammer://image/3`, or `<hammer://image/3>`, is 3, and so is
/// `hammer://image/3?w=50&align=left`, whose settings follow the id. None for anything else, such as
/// another scheme, an id that is empty, not all ASCII digits, or too large for an `i32`, or settings
/// holding anything but ASCII letters, digits, `=`, and `&`.
pub fn parse_reference(reference: &str) -> Option<i32> {
    split_reference(reference).map(|(id, _)| id)
}

/// The layout a reference carries, `w` as a percentage from 1 to 100 and `align` as `left` or `right`,
/// ignoring case. A setting Hammer does not know, or a value out of range, is left at its default, as is
/// the layout of anything that [parse_reference] reads no image from.
pub fn parse_layout(reference: &str) -> Layout {
    let mut layout = Layout::default();
    let Some((_, settings)) = split_reference(reference) else { return layout };
    for setting in settings.split('&') {
        let (key, value) = setting.split_once('=').unwrap_or((setting, ""));
        match key {
            "w" => layout.width_percent = value.parse::<i64>().ok().and_then(Layout::width),
            "align" => layout.align = Align::from_key(value),
            _ => {}
        }
    }
    layout
}

// The id and the settings after its `?`, empty when there are none.
fn split_reference(reference: &str) -> Option<(i32, &str)> {
    let source = reference.strip_prefix('<').and_then(|it| it.strip_suffix('>')).unwrap_or(reference);
    let rest = source.strip_prefix(PREFIX)?;
    let (digits, settings) = rest.split_once('?').unwrap_or((rest, ""));
    if digits.is_empty() || !digits.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    if !settings.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'=' || b == b'&') {
        return None;
    }
    Some((digits.parse().ok()?, settings))
}

/// Every image id `markdown` refers to, each once, in the order they first appear: in images, angle-bracket
/// destinations, reference definitions (`[map]: hammer://image/3`), and code alike, as Hammer counts them.
/// A reference is `hammer://image/` and its digits where no ASCII letter or digit, `_`, `+`, `.`, or `-`
/// comes just before it and no ASCII letter or digit, or `_`, just after, so `hammer://image/12x` names
/// none. An id too large for an `i32` names none either.
pub fn find_ids(markdown: &str) -> Vec<i32> {
    let bytes = markdown.as_bytes();
    let mut ids = Vec::new();
    let mut from = 0;
    while let Some(found) = markdown[from..].find(PREFIX) {
        let at = from + found;
        let start = at + PREFIX.len();
        let end = start + bytes[start..].iter().take_while(|b| b.is_ascii_digit()).count();
        let bounded = (at == 0 || !is_lead(bytes[at - 1])) && (end == bytes.len() || !is_word(bytes[end]));
        if end > start && bounded {
            if let Ok(id) = markdown[start..end].parse() {
                if !ids.contains(&id) {
                    ids.push(id);
                }
            }
        }
        from = end;
    }
    ids
}

/// The image a reference names, as [`parse_reference`] reads it, with its bytes, through `image.get`. Needs
/// `image.get` or `content:read`. Fails with `InvalidInput: Not an image reference: <reference>` for one
/// that names no image, and as `image.get` does for one not in `project`.
pub fn get(project: &str, reference: &str) -> crate::Result<crate::ops::ImageContent> {
    match parse_reference(reference) {
        Some(id) => crate::ops::image::get(project, id),
        None => Err(format!("InvalidInput: Not an image reference: {reference}").into()),
    }
}

fn is_word(b: u8) -> bool {
    b.is_ascii_alphanumeric() || b == b'_'
}

fn is_lead(b: u8) -> bool {
    is_word(b) || matches!(b, b'+' | b'.' | b'-')
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_reference_names_its_image_id() {
        assert_eq!(parse_reference("hammer://image/3"), Some(3));
        assert_eq!(parse_reference("<hammer://image/3>"), Some(3));
        assert_eq!(parse_reference("hammer://image/007"), Some(7));
        assert_eq!(parse_reference(&reference(42)), Some(42));
        assert_eq!(reference(42), "hammer://image/42");
        assert_eq!(parse_reference("hammer://image/2147483647"), Some(i32::MAX));
    }

    #[test]
    fn settings_after_the_id_name_the_same_image() {
        assert_eq!(parse_reference("hammer://image/3?w=50"), Some(3));
        assert_eq!(parse_reference("<hammer://image/3?w=50&align=left>"), Some(3));
        assert_eq!(parse_reference("hammer://image/3?"), Some(3));
        assert_eq!(parse_reference("hammer://image/3?x=%20"), None);
        assert_eq!(parse_reference("hammer://image/3?w=5 0"), None);
        assert_eq!(parse_reference("hammer://image/3?w=50#a"), None);
        assert_eq!(parse_reference("hammer://image/?w=50"), None);
    }

    #[test]
    fn a_reference_carries_a_width_and_a_side() {
        let layout = |reference| parse_layout(reference);
        assert_eq!(layout("hammer://image/3"), Layout::default());
        assert_eq!(layout("hammer://image/3?w=50"), Layout { width_percent: Some(50), align: None });
        assert_eq!(layout("hammer://image/3?align=right"), Layout { width_percent: None, align: Some(Align::Right) });
        assert_eq!(
            layout("<hammer://image/3?w=100&align=LEFT>"),
            Layout { width_percent: Some(100), align: Some(Align::Left) }
        );
        assert_eq!(layout("hammer://image/3?align=left&w=1").width_percent, Some(1));
    }

    #[test]
    fn a_setting_out_of_range_or_unknown_takes_the_default() {
        for text in [
            "hammer://image/3?w=0", "hammer://image/3?w=101", "hammer://image/3?w=-5", "hammer://image/3?w=",
            "hammer://image/3?w=x", "hammer://image/3?w=99999999999999999999", "hammer://image/3?align=center",
            "hammer://image/3?color=red", "hammer://image/3?w", "hammer://image/3?&&",
            "hammer://image/x?w=50", "https://example.com/3.png?w=50", "",
        ] {
            assert_eq!(parse_layout(text), Layout::default(), "{text}");
        }
        assert_eq!(parse_layout("hammer://image/3?w=0&align=left").align, Some(Align::Left));
    }

    #[test]
    fn a_layout_writes_only_what_it_sets() {
        assert_eq!(reference_with_layout(12, Layout::default()), "hammer://image/12");
        assert_eq!(reference_with_layout(12, Layout { width_percent: Some(50), align: None }), "hammer://image/12?w=50");
        let both = Layout { width_percent: Some(50), align: Some(Align::Left) };
        assert_eq!(reference_with_layout(12, both), "hammer://image/12?w=50&align=left");
        assert_eq!(parse_layout(&reference_with_layout(12, both)), both);
        assert_eq!(find_ids(&reference_with_layout(12, both)), vec![12]);
    }

    #[test]
    fn anything_else_names_no_image() {
        for text in [
            "https://example.com/3.png", "hammer://scene/3", "hammer://image/", "hammer://image/3x",
            "hammer://image/-3", "hammer://image/+3", "hammer://image/3 ", " hammer://image/3",
            "hammer://image/99999999999", "hammer://image/2147483648", "<hammer://image/3", "hammer://image/3>",
            "<<hammer://image/3>>", "<>", "", "hammer://image/３",
        ] {
            assert_eq!(parse_reference(text), None, "{text}");
        }
    }

    #[test]
    fn finds_every_referenced_id() {
        let text = "![a](hammer://image/1)\n\nSee ![b](<hammer://image/12> \"t\") and [c]: hammer://image/7";
        assert_eq!(find_ids(text), vec![1, 12, 7]);
        assert_eq!(find_ids("hammer://image/9 hammer://image/2 hammer://image/9"), vec![9, 2]);
        assert_eq!(find_ids("```\n![x](hammer://image/5)\n```\n![y](hammer://image/5)"), vec![5]);
        assert_eq!(find_ids("A [link](hammer://image/3)."), vec![3]);
        assert_eq!(find_ids("éhammer://image/4é"), vec![4]);
        assert_eq!(find_ids("No images here."), Vec::<i32>::new());
    }

    #[test]
    fn an_id_runs_to_its_last_digit_and_the_scheme_stands_alone() {
        assert_eq!(find_ids("![a](hammer://image/12)"), vec![12]);
        assert_eq!(find_ids("hammer://image/12"), vec![12]);
        assert_eq!(find_ids("hammer://image/12.png"), vec![12]);
        for text in [
            "hammer://image/12x", "hammer://image/12_", "xhammer://image/3", "_hammer://image/3", "+hammer://image/3",
            ".hammer://image/3", "-hammer://image/3", "9hammer://image/3", "hammer://image/", "hammer://image/x",
        ] {
            assert_eq!(find_ids(text), Vec::<i32>::new(), "{text}");
        }
    }

    #[test]
    fn an_id_too_large_for_an_i32_names_no_image() {
        assert_eq!(find_ids("![a](hammer://image/3) ![b](hammer://image/99999999999)"), vec![3]);
    }
}
