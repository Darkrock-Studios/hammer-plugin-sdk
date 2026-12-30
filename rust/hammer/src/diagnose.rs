//! The `diagnose` export: Hammer sends paragraphs of a scene, and the plugin replies with the issues
//! in them, which the editor underlines. A check's manifest `scope` says which paragraphs: `paragraph`,
//! the default, sends only those whose text the check has not seen; `scene` sends every paragraph of
//! the scene each time, blank ones included, for issues that depend on other paragraphs.
//!
//! ```ignore
//! let request: Request = hammer::input_json()?;
//! let mut reply = Reply::default();
//! for (paragraph, text) in request.paragraphs.iter().enumerate() {
//!     for word in hammer::words(text).filter(|it| it.text.eq_ignore_ascii_case("very")) {
//!         reply.diagnostics.push(Diagnostic {
//!             paragraph,
//!             start: word.start,
//!             end: word.end,
//!             message: "Often weaker than nothing".into(),
//!             fixes: vec![Fix::Labelled { replacement: String::new(), label: "Remove “very”".into() }],
//!             severity: Severity::Suggestion,
//!         });
//!     }
//! }
//! Ok(serde_json::to_vec(&reply)?)
//! ```

use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};

/// What the `diagnose` export is given: read it with [crate::input_json].
#[derive(Deserialize)]
pub struct Request {
    /// Which of the manifest's `[[diagnostics]]` checks to run.
    pub diagnostics: String,
    /// The paragraphs to check, as plain text without markdown.
    pub paragraphs: Vec<String>,
    /// The project's BCP 47 tag, or none.
    pub language: Option<String>,
    /// The name of the project the text belongs to, for operations such as `entry.list`.
    pub project: String,
    /// The plugin's declared settings, every key present.
    #[serde(default)]
    pub settings: Map<String, Value>,
    /// The UI's BCP 47 tag, for messages in the user's language; not [Request::language], the text's.
    #[serde(default)]
    pub locale: Option<String>,
}

/// What the `diagnose` export returns, as JSON from serde_json. The default reports no issues.
#[derive(Serialize, Default)]
pub struct Reply {
    /// The issues found.
    pub diagnostics: Vec<Diagnostic>,
}

/// An issue in one paragraph, from `start` to `end` as UTF-8 byte offsets into it, which [crate::words] gives
/// and [crate::char_byte_offsets] makes of character positions.
#[derive(Serialize)]
pub struct Diagnostic {
    /// The paragraph's index in [Request::paragraphs].
    pub paragraph: usize,
    /// The byte offset where it starts.
    pub start: usize,
    /// The byte offset just after it.
    pub end: usize,
    /// What is wrong, for the user.
    pub message: String,
    /// Replacements offered to the user; may be empty.
    pub fixes: Vec<Fix>,
    /// How it is underlined; `Default::default()` is a mistake.
    #[serde(skip_serializing_if = "Severity::is_error")]
    pub severity: Severity,
}

/// How serious a [Diagnostic] is, which decides its underline. The JSON leaves out [Severity::Error], the
/// default.
#[derive(Serialize, Clone, Copy, PartialEq, Eq, Default, Debug)]
#[serde(rename_all = "lowercase")]
pub enum Severity {
    /// A mistake: a wavy underline.
    #[default]
    Error,
    /// Something the user may want to change: a quieter, dotted underline.
    Suggestion,
}

impl Severity {
    fn is_error(&self) -> bool {
        *self == Severity::Error
    }
}

/// A replacement for a [Diagnostic]'s range, shown to the user as itself, or as a label where the
/// replacement alone would not say what it does, such as removing a word.
#[derive(Serialize)]
#[serde(untagged)]
pub enum Fix {
    /// Shown as the replacement itself; a bare string in the JSON.
    Replace(String),
    /// Shown as a label; an object in the JSON.
    Labelled {
        /// What replaces the range; empty to remove it.
        replacement: String,
        /// What the user sees.
        label: String,
    },
}
