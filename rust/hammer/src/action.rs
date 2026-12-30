//! The `action` export: an item on the menus of the screens in the manifest entry's `places`. Hammer
//! asks for any `[[actions.field]]`s first, then calls it, and every call returns a [Reply] as JSON.
//! A reply with a [Page] shows it in the action's dialog; pressing one of the page's buttons calls the
//! action again with the button's id, the page's values as [Request::input], and the page's `state`.
//! A reply with `errors` keeps the user on the page they were on, one with `open` ends the action and
//! goes to an item, and one with none of these ends the action or, after a change call, leaves the page as
//! it was. A `message` is shown briefly either way.
//!
//! A field with [`Field::on_change()`] calls the action when the user changes it, rather than at a button.
//!
//! ```ignore
//! let page = Page {
//!     title: Some("Who?".into()),
//!     fields: vec![Field::text("name", "Name").required()],
//!     buttons: vec![Button::new("back", "Back").skip_checks(), Button::new("next", "Next").primary()],
//!     ..Page::default()
//! }
//! .with_state(&Step { step: 2 })?;
//! Reply::page(page).to_json()
//! ```

use serde::de::DeserializeOwned;
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};
use std::collections::BTreeMap;

/// What the `action` export is given: read it with [crate::input_json].
#[derive(Deserialize)]
pub struct Request {
    /// Which of the manifest's `[[actions]]` to run.
    pub action: String,
    /// The project's name.
    pub project: String,
    /// The plugin's declared settings, every key present.
    #[serde(default)]
    pub settings: Map<String, Value>,
    /// A value for each field of the page the user was on; on the first call, the action's
    /// `[[actions.field]]`s. [`Request::input()`] reads it into a type.
    #[serde(default)]
    pub input: Map<String, Value>,
    /// Where the action was run from.
    #[serde(default)]
    pub context: Context,
    /// The id of the button pressed; none on the first call, which opens the action or runs the
    /// manifest's fields, and on a change call.
    #[serde(default)]
    pub button: Option<String>,
    /// The key of the [`Field::on_change()`] field whose change made this call; none for any other. Needs
    /// Hammer 4.1.
    #[serde(default)]
    pub changed: Option<String>,
    /// The last page's `state`, as it was written; none on the first call. [`Request::state()`] reads it into
    /// a type.
    #[serde(default)]
    pub state: Option<Value>,
    /// Set on the first call after Hammer restored a run the user had left.
    #[serde(default)]
    pub resumed: bool,
    /// The UI's BCP 47 tag, for replying in the user's language; not the project's language.
    #[serde(default)]
    pub locale: Option<String>,
}

impl Request {
    /// The input read into a `T`, with a field per field of the page.
    pub fn input<T: DeserializeOwned>(&self) -> crate::Result<T> {
        Ok(serde_json::from_value(Value::Object(self.input.clone()))?)
    }

    /// The state read into a `T`: none when there is none, or it is not a `T`.
    pub fn state<T: DeserializeOwned>(&self) -> Option<T> {
        self.state.as_ref().and_then(|state| T::deserialize(state).ok())
    }
}

/// The screen an action was run from, and the item it shows. The default, for a request without one, is
/// `project` with no id.
#[derive(Deserialize)]
pub struct Context {
    /// `project`, `scene`, `note`, `entry`, or `event`.
    pub place: String,
    /// The id of the item the screen shows; none on Project Home.
    #[serde(default)]
    pub id: Option<i64>,
}

impl Default for Context {
    fn default() -> Self {
        Context { place: "project".into(), id: None }
    }
}

/// What an `action` export returns, as [Reply::to_json]. Every part is optional; the default ends the
/// action without a word or, after a change call, leaves the page as it was. Each constructor sets one
/// part; struct update syntax combines them:
///
/// ```ignore
/// Reply { message: Some("Added".into()), ..Reply::open(Open::new("entry", Some(12))) }
/// ```
#[derive(Serialize, Default)]
pub struct Reply {
    /// A page to show in the action's dialog.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub page: Option<Page>,
    /// Shown briefly, whatever else the reply does.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub message: Option<String>,
    /// Messages by field key, shown under each field, keeping the user on the page they were on with
    /// what they entered; a key of `""`, or one that is no field's, is shown for the whole page.
    #[serde(skip_serializing_if = "BTreeMap::is_empty")]
    pub errors: BTreeMap<String, String>,
    /// An item to go to, ending the action.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub open: Option<Open>,
}

impl Reply {
    /// Ends the action or, after a change call, leaves the page as it was, showing `message` briefly.
    pub fn message(message: impl Into<String>) -> Reply {
        Reply { message: Some(message.into()), ..Reply::default() }
    }

    /// Shows `markdown` alone, a report the user can copy or save as a note.
    pub fn document(markdown: impl Into<String>) -> Reply {
        Reply::page(Page { markdown: Some(markdown.into()), ..Page::default() })
    }

    /// Shows `page` in the action's dialog.
    pub fn page(page: Page) -> Reply {
        Reply { page: Some(page), ..Reply::default() }
    }

    /// Keeps the user on the page, showing `message` under the field `key`, or for the whole page when
    /// `key` is `""`.
    pub fn error(key: impl Into<String>, message: impl Into<String>) -> Reply {
        Reply { errors: BTreeMap::from([(key.into(), message.into())]), ..Reply::default() }
    }

    /// Ends the action and goes to an item.
    pub fn open(open: Open) -> Reply {
        Reply { open: Some(open), ..Reply::default() }
    }

    /// What the `action` export returns for this reply, from [crate::run]'s body.
    pub fn to_json(&self) -> crate::Result<String> {
        Ok(serde_json::to_string(self)?)
    }
}

/// What the action's dialog shows. Every part is optional.
#[derive(Serialize, Default)]
pub struct Page {
    /// The page's title.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub title: Option<String>,
    /// Markdown shown on the page.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub markdown: Option<String>,
    /// The fields to fill in, in order.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub fields: Vec<Field>,
    /// The buttons, each calling the action again.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub buttons: Vec<Button>,
    /// Handed back untouched as the next call's [`Request::state()`]. Hammer never reads it, and fails a
    /// call whose state is over 1 MiB as JSON.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub state: Option<Value>,
}

impl Page {
    /// The page with `state` as its state, for [`Request::state()`] to read back.
    pub fn with_state(mut self, state: &impl Serialize) -> crate::Result<Page> {
        self.state = Some(serde_json::to_value(state)?);
        Ok(self)
    }
}

/// A field of a page, made by a constructor such as [Field::text] and the modifiers chained on it. Its
/// value comes back in the next call's input under its key: a string for `text` and `choice`, a bool, an
/// integer, for `scenes` a list of scene ids (one id or null when [Field::single]), for `entity` an
/// [EntityRef] or null (a list of them when [`Field::multiple()`]), and for `file` a [PickedFile] or null. A
/// `markdown` field has none, and isn't in the input.
///
/// Hammer checks `required`, an `int`'s bounds, a `choice`'s options, that an `entity`'s picks exist and
/// match its filters, and a `file`'s size and extension before calling, unless the button pressed skips
/// them or a change made the call. `file` and `markdown` fields and `on_change` need Hammer 4.1.
#[derive(Serialize, Clone)]
pub struct Field {
    /// What its value goes by in the input, and its message in [Reply::errors].
    pub key: String,
    /// What kind of field it is, `type` in the JSON.
    #[serde(rename = "type")]
    pub kind: FieldKind,
    /// The name shown for it. Empty for a `markdown` field, which has none and ignores it.
    pub label: String,
    /// A line of help shown with it.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub hint: Option<String>,
    /// Whether it must be filled in: for `text`, not blank; for `scenes`, not empty; for `entity` and `file`,
    /// a pick. The other kinds ignore it.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub required: bool,
    /// The initial value; none for the kind's own: false, `min` or 0, the first option, "", or none. A
    /// `file` has none.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub default: Option<Value>,
    /// The least an `int` may be; none for no bound.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub min: Option<i64>,
    /// The most an `int` may be; none for no bound.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub max: Option<i64>,
    /// What a `choice` offers.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub options: Vec<Choice>,
    /// What edits a `text`.
    #[serde(skip_serializing_if = "TextFormat::is_plain")]
    pub format: TextFormat,
    /// Whether a plain `text` has several lines.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub multiline: bool,
    /// An `entity`'s kinds of item: `scene`, `note`, `entry`, or `event`; all four when empty.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub kinds: Vec<String>,
    /// An `entity`'s types of entry: `person`, `place`, `thing`, `event`, or `idea`; any when empty.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub entry_types: Vec<String>,
    /// An `entity`'s tags: an item needs one of them; any item when empty.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub tags: Vec<String>,
    /// Whether the value is a list; none for the kind's own, a list for `scenes` and one item for
    /// `entity`.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub multiple: Option<bool>,
    /// A `file`'s extensions, each 1 to 16 lowercase letters and digits, without the dot, such as `zip`; any
    /// file when empty.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub extensions: Vec<String>,
    /// The largest file a `file` field takes, in MiB, from 1 to [FILE_MAX_MIB]; none for
    /// [FILE_DEFAULT_MIB].
    #[serde(skip_serializing_if = "Option::is_none")]
    pub max_mib: Option<u32>,
    /// A `markdown` field's text.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub markdown: Option<String>,
    /// Whether a change calls the action, as [`Field::on_change()`] describes; only for a `bool`, `choice`,
    /// `scenes`, or `entity`. Needs Hammer 4.1.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub on_change: bool,
}

/// The largest file a `file` field takes when it does not say, in MiB.
pub const FILE_DEFAULT_MIB: u32 = 8;

/// The most a `file` field's `max_mib` may be.
pub const FILE_MAX_MIB: u32 = 32;

/// A field's type, lowercase in the JSON. [Field]'s constructors set it.
#[derive(Serialize, Clone, Copy, PartialEq, Eq, Debug)]
#[serde(rename_all = "lowercase")]
pub enum FieldKind {
    /// [Field::text]'s.
    Text,
    /// [Field::bool]'s.
    Bool,
    /// [Field::int]'s.
    Int,
    /// [Field::choice]'s.
    Choice,
    /// [Field::scenes]'s.
    Scenes,
    /// [Field::entity]'s.
    Entity,
    /// [Field::file]'s. Needs Hammer 4.1.
    File,
    /// [`Field::markdown()`]'s. Needs Hammer 4.1.
    Markdown,
}

/// What edits a `text` field: `plain`, `rich`, or `rich-extended` in the JSON. The value of the last two is
/// markdown.
#[derive(Serialize, Clone, Copy, PartialEq, Eq, Default, Debug)]
#[serde(rename_all = "kebab-case")]
pub enum TextFormat {
    /// An ordinary text field.
    #[default]
    Plain,
    /// The scene editor's, with its format bar.
    Rich,
    /// The scene editor's, with the extended format bar: highlight, task lists, and tables.
    RichExtended,
}

impl TextFormat {
    fn is_plain(&self) -> bool {
        *self == TextFormat::Plain
    }
}

/// One of a `choice` field's options.
#[derive(Serialize, Clone)]
pub struct Choice {
    /// What comes back in the input.
    pub value: String,
    /// What the user sees.
    pub label: String,
}

impl Choice {
    /// An option shown as `label`, whose value is `value`.
    pub fn new(value: impl Into<String>, label: impl Into<String>) -> Choice {
        Choice { value: value.into(), label: label.into() }
    }
}

impl Field {
    fn new(key: impl Into<String>, kind: FieldKind, label: impl Into<String>) -> Field {
        Field {
            key: key.into(),
            kind,
            label: label.into(),
            hint: None,
            required: false,
            default: None,
            min: None,
            max: None,
            options: Vec::new(),
            format: TextFormat::Plain,
            multiline: false,
            kinds: Vec::new(),
            entry_types: Vec::new(),
            tags: Vec::new(),
            multiple: None,
            extensions: Vec::new(),
            max_mib: None,
            markdown: None,
            on_change: false,
        }
    }

    /// A text field, plain unless given a [`Field::format()`].
    pub fn text(key: impl Into<String>, label: impl Into<String>) -> Field {
        Field::new(key, FieldKind::Text, label)
    }

    /// A yes-or-no field, whose value is a bool.
    pub fn bool(key: impl Into<String>, label: impl Into<String>) -> Field {
        Field::new(key, FieldKind::Bool, label)
    }

    /// A whole number, from `min` to `max` where they are set.
    pub fn int(key: impl Into<String>, label: impl Into<String>, min: Option<i64>, max: Option<i64>) -> Field {
        Field { min, max, ..Field::new(key, FieldKind::Int, label) }
    }

    /// A choice of `options`, at least one. Its value is the chosen one's [Choice::value].
    pub fn choice(key: impl Into<String>, label: impl Into<String>, options: Vec<Choice>) -> Field {
        Field { options, ..Field::new(key, FieldKind::Choice, label) }
    }

    /// Scenes picked from the project's tree: a list, or one with [Field::single].
    pub fn scenes(key: impl Into<String>, label: impl Into<String>) -> Field {
        Field::new(key, FieldKind::Scenes, label)
    }

    /// An item of the project picked by name: one [EntityRef] or null, or a list with
    /// [`Field::multiple()`]. [`Field::kinds()`], [`Field::entry_types()`], and [`Field::tags()`] narrow what
    /// the picker offers. Hammer shows a default that is gone or does not match as empty.
    pub fn entity(key: impl Into<String>, label: impl Into<String>) -> Field {
        Field::new(key, FieldKind::Entity, label)
    }

    /// One file the user picks from their device: a [PickedFile], whose bytes [PickedFile::read] gets, or null
    /// until one is picked. It has no default. [`Field::extensions()`] and [`Field::max_mib()`] narrow what it
    /// takes. Hammer refuses a file too large or of another extension when it is picked, saying why under the
    /// field. It also refuses one too large to read on the device, about 16 MiB on a typical Android phone, so
    /// keep the default for a plugin meant for phones.
    ///
    /// Needs Hammer 4.1: an older one refuses to install a plugin whose manifest has a file field, and fails
    /// to show a page with one.
    pub fn file(key: impl Into<String>, label: impl Into<String>) -> Field {
        Field::new(key, FieldKind::File, label)
    }

    /// Markdown shown among the fields, such as a heading for those after it. It takes no input, so it has no
    /// value and no label.
    ///
    /// Needs Hammer 4.1: an older one refuses to install a plugin whose manifest has a markdown field, and
    /// fails to show a page with one.
    pub fn markdown(key: impl Into<String>, markdown: impl Into<String>) -> Field {
        Field { markdown: Some(markdown.into()), ..Field::new(key, FieldKind::Markdown, "") }
    }

    /// Calls the action when the user changes the value, with [Request::changed] set to the field's key, no
    /// button, the page's values as they stand, and its state. Only for a `bool`, `choice`, `scenes`, or
    /// `entity` field; Hammer refuses it on any other. A field of several picks calls once, when its picker
    /// closes.
    ///
    /// Hammer checks nothing first, and the page takes no edits until the reply. A page in reply takes this
    /// one's place starting from its own defaults, so pass back what was entered; a reply with no page, errors,
    /// or item to open leaves the page as it was. Needs Hammer 4.1; an older one ignores it.
    ///
    /// ```ignore
    /// let fields = vec![
    ///     Field::markdown("grammar", "### Grammar"),
    ///     Field::choice("pos", "Part of speech", parts).on_change(),
    /// ];
    /// ```
    pub fn on_change(mut self) -> Field {
        self.on_change = true;
        self
    }

    /// A line of help shown with the field.
    pub fn hint(mut self, hint: impl Into<String>) -> Field {
        self.hint = Some(hint.into());
        self
    }

    /// Makes the field one that must be filled in, as [`field@Field::required`] says for each kind.
    pub fn required(mut self) -> Field {
        self.required = true;
        self
    }

    /// The initial value, such as `"elvish"`, `8`, `true`, `vec![3, 4]`, or an [EntityRef] (a `Vec` of
    /// them for an entity with [`Field::multiple()`]). [`field@Field::default`] says what each kind has without
    /// one.
    pub fn default(mut self, value: impl Into<Value>) -> Field {
        self.default = Some(value.into());
        self
    }

    /// What edits a `text` field.
    pub fn format(mut self, format: TextFormat) -> Field {
        self.format = format;
        self
    }

    /// Makes a plain text field one of several lines.
    pub fn multiline(mut self) -> Field {
        self.multiline = true;
        self
    }

    /// Scenes as one scene, or null, instead of a list. On an entity, undoes [`Field::multiple()`].
    pub fn single(mut self) -> Field {
        self.multiple = (self.kind != FieldKind::Entity).then_some(false);
        self
    }

    /// An entity as a list of items instead of one. On scenes, undoes [Field::single]. A file field takes one
    /// file whatever it says.
    pub fn multiple(mut self) -> Field {
        self.multiple = (!matches!(self.kind, FieldKind::Scenes | FieldKind::File)).then_some(true);
        self
    }

    /// The kinds of item an entity picks: `scene`, `note`, `entry`, or `event`; all four when not set.
    pub fn kinds(mut self, kinds: &[&str]) -> Field {
        self.kinds = kinds.iter().map(|it| it.to_string()).collect();
        self
    }

    /// The types of entry an entity picks, with `entry` among its kinds: `person`, `place`, `thing`,
    /// `event`, or `idea`; any when not set.
    pub fn entry_types(mut self, types: &[&str]) -> Field {
        self.entry_types = types.iter().map(|it| it.to_string()).collect();
        self
    }

    /// Tags an entity's item needs one of; any item when not set.
    pub fn tags(mut self, tags: &[&str]) -> Field {
        self.tags = tags.iter().map(|it| it.to_string()).collect();
        self
    }

    /// The extensions a file may have, each 1 to 16 lowercase letters and digits, without the dot, such as
    /// `zip`; any file when not set.
    pub fn extensions(mut self, extensions: &[&str]) -> Field {
        self.extensions = extensions.iter().map(|it| it.to_string()).collect();
        self
    }

    /// The largest file taken, in MiB, from 1 to [FILE_MAX_MIB]; [FILE_DEFAULT_MIB] when not set.
    pub fn max_mib(mut self, mib: u32) -> Field {
        self.max_mib = Some(mib);
        self
    }
}

/// A file the user picked in a `file` field, without its bytes, which [PickedFile::read] gets. Read a field
/// as `Option<PickedFile>`, or as `PickedFile` when it is required and Hammer checks the fields before every
/// call that reads it. A change call, or one from a button that skips the checks, can still have null:
///
/// ```ignore
/// #[derive(Deserialize)]
/// struct Upload {
///     book: PickedFile,
/// }
///
/// let bytes = request.input::<Upload>()?.book.read()?;
/// ```
#[derive(Serialize, Deserialize, Clone, PartialEq, Eq, Debug)]
pub struct PickedFile {
    /// The field's key.
    pub key: String,
    /// The file's name, without its directory.
    pub name: String,
    /// What follows the last dot in the name, lowercase; `""` when it has none.
    pub extension: String,
    /// Its size in bytes, to check before reading it.
    pub size: u64,
}

impl PickedFile {
    /// A file as Hammer sends it, picked in the field `key`, its extension taken from `name`: for tests that
    /// fill a file field.
    pub fn new(key: impl Into<String>, name: impl Into<String>, size: u64) -> PickedFile {
        let name = name.into();
        let extension = name.rsplit_once('.').map(|(_, it)| it.to_lowercase()).unwrap_or_default();
        PickedFile { key: key.into(), name, extension, size }
    }

    /// The file's bytes, through Hammer's `action.file`. Only the action call given the file can read it, and
    /// any other gets NotFound: the next page, and a run restored with `keep`, start with file fields empty. So
    /// keep what later pages need in their state or the cache. Needs no permission.
    ///
    /// The bytes and what is made of them are in memory at once, so for large files raise the manifest's
    /// `[limits] memory` by about twice `max_mib`. Fails with Failed when the file doesn't fit in what Hammer
    /// can pass the plugin on this device.
    pub fn read(&self) -> crate::Result<Vec<u8>> {
        crate::call_bytes("action.file", &serde_json::json!({"key": self.key}))
    }
}

/// An item of the project, as an `entity` field's value or default. Read one field as `Option<EntityRef>` and
/// one with [`Field::multiple()`] as `Vec<EntityRef>`; `Open::new(&it.kind, Some(it.id))` goes to it.
///
/// ```ignore
/// #[derive(Deserialize)]
/// struct Picks {
///     who: Option<EntityRef>,
///     cast: Vec<EntityRef>,
/// }
///
/// let picks: Picks = request.input()?;
/// ```
#[derive(Serialize, Deserialize, Clone, PartialEq, Eq, Debug)]
pub struct EntityRef {
    /// `scene`, `note`, `entry`, or `event`.
    pub kind: String,
    /// The item's id.
    pub id: i64,
}

impl EntityRef {
    /// The item `id` of `kind`.
    pub fn new(kind: impl Into<String>, id: i64) -> EntityRef {
        EntityRef { kind: kind.into(), id }
    }
}

impl From<EntityRef> for Value {
    fn from(entity: EntityRef) -> Value {
        serde_json::json!({"kind": entity.kind, "id": entity.id})
    }
}

/// A button of a page. Pressing it calls the action again with its id as [Request::button].
#[derive(Serialize, Clone)]
pub struct Button {
    /// What [Request::button] is when it is pressed.
    pub id: String,
    /// What the button says.
    pub label: String,
    /// Whether it is the page's main button.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub primary: bool,
    /// Whether it sits under the markdown, for acting on something in it, instead of in the dialog's footer.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub inline: bool,
    /// Whether Hammer checks the page's fields before calling.
    #[serde(skip_serializing_if = "is_true")]
    pub validate: bool,
}

impl Button {
    /// A button in the footer, not the main one, that has Hammer check the fields first.
    pub fn new(id: impl Into<String>, label: impl Into<String>) -> Button {
        Button { id: id.into(), label: label.into(), primary: false, inline: false, validate: true }
    }

    /// Makes it the page's main button.
    pub fn primary(mut self) -> Button {
        self.primary = true;
        self
    }

    /// Puts it under the markdown instead of in the footer.
    pub fn inline(mut self) -> Button {
        self.inline = true;
        self
    }

    /// Calls the action without Hammer's checks of the fields, as Back or Cancel should.
    pub fn skip_checks(mut self) -> Button {
        self.validate = false;
        self
    }
}

/// An item for Hammer to go to. An id that does not exist fails.
#[derive(Serialize, Clone)]
pub struct Open {
    /// `project`, `scene`, `note`, `entry`, or `event`.
    pub place: String,
    /// The item's id; none for `project`.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub id: Option<i64>,
}

impl Open {
    /// The item `id` at `place`; none for `project`.
    pub fn new(place: impl Into<String>, id: Option<i64>) -> Open {
        Open { place: place.into(), id }
    }
}

fn is_true(value: &bool) -> bool {
    *value
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn replies_leave_out_what_is_unset() {
        assert_eq!(Reply::default().to_json().unwrap(), "{}");
        assert_eq!(Reply::message("Hi").to_json().unwrap(), r#"{"message":"Hi"}"#);
        assert_eq!(Reply::document("# Hi").to_json().unwrap(), r##"{"page":{"markdown":"# Hi"}}"##);
        assert_eq!(Reply::error("", "No").to_json().unwrap(), r#"{"errors":{"":"No"}}"#);
        let open = Reply { message: Some("Added".into()), ..Reply::open(Open::new("entry", Some(12))) };
        assert_eq!(open.to_json().unwrap(), r#"{"message":"Added","open":{"place":"entry","id":12}}"#);
    }

    #[test]
    fn an_empty_label_is_still_written_since_hammer_needs_one() {
        assert_eq!(serde_json::to_value(Field::text("q", "")).unwrap(), json!({"key": "q", "type": "text", "label": ""}));
    }

    #[test]
    fn markdown_fields_and_on_change_serialize_as_hammer_reads_them() {
        assert_eq!(
            serde_json::to_value(Field::markdown("intro", "## Grammar")).unwrap(),
            json!({"key": "intro", "type": "markdown", "label": "", "markdown": "## Grammar"})
        );
        assert_eq!(
            serde_json::to_value(Field::choice("pos", "POS", vec![Choice::new("noun", "Noun")]).on_change()).unwrap(),
            json!({"key": "pos", "type": "choice", "label": "POS", "options": [{"value": "noun", "label": "Noun"}], "on_change": true})
        );
    }

    #[test]
    fn a_page_has_its_fields_buttons_and_state() {
        #[derive(Serialize)]
        struct Step {
            step: u32,
        }
        let page = Page {
            title: Some("Who?".into()),
            fields: vec![
                Field::text("name", "Name").required(),
                Field::text("want", "Wants").format(TextFormat::RichExtended).hint("A line"),
                Field::text("notes", "Notes").multiline(),
                Field::choice("set", "Set", vec![Choice::new("quick", "Quick")]).default("quick"),
                Field::int("count", "Count", Some(1), None).default(8),
                Field::bool("all", "All"),
                Field::scenes("scene", "Scene").single(),
            ],
            buttons: vec![Button::new("back", "Back").skip_checks(), Button::new("next", "Next").primary().inline()],
            ..Page::default()
        }
        .with_state(&Step { step: 2 })
        .unwrap();
        assert_eq!(
            serde_json::to_value(Reply::page(page)).unwrap(),
            json!({"page": {
                "title": "Who?",
                "fields": [
                    {"key": "name", "type": "text", "label": "Name", "required": true},
                    {"key": "want", "type": "text", "label": "Wants", "hint": "A line", "format": "rich-extended"},
                    {"key": "notes", "type": "text", "label": "Notes", "multiline": true},
                    {"key": "set", "type": "choice", "label": "Set", "default": "quick",
                     "options": [{"value": "quick", "label": "Quick"}]},
                    {"key": "count", "type": "int", "label": "Count", "default": 8, "min": 1},
                    {"key": "all", "type": "bool", "label": "All"},
                    {"key": "scene", "type": "scenes", "label": "Scene", "multiple": false},
                ],
                "buttons": [
                    {"id": "back", "label": "Back", "validate": false},
                    {"id": "next", "label": "Next", "primary": true, "inline": true},
                ],
                "state": {"step": 2},
            }})
        );
    }

    #[test]
    fn a_request_carries_state() {
        #[derive(Deserialize)]
        struct Step {
            step: u32,
        }
        let request: Request = serde_json::from_value(json!({
            "action": "wave", "project": "Storm", "settings": {}, "locale": null,
            "context": {"place": "project", "id": null}, "input": {}, "button": "next",
            "changed": null, "state": {"step": 2}, "resumed": true,
        }))
        .unwrap();
        assert_eq!(request.state::<Step>().map(|it| it.step), Some(2));
        assert!(request.state::<String>().is_none());
        assert!(request.resumed);
        let first: Request = serde_json::from_value(json!({"action": "wave", "project": "Storm", "state": null})).unwrap();
        assert!(first.state.is_none() && !first.resumed && first.button.is_none());
    }

    #[test]
    fn an_entity_is_one_item_unless_multiple() {
        let mara = EntityRef::new("entry", 12);
        let fields = vec![
            Field::entity("who", "Who"),
            Field::entity("a", "First")
                .kinds(&["entry"])
                .entry_types(&["person"])
                .tags(&["pov"])
                .required()
                .default(mara.clone()),
            Field::entity("cast", "Cast").multiple().default(vec![mara.clone(), EntityRef::new("scene", 3)]),
            Field::entity("one", "One").multiple().single(),
            Field::scenes("scenes", "Scenes").single().multiple(),
        ];
        assert_eq!(
            serde_json::to_value(&fields).unwrap(),
            json!([
                {"key": "who", "type": "entity", "label": "Who"},
                {"key": "a", "type": "entity", "label": "First", "required": true,
                 "default": {"kind": "entry", "id": 12},
                 "kinds": ["entry"], "entry_types": ["person"], "tags": ["pov"]},
                {"key": "cast", "type": "entity", "label": "Cast",
                 "default": [{"kind": "entry", "id": 12}, {"kind": "scene", "id": 3}], "multiple": true},
                {"key": "one", "type": "entity", "label": "One"},
                {"key": "scenes", "type": "scenes", "label": "Scenes"},
            ])
        );
    }

    #[test]
    fn a_file_field_writes_its_extensions_and_size_cap() {
        let fields = vec![
            Field::file("any", "Any"),
            Field::file("book", "Book").hint("A zip").required().extensions(&["zip"]).max_mib(FILE_MAX_MIB).multiple(),
        ];
        assert_eq!(
            serde_json::to_value(&fields).unwrap(),
            json!([
                {"key": "any", "type": "file", "label": "Any"},
                {"key": "book", "type": "file", "label": "Book", "hint": "A zip", "required": true,
                 "extensions": ["zip"], "max_mib": 32},
            ])
        );
    }

    #[test]
    fn file_values_read_the_shared_cases() {
        let cases = include_str!("../../../tests/files.txt");
        for line in cases.lines().filter(|line| !line.is_empty() && !line.starts_with('#')) {
            let (value, expected) = line.split_once('\t').unwrap();
            let read = match serde_json::from_str::<Option<PickedFile>>(value) {
                Ok(None) => "none".to_string(),
                Ok(Some(file)) => {
                    let extension = if file.extension.is_empty() { "-" } else { &file.extension };
                    format!("{} {} {}", file.key, extension, file.size)
                }
                Err(_) => "invalid".to_string(),
            };
            assert_eq!(read, expected, "{line}");
        }
    }

    #[test]
    fn file_input_reads_as_a_picked_file() {
        #[derive(Deserialize)]
        struct Upload {
            book: Option<PickedFile>,
        }
        let request = |input: Value| -> Request {
            serde_json::from_value(json!({"action": "import", "project": "Storm", "input": input})).unwrap()
        };
        let upload: Upload =
            request(json!({"book": {"key": "book", "name": "Book One.zip", "extension": "zip", "size": 3}}))
                .input()
                .unwrap();
        assert_eq!(upload.book, Some(PickedFile::new("book", "Book One.zip", 3)));
        let none: Upload = request(json!({"book": null})).input().unwrap();
        assert!(none.book.is_none());
        assert_eq!(PickedFile::new("f", "README", 0).extension, "");
        assert_eq!(PickedFile::new("f", "notes.tar.GZ", 0).extension, "gz");
    }

    #[test]
    fn a_picked_file_reads_its_bytes_through_action_file() {
        use crate::host_tests::{kernel, message, request_parts};
        kernel::serve(|request| {
            let (json, body) = request_parts(request);
            assert_eq!(json, json!({"operation": "action.file", "input": {"key": "book"}}));
            assert_eq!(body, None);
            message(&json!({"output": {}}), Some(b"PK\x03\x00"))
        });
        assert_eq!(PickedFile::new("book", "Book.zip", 4).read().unwrap(), b"PK\x03\x00");

        kernel::serve(|_| message(&json!({"error": {"kind": "NotFound", "message": "No file book"}}), None));
        let error = PickedFile::new("book", "Book.zip", 4).read().unwrap_err();
        assert_eq!(error.to_string(), "NotFound: No file book");
        assert_eq!(kernel::live(), 0);
    }

    #[test]
    fn entity_input_reads_as_entity_refs() {
        #[derive(Deserialize)]
        struct Picks {
            who: Option<EntityRef>,
            #[serde(default)]
            cast: Vec<EntityRef>,
        }
        let request = |input: Value| -> Request {
            serde_json::from_value(json!({"action": "meet", "project": "Storm", "input": input})).unwrap()
        };
        let picked: Picks = request(json!({"who": {"kind": "entry", "id": 12}, "cast": [{"kind": "event", "id": 4}]}))
            .input()
            .unwrap();
        assert_eq!(picked.who, Some(EntityRef::new("entry", 12)));
        assert_eq!(picked.cast, vec![EntityRef::new("event", 4)]);
        let none: Picks = request(json!({"who": null, "cast": []})).input().unwrap();
        assert!(none.who.is_none() && none.cast.is_empty());
    }
}
