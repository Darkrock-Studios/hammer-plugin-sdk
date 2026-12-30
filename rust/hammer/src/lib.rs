//! Hammer's plugin kit for Rust: Hammer's imports, its operations as typed functions ([ops]), and types
//! for the JSON a plugin is given and returns. The crate is `hammer-plugin-kit` and its library is `hammer`,
//! so code writes `use hammer::...`. It doesn't re-export serde or serde_json: a plugin that derives its
//! own types or builds JSON depends on them itself.
//!
//! Hammer calls a plugin's exports by name: `export`, `action`, `diagnose`, and `command`. A plugin has at
//! most one of each, so one with two actions tells them apart by [action::Request::action]. Each is given
//! JSON, which always includes `locale`, the UI's language tag, for replying in the user's language.
//! [export], [action], and [diagnose] have types for theirs; for `command`, define a serde struct for its
//! input and read it with [input_json]. <https://developers.hammer.ink/reference> describes them all.
//!
//! An export is a `#[unsafe(no_mangle)] pub extern "C" fn` returning `i32`, whose body is [run]:
//!
//! ```ignore
//! #[unsafe(no_mangle)]
//! pub extern "C" fn action() -> i32 {
//!     hammer::run(|| {
//!         let request: Request = hammer::input_json()?;
//!         Reply::message(format!("Hello, {}", request.project)).to_json()
//!     })
//! }
//! ```
//!
//! # Features
//!
//! `getrandom`: a backend for getrandom 0.3, which has none for `wasm32-unknown-unknown`, for plugins whose
//! crates need random numbers. It reads WASI's `random_get`, the only WASI function Hammer offers for them,
//! and fails with `getrandom::Error::UNSUPPORTED` when that does. getrandom uses it only when the plugin
//! workspace's `.cargo/config.toml` says so:
//!
//! ```toml
//! [target.wasm32-unknown-unknown]
//! rustflags = ['--cfg', 'getrandom_backend="custom"']
//! ```

use serde::Serialize;
use serde::de::DeserializeOwned;
use std::sync::Once;

pub mod action;
pub mod base64;
pub mod diagnose;
pub mod export;
#[cfg(test)]
mod host_tests;
pub mod http;
pub mod images;
pub mod ops;
pub mod server;
#[cfg(test)]
mod ops_tests;
mod word_classes;
#[cfg(test)]
mod text_tests;
#[cfg(test)]
mod markdown_tests;

/// `text` as it should read in Markdown, such as a name or a message on an action's page, with what would
/// format it escaped: ``\ * _ ` [ ] < > # | ~ =`` anywhere, and at the start of a line, after any spaces
/// or tabs, a `-` or `+`, or the `.` or `)` after a number, which would start a list. So `*Interlude*`
/// doesn't turn italic, and `1. Rain` becomes `1\. Rain`. The Kotlin kit's `markdownText` and the C kit's
/// `hammer_put_markdown_text` escape the same way.
///
/// ```ignore
/// let list: String = names.iter().map(|name| format!("- {}\n", hammer::markdown_text(name))).collect();
/// ```
pub fn markdown_text(text: &str) -> String {
    let bytes = text.as_bytes();
    let mut out = String::with_capacity(text.len());
    let mut line_start = true;
    let mut at = 0;
    while at < text.len() {
        let c = bytes[at];
        if line_start && c.is_ascii_digit() {
            let end = at + bytes[at..].iter().take_while(|b| b.is_ascii_digit()).count();
            if end < bytes.len() && matches!(bytes[end], b'.' | b')') {
                out.push_str(&text[at..end]);
                out.push('\\');
                out.push(bytes[end] as char);
                at = end + 1;
                line_start = false;
                continue;
            }
        }
        // Every byte that is escaped or ends a line is ASCII, so the rest pass through whole.
        let ch = text[at..].chars().next().unwrap();
        if matches!(ch, '\\' | '*' | '_' | '`' | '[' | ']' | '<' | '>' | '#' | '|' | '~' | '=') || (line_start && matches!(ch, '-' | '+')) {
            out.push('\\');
        }
        out.push(ch);
        line_start = ch == '\n' || (line_start && (ch == ' ' || ch == '\t'));
        at += ch.len_utf8();
    }
    out
}

/// The host API version this kit targets; the manifest's `api` must match.
pub const API_VERSION: u32 = 1;

/// The longest key [cache_get] and [cache_set] take, in bytes.
pub const CACHE_MAX_KEY: usize = 1024;
/// The largest value [cache_set] takes, in bytes: 1 MiB.
pub const CACHE_MAX_VALUE: usize = 1024 * 1024;

// Extism's kernel keeps the call's input, output, and any memory passed to or from Hammer. Offsets are
// into the kernel's memory, not the module's. Tests swap the kernel's memory and hammer_dispatch for
// host_tests' fakes.
#[cfg(not(test))]
#[link(wasm_import_module = "extism:host/env")]
unsafe extern "C" {
    fn alloc(length: u64) -> u64;
    fn free(offset: u64);
    fn length(offset: u64) -> u64;
    fn load_u8(offset: u64) -> u8;
    fn load_u64(offset: u64) -> u64;
    fn store_u8(offset: u64, value: u8);
    fn store_u64(offset: u64, value: u64);
}

#[cfg(test)]
use host_tests::kernel::{alloc, free, hammer_dispatch, length, load_u8, load_u64, store_u8, store_u64};

#[link(wasm_import_module = "extism:host/env")]
unsafe extern "C" {
    fn input_length() -> u64;
    fn input_load_u8(index: u64) -> u8;
    fn input_load_u64(index: u64) -> u64;
    fn output_set(offset: u64, length: u64);
    fn error_set(offset: u64);
    fn log_debug(offset: u64);
    fn log_info(offset: u64);
    fn log_warn(offset: u64);
    fn log_error(offset: u64);
}

#[cfg(not(test))]
#[link(wasm_import_module = "extism:host/user")]
unsafe extern "C" {
    fn hammer_dispatch(request: u64) -> u64;
}

#[link(wasm_import_module = "extism:host/user")]
unsafe extern "C" {
    fn hammer_cache_get(key: u64) -> u64;
    fn hammer_cache_set(key: u64, value: u64);
    fn hammer_progress(report: u64);
    fn hammer_resource(name: u64) -> u64;
}

fn to_kernel(bytes: &[u8]) -> u64 {
    to_kernel_parts(&[bytes])
}

/// One kernel allocation holding `parts` one after another.
fn to_kernel_parts(parts: &[&[u8]]) -> u64 {
    unsafe {
        let offset = alloc(parts.iter().map(|part| part.len() as u64).sum());
        let mut at = offset;
        for part in parts {
            let mut chunks = part.chunks_exact(8);
            for chunk in &mut chunks {
                store_u64(at, u64::from_le_bytes(chunk.try_into().unwrap()));
                at += 8;
            }
            for &byte in chunks.remainder() {
                store_u8(at, byte);
                at += 1;
            }
        }
        offset
    }
}

fn from_kernel(offset: u64) -> Vec<u8> {
    from_kernel_range(offset, 0, unsafe { length(offset) })
}

/// The bytes from `start` up to `end` of the kernel memory at `offset`.
fn from_kernel_range(offset: u64, start: u64, end: u64) -> Vec<u8> {
    unsafe {
        let mut bytes = Vec::with_capacity((end - start) as usize);
        let mut at = start;
        while at + 8 <= end {
            bytes.extend_from_slice(&load_u64(offset + at).to_le_bytes());
            at += 8;
        }
        while at < end {
            bytes.push(load_u8(offset + at));
            at += 1;
        }
        bytes
    }
}

/// A dispatch message at `offset` as its JSON and, after its first 0x00, its body: none when it has no
/// 0x00. JSON never holds a raw 0x00, so the first one ends it.
fn message_from_kernel(offset: u64) -> (Vec<u8>, Option<Vec<u8>>) {
    let size = unsafe { length(offset) };
    let mut at = 0;
    let zero = loop {
        if at + 8 <= size {
            let word = unsafe { load_u64(offset + at) }.to_le_bytes();
            match word.iter().position(|&byte| byte == 0) {
                Some(i) => break Some(at + i as u64),
                None => at += 8,
            }
        } else if at < size {
            if unsafe { load_u8(offset + at) } == 0 {
                break Some(at);
            }
            at += 1;
        } else {
            break None;
        }
    };
    match zero {
        Some(zero) => (from_kernel_range(offset, 0, zero), Some(from_kernel_range(offset, zero + 1, size))),
        None => (from_kernel_range(offset, 0, size), None),
    }
}

/// A failure to report to the user. `?` converts any error into one, and `.into()` a message.
///
/// ```ignore
/// let request = hammer::input_json::<Request>().map_err(|_| "No project to report on")?;
/// ```
pub type Error = Box<dyn std::error::Error>;

/// What an export's body and most of the kit's functions return.
pub type Result<T> = std::result::Result<T, Error>;

/// Runs an export's body, and returns what the export should. On Ok, the body's output, such as a `String`
/// or `Vec<u8>`, is the call's, and this returns 0; on Err, the user sees the error's message, and this
/// returns 1. A panic traps, but the user sees its message too: the first `run` installs a panic hook for
/// that, replacing any other.
pub fn run<O: AsRef<[u8]>>(body: impl FnOnce() -> Result<O>) -> i32 {
    static PANIC_HOOK: Once = Once::new();
    // A panic aborts the call with a trap; the message set here is what the user sees.
    PANIC_HOOK.call_once(|| std::panic::set_hook(Box::new(|info| set_error(&info.to_string()))));
    match body() {
        Ok(output) => {
            let output = output.as_ref();
            unsafe { output_set(to_kernel(output), output.len() as u64) };
            0
        }
        Err(error) => {
            set_error(&error.to_string());
            1
        }
    }
}

fn set_error(message: &str) {
    unsafe { error_set(to_kernel(message.as_bytes())) };
}

/// The call's input, as raw bytes.
pub fn input() -> Vec<u8> {
    unsafe {
        let size = input_length() as usize;
        let mut bytes = Vec::with_capacity(size);
        let mut at = 0;
        while at + 8 <= size {
            bytes.extend_from_slice(&input_load_u64(at as u64).to_le_bytes());
            at += 8;
        }
        while at < size {
            bytes.push(input_load_u8(at as u64));
            at += 1;
        }
        bytes
    }
}

/// The call's input, JSON, read into a `T`; Err when it isn't one.
pub fn input_json<T: DeserializeOwned>() -> Result<T> {
    Ok(serde_json::from_slice(&input())?)
}

#[derive(serde::Deserialize)]
struct Reply {
    #[serde(default)]
    output: serde_json::Value,
    error: Option<ReplyError>,
}

#[derive(serde::Deserialize)]
struct ReplyError {
    kind: String,
    #[serde(default)]
    message: String,
}

/// Runs a Hammer operation the manifest's `[permissions] operations` asks for, such as
/// `call::<Tree>("scene.tree", &json!({"project": name}))`, and reads its output into a `T`: `()` or an
/// `Option` for one that returns nothing, since a null output is a success. Prefer the typed functions in
/// [ops], and this for an output type of your own.
///
/// A failure's message is `<kind>: <message>`, its kind NotFound, InvalidInput, PermissionDenied,
/// Unauthorized (the sync server wants a new sign-in), Busy (such as a project that is syncing: try again
/// shortly), or Failed.
pub fn call<T: DeserializeOwned>(operation: &str, input: &impl Serialize) -> Result<T> {
    let reply = dispatch(&[&request(operation, input)?]);
    let json = from_kernel(reply);
    unsafe { free(reply) };
    output(&json)
}

/// Runs an operation whose output is bytes, one whose descriptor in `ops.list` says `"bytes": "output"`
/// such as `image.bytes`, and returns them. Hammer sends them raw after its reply instead of as base64.
/// Failures are as [call]'s, and `Failed: Hammer sent no bytes for <operation>` when none came.
///
/// Needs Hammer 4.1: check `ops.list` first in a plugin that also runs on an older one, which fails these
/// operations as NotFound.
pub fn call_bytes(operation: &str, input: &impl Serialize) -> Result<Vec<u8>> {
    let reply = dispatch(&[&request(operation, input)?]);
    let (json, body) = message_from_kernel(reply);
    unsafe { free(reply) };
    output::<serde::de::IgnoredAny>(&json)?;
    body.ok_or_else(|| format!("Failed: Hammer sent no bytes for {operation}").into())
}

/// Runs an operation that takes bytes, one whose descriptor in `ops.list` says `"bytes": "input"` such as
/// `image.add.bytes`, and reads its output into a `T`: `input` leaves out `content`, and `bytes` go raw
/// after it instead of as base64. Failures are as [call]'s.
///
/// Needs Hammer 4.1: check `ops.list` first in a plugin that also runs on an older one, which fails any
/// request carrying bytes as InvalidInput.
pub fn call_with_bytes<T: DeserializeOwned>(operation: &str, input: &impl Serialize, bytes: &[u8]) -> Result<T> {
    let reply = dispatch(&[&request(operation, input)?, &[0], bytes]);
    let json = from_kernel(reply);
    unsafe { free(reply) };
    output(&json)
}

fn request(operation: &str, input: &impl Serialize) -> Result<Vec<u8>> {
    #[derive(Serialize)]
    struct Request<'a, I> {
        operation: &'a str,
        input: &'a I,
    }
    Ok(serde_json::to_vec(&Request { operation, input })?)
}

/// Sends the message made of `parts` to Hammer, returning the reply's offset.
fn dispatch(parts: &[&[u8]]) -> u64 {
    let request = to_kernel_parts(parts);
    let reply = unsafe { hammer_dispatch(request) };
    unsafe { free(request) };
    reply
}

/// A reply's output, or its error.
fn output<T: DeserializeOwned>(json: &[u8]) -> Result<T> {
    let reply: Reply = serde_json::from_slice(json)?;
    match reply.error {
        Some(error) => Err(format!("{}: {}", error.kind, error.message).into()),
        // An output of null is still a success.
        None => Ok(serde_json::from_value(reply.output)?),
    }
}

/// The value cached under `key`, or None when there is none or the key is over [CACHE_MAX_KEY].
///
/// Each plugin has its own cache, which Hammer keeps between calls and runs. Hammer may drop any value at
/// any time, and clears them all when the plugin is installed again or uninstalled. A call still running on
/// the old version during an install may write after the clear, so put a version in keys whose values'
/// format may change.
pub fn cache_get(key: &str) -> Option<Vec<u8>> {
    if key.len() > CACHE_MAX_KEY {
        return None;
    }
    let key = to_kernel(key.as_bytes());
    let value = unsafe { hammer_cache_get(key) };
    unsafe { free(key) };
    if value == 0 {
        return None;
    }
    let bytes = from_kernel(value);
    unsafe { free(value) };
    Some(bytes)
}

/// Caches `value` under `key`, for [cache_get]; an empty value removes it. False, storing nothing, when the
/// key is over [CACHE_MAX_KEY] or the value over [CACHE_MAX_VALUE].
pub fn cache_set(key: &str, value: &[u8]) -> bool {
    if key.len() > CACHE_MAX_KEY || value.len() > CACHE_MAX_VALUE {
        return false;
    }
    let key = to_kernel(key.as_bytes());
    let value = if value.is_empty() { 0 } else { to_kernel(value) };
    unsafe {
        hammer_cache_set(key, value);
        free(key);
        if value != 0 {
            free(value);
        }
    }
    true
}

/// Reads a file from the package's `resources/` by its path there, such as `words/en.txt`: None when
/// the package has none by that name, or it is empty. Hammer reads it from the package on every call,
/// so keep one you use often.
pub fn resource(name: &str) -> Option<Vec<u8>> {
    let name = to_kernel(name.as_bytes());
    let value = unsafe { hammer_resource(name) };
    unsafe { free(name) };
    if value == 0 {
        return None;
    }
    let bytes = from_kernel(value);
    unsafe { free(value) };
    Some(bytes)
}

/// Reports how far an action has got: `fraction` from 0 to 1 when known, clamped to that, and a line saying
/// what it is doing. Hammer shows it while the action runs. When the user has stopped the run, the call
/// does not return: the action ends there.
pub fn progress(fraction: Option<f64>, message: Option<&str>) {
    #[derive(Serialize)]
    struct Report<'a> {
        #[serde(skip_serializing_if = "Option::is_none")]
        fraction: Option<f64>,
        #[serde(skip_serializing_if = "Option::is_none")]
        message: Option<&'a str>,
    }
    let fraction = fraction.map(|it| it.clamp(0.0, 1.0));
    let Ok(report) = serde_json::to_vec(&Report { fraction, message }) else { return };
    let handle = to_kernel(&report);
    unsafe {
        hammer_progress(handle);
        free(handle);
    }
}

/// The UTF-8 byte offset of each character of `text`, plus one for its end, so a range counted in
/// characters becomes the byte range Hammer expects: characters `start..end` are the bytes
/// `offsets[start]..offsets[end]`.
pub fn char_byte_offsets(text: &str) -> Vec<usize> {
    text.char_indices().map(|(at, _)| at).chain(std::iter::once(text.len())).collect()
}

/// A word [words] found, with the offsets a [`diagnose::Diagnostic`] takes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Word<'a> {
    /// The word itself.
    pub text: &'a str,
    /// The UTF-8 byte offset in the text where it starts.
    pub start: usize,
    /// The byte offset just after it.
    pub end: usize,
}

/// The words in `text`, in order. A word is a run of letters, with any combining marks on them, so
/// accents, Indic vowel signs, and Arabic vowel marks stay in their word. An apostrophe (`'` or `’`), the
/// Catalan middle dot, Hebrew's geresh and gershayim, ZWNJ, ZWJ, or a soft hyphen between two letters
/// stays inside too, so "don't", "l'arbre", and "col·lecció" are one word each. Digits, hyphens, and
/// everything else end a word.
///
/// Chinese and Japanese put no spaces between words, so each of their characters (Han, kana, and
/// Bopomofo) is a word of its own. Thai, Lao, Khmer, and Burmese don't either, but there each run of
/// letters is one word.
///
/// Letters come from a table of Unicode 17, the same one the Kotlin kit's `words` and the C kit's
/// `hammer_words` use, so all three split text the same way.
///
/// ```ignore
/// for word in hammer::words(text).filter(|it| it.text.eq_ignore_ascii_case("very")) {
///     // word.start..word.end is the range a Diagnostic takes
/// }
/// ```
pub fn words(text: &str) -> impl Iterator<Item = Word<'_>> {
    let class_at = move |at: usize| text[at..].chars().next().map_or(word_class::OTHER, word_class::of);
    let after = move |at: usize| at + text[at..].chars().next().map_or(0, char::len_utf8);
    let mut at = 0;
    std::iter::from_fn(move || {
        while at < text.len() {
            let start = at;
            let class = class_at(at);
            at = after(at);
            match class {
                word_class::IDEOGRAPH => {
                    while class_at(at) == word_class::MARK {
                        at = after(at);
                    }
                }
                word_class::LETTER => loop {
                    let next = class_at(at);
                    let inside = next == word_class::LETTER
                        || next == word_class::MARK
                        || (next == word_class::JOINER && class_at(after(at)) == word_class::LETTER);
                    if !inside {
                        break;
                    }
                    at = after(at);
                },
                _ => continue,
            }
            return Some(Word { text: &text[start..at], start, end: at });
        }
        None
    })
}

mod word_class {
    pub const OTHER: u8 = 0;
    pub const LETTER: u8 = 1;
    pub const MARK: u8 = 2;
    pub const IDEOGRAPH: u8 = 3;
    pub const JOINER: u8 = 4;

    pub fn of(c: char) -> u8 {
        match c {
            'a'..='z' | 'A'..='Z' => LETTER,
            '\'' => JOINER,
            '\0'..='\x7F' => OTHER,
            _ => {
                let code = c as u32;
                crate::word_classes::WORD_CLASSES
                    .binary_search_by(|&(first, last, _)| {
                        if last < code {
                            std::cmp::Ordering::Less
                        } else if first > code {
                            std::cmp::Ordering::Greater
                        } else {
                            std::cmp::Ordering::Equal
                        }
                    })
                    .map_or(OTHER, |i| crate::word_classes::WORD_CLASSES[i].2)
            }
        }
    }
}

#[cfg(feature = "getrandom")]
mod random {
    #[link(wasm_import_module = "wasi_snapshot_preview1")]
    unsafe extern "C" {
        fn random_get(buf: *mut u8, len: usize) -> u16;
    }

    /// getrandom's backend, from the one WASI function Hammer offers for it. Needs
    /// `--cfg getrandom_backend="custom"`, which this workspace's `.cargo/config.toml` sets.
    #[unsafe(no_mangle)]
    unsafe extern "Rust" fn __getrandom_v03_custom(dest: *mut u8, len: usize) -> Result<(), getrandom::Error> {
        match unsafe { random_get(dest, len) } {
            0 => Ok(()),
            _ => Err(getrandom::Error::UNSUPPORTED),
        }
    }
}

/// Writes to Hammer's own log, where a message reads `Plugin '<id>': <message>`.
pub mod log {
    fn send(to: unsafe extern "C" fn(u64), message: &str) {
        let handle = super::to_kernel(message.as_bytes());
        unsafe {
            to(handle);
            super::free(handle);
        }
    }

    /// Logs `message` at debug level.
    pub fn debug(message: &str) {
        send(super::log_debug, message)
    }

    /// Logs `message` at info level.
    pub fn info(message: &str) {
        send(super::log_info, message)
    }

    /// Logs `message` at warn level.
    pub fn warn(message: &str) {
        send(super::log_warn, message)
    }

    /// Logs `message` at error level.
    pub fn error(message: &str) {
        send(super::log_error, message)
    }
}
