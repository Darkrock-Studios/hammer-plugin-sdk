package hammer

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

/** A request carrying the plugin's settings; every request type is one. */
interface WithSettings {
	/** Each declared setting's current value, by its key. [WithSettings.settings] reads them into a class. */
	val settings: JsonObject
}

/**
 * The settings read into a `T`, a `@Serializable` class with a property per setting. Unknown keys are
 * ignored, and a property with a default may be missing; [ActionRequest.input] and [ActionRequest.state]
 * read the same way.
 *
 * ```
 * @Serializable
 * class HelloSettings(val greeting: String)
 *
 * val greeting = request.settings<HelloSettings>().greeting
 * ```
 */
inline fun <reified T> WithSettings.settings(): T = json.decodeFromJsonElement(settings)

/** What the `export` export is given: one of the manifest's export formats, and the story. */
@Serializable
class ExportRequest(
	/** The manifest's `format` being exported. */
	val format: String,
	/** The project's name. */
	val projectName: String,
	/** The project's language tag, which Hammer always sends. */
	val language: String = "en",
	/**
	 * Whether the top-level groups of the scene tree are the chapters: the Export dialog's option, and
	 * `treatTopLevelAsChapters` on `project.export`.
	 */
	val topLevelAsChapters: Boolean = true,
	/** The story, chapter by chapter. */
	val chapters: List<Chapter> = emptyList(),
	override val settings: JsonObject = JsonObject(emptyMap()),
	/** The UI's BCP 47 tag, such as `fr-CA`, for replying in the user's language; null when unknown. */
	val locale: String? = null,
	/**
	 * For a format whose manifest entry sets `images = true`, each project image the story refers to
	 * whose file Hammer could read, sorted by id, and the cover with `cover = true`; empty otherwise.
	 */
	val images: List<Image> = emptyList(),
	/** The cover's id among [images], with `cover = true`; null when the project has none or it could not be read. */
	val coverImageId: Int? = null,
) : WithSettings {
	/**
	 * A chapter's scenes: as markdown in [scenes], or, for a format whose manifest entry sets
	 * `input = "prose"`, in [prose] as Hammer's parsed blocks, one list of blocks per scene.
	 *
	 * Markdown shows an image as `![image](hammer://image/<id>)`, which [findImageIds] and
	 * [parseImageReference] read. In prose, with `images = true`, a line holding only an image is a block
	 * `{"type": "image", "id": 5, "name": "Map"}`, which [proseImageId] reads, and [proseImageLayout] the
	 * layout the user gave it (`"width"` and `"align"`); without it, the image is a paragraph of its name.
	 * An image inside a line, or one whose file Hammer could not read, is its name as text, never a block.
	 */
	@Serializable
	class Chapter(
		/** The chapter's name. */
		val name: String,
		/** Each scene as markdown; empty with `input = "prose"`. */
		val scenes: List<String> = emptyList(),
		/** Each scene as its blocks, with `input = "prose"`; empty otherwise. */
		val prose: List<List<JsonElement>> = emptyList(),
	)

	/**
	 * A project image and its file: `image.get`'s [hammer.ops.ImageContent] with [mimeType] added.
	 *
	 * ```
	 * request.chapters.flatMap { it.prose }.flatten().forEach { block ->
	 * 	val image = proseImageId(block)?.let(request::image)
	 * 	if (image != null) addFile("images/${image.id}.${image.extension}", image.content)
	 * }
	 * ```
	 */
	@Serializable
	class Image(
		/** The image's id, as references and prose blocks name it. */
		val id: Int,
		/** The image's name. */
		val name: String,
		/** The file's extension, without the dot. */
		val extension: String,
		/** The file's media type; `application/octet-stream` when Hammer does not know [extension]. */
		val mimeType: String,
		/** The file as Hammer sent it, standard padded base64; `content` in the JSON. */
		@SerialName("content")
		val base64: String,
	) {
		/**
		 * The file's bytes, decoded from [base64] when first read, which throws [IllegalArgumentException]
		 * for text that is not base64.
		 */
		val content: ByteArray by lazy { Base64.decode(base64) }
	}

	/** The image [id] among [images], or null when it is not there. */
	fun image(id: Int): Image? = images.firstOrNull { it.id == id }

	/** The cover among [images], or null when there is none. */
	val cover: Image? get() = coverImageId?.let(::image)
}

/** The id of a prose `image` block, `{"type": "image", "id": 5, "name": "Map"}`; null for any other block. */
fun proseImageId(block: JsonElement): Int? {
	val fields = block as? JsonObject ?: return null
	val type = fields["type"] as? JsonPrimitive
	if (type == null || !type.isString || type.content != "image") return null
	return (fields["id"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
}

/**
 * The layout of a prose `image` block, `{"type": "image", "id": 5, "name": "Map", "width": 50, "align":
 * "left"}`: Hammer writes `width`, 1 to 100 percent of the text width, and `align`, `left` or `right`,
 * each only when the user set one, so either can be missing. A missing key, a value out of range, and
 * any other block give the default, 70% of the text width and centred.
 */
fun proseImageLayout(block: JsonElement): ImageLayout {
	val fields = block as? JsonObject ?: return ImageLayout()
	val type = fields["type"] as? JsonPrimitive
	if (type == null || !type.isString || type.content != "image") return ImageLayout()
	val width = (fields["width"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
	val align = (fields["align"] as? JsonPrimitive)?.takeIf { it.isString }?.content
	return ImageLayout(ImageLayout.width(width), align?.let(ImageAlign::fromKey))
}

/** What the `action` export is given: one of the manifest's `[[actions]]`, run from a screen of a project. */
@Serializable
class ActionRequest(
	/** The action's `name` in the manifest. */
	val action: String,
	/** The project's name, which operations take as their `project`. */
	val project: String,
	override val settings: JsonObject = JsonObject(emptyMap()),
	/**
	 * A value for each field of the page the user was on; on the first call, the action's
	 * `[[actions.field]]`s. [ActionRequest.input] reads it into a class.
	 */
	val input: JsonObject = JsonObject(emptyMap()),
	/** Where the action was run from. */
	val context: Context = Context(),
	/** The id of the button pressed; null on the first call, which opens the action or runs the manifest's fields. */
	val button: String? = null,
	/**
	 * The key of the [ActionReply.Field.onChange] field whose change made this call; null for any other.
	 * Needs Hammer 4.1.
	 */
	val changed: String? = null,
	/** The last page's [ActionReply.Page.state], as it was written; null on the first call. See [state]. */
	val state: JsonElement? = null,
	/**
	 * Set on the first call after Hammer restored a run the user had left, which it does for an action with
	 * `keep = true` in the manifest.
	 */
	val resumed: Boolean = false,
	/** The UI's BCP 47 tag, such as `fr-CA`, for replying in the user's language; null when unknown. */
	val locale: String? = null,
) : WithSettings {
	/**
	 * The screen it was run from, [place]: `project`, `scene`, `note`, `entry`, or `event`; and the [id] of
	 * the item shown there, null for `project`.
	 */
	@Serializable
	class Context(val place: String = "project", val id: Int? = null)
}

/**
 * The action's input read into a `T`, a `@Serializable` class with a property per field of the page, named
 * for its key: a `String` for text or choice, a `Boolean` for bool, an `Int` for int, a `List<Int>` for
 * scenes (`Int?` with `multiple = false`), an [EntityRef] or null for entity (`List<EntityRef>` with
 * `multiple = true`), and a [PickedFile] or null for file. A markdown field has no value, so no property.
 *
 * A required entity or file is null only in a change call, or one from a button with `validate = false`,
 * which Hammer makes without checking the fields.
 */
inline fun <reified T> ActionRequest.input(): T = json.decodeFromJsonElement(input)

/** The request's state read into a `T`, as [stateOf] wrote it: null when there is none, or it is not a `T`. */
inline fun <reified T> ActionRequest.state(): T? = decodeState(state)

@PublishedApi
internal inline fun <reified T> decodeState(state: JsonElement?): T? {
	if (state == null || state == JsonNull) return null
	return try {
		json.decodeFromJsonElement<T>(state)
	} catch (e: IllegalArgumentException) {
		null
	}
}

/**
 * [value] as JSON, for a page's [ActionReply.Page.state]; [ActionRequest.state] reads it back. A plugin
 * keeps nothing in memory between calls, so what the next call needs goes here.
 */
inline fun <reified T> stateOf(value: T): JsonElement = json.encodeToJsonElement(value)

/**
 * What the `action` export returns; every part is optional, and the default ends the action without a word.
 * A [page] is shown in the action's dialog, where pressing one of its buttons calls the action again with
 * the button's id, the page's values as [ActionRequest.input], and the page's state. A [message] is shown
 * briefly, whatever else the reply does. [errors] keep the user on the page they were on, with what they
 * entered and its state; [open] ends the action and goes to an item. A reply with none of [page], [errors],
 * or [open] ends the action or, after a change call ([ActionReply.Field.onChange]), leaves the page as it
 * was.
 */
@Serializable
class ActionReply(
	/** The page to show in place of the one showing. */
	val page: Page? = null,
	/** A line shown briefly. */
	val message: String? = null,
	/** Messages by field key, shown under each field; a key of `""`, or one that is no field's, is shown for the whole page. */
	val errors: Map<String, String> = emptyMap(),
	/** The item to end the action by going to. */
	val open: Open? = null,
) {
	/**
	 * What the dialog shows: [title], [markdown], the [fields] in order, and [buttons]. A page with
	 * markdown and no fields can be copied, and saved as a note when it has no buttons either.
	 */
	@Serializable
	class Page(
		val title: String? = null,
		val markdown: String? = null,
		val fields: List<Field> = emptyList(),
		val buttons: List<Button> = emptyList(),
		/**
		 * Handed back untouched as the next call's [ActionRequest.state], usually from [stateOf]. Hammer
		 * never reads it, and fails a call whose state is over 1 MiB as JSON.
		 */
		val state: JsonElement? = null,
	)

	/**
	 * A field of a page, made by [text], [bool], [int], [choice], [scenes], [entity], [file], or
	 * [markdown]. Its value comes back in the next call's input under [key]: a string for text and choice,
	 * a bool, an integer, for scenes a list of scene ids (one id or null when not [multiple]), for entity
	 * an [EntityRef] or null (a list of them when [multiple]), and for file a [PickedFile] or null;
	 * markdown has none. Hammer checks [required], an int's bounds, a choice's options, that an entity's
	 * picks exist and match its filters, and a file's size and extension before calling, unless the button
	 * pressed skips them or a change makes the call.
	 */
	@Serializable
	class Field private constructor(
		/** The key its value comes back under. */
		val key: String,
		/** `text`, `bool`, `int`, `choice`, `scenes`, `entity`, `file`, or `markdown`. */
		val type: String,
		// Null only for a markdown field, which has none; any other writes its label, even an empty one.
		@SerialName("label")
		private val labelKey: String? = null,
		/** More text shown with the field. */
		val hint: String? = null,
		/** For text, not blank; for scenes, not empty; for entity and file, a pick. */
		val required: Boolean = false,
		/**
		 * The initial value; null for the type's own: false, [min] or 0, the first option, "", or none. A
		 * file field has none.
		 */
		val default: JsonElement? = null,
		/** An int's least value. */
		val min: Int? = null,
		/** An int's greatest value. */
		val max: Int? = null,
		/** A choice's options. */
		val options: List<Option> = emptyList(),
		/** What edits a text field. */
		val format: TextFormat = TextFormat.Plain,
		/** Whether a plain text field takes several lines. */
		val multiline: Boolean = false,
		/** An entity's kinds of item: `scene`, `note`, `entry`, or `event`; all four when empty. */
		val kinds: List<String> = emptyList(),
		/**
		 * An entity's types of entry: `person`, `place`, `thing`, `event`, or `idea`; any when empty.
		 * `entry_types` in the JSON and the manifest.
		 */
		@SerialName("entry_types")
		val entryTypes: List<String> = emptyList(),
		/** An entity's tags: an item needs one of them; any item when empty. */
		val tags: List<String> = emptyList(),
		// Null for the type's own, which differ: scenes pick a list, an entity one item.
		@SerialName("multiple")
		private val multipleKey: Boolean? = null,
		/** A file's extensions, lowercase and without the dot, such as `zip`; any file when empty. */
		val extensions: List<String> = emptyList(),
		/**
		 * The largest file a file field takes, in MiB, from 1 to [FILE_MAX_MIB]; null for
		 * [FILE_DEFAULT_MIB]. `max_mib` in the JSON and the manifest.
		 */
		@SerialName("max_mib")
		val maxMib: Int? = null,
		/** A markdown field's text. */
		val markdown: String? = null,
		/**
		 * Calls the action when the user changes the value, with [ActionRequest.changed] set to the field's
		 * [key], no button, the page's values as they stand, and its state. Only for a bool, choice,
		 * scenes, or entity field; Hammer refuses it on any other. A field of several picks calls once,
		 * when its picker closes. Hammer checks nothing first, and the page takes no edits until the reply.
		 * A page in reply takes this one's place starting from its own defaults, so pass back what was
		 * entered; one replacing the first page keeps its Run button. A reply with no page, errors, or item
		 * to open leaves the page as it was. `on_change` in the JSON and the manifest. Needs Hammer 4.1; an
		 * older one ignores it.
		 *
		 * ```
		 * // Asks for a gender only for a noun.
		 * val pos = request.input["pos"]?.jsonPrimitive?.content
		 * val gender = request.input["gender"]?.jsonPrimitive?.content
		 * Page(
		 * 	fields = listOfNotNull(
		 * 		Field.choice("pos", "Part of speech", parts, default = pos, onChange = true),
		 * 		Field.choice("gender", "Gender", genders, default = gender).takeIf { pos == "noun" },
		 * 	),
		 * )
		 * ```
		 */
		@SerialName("on_change")
		val onChange: Boolean = false,
	) {
		/** The text shown with the field; empty for a markdown field. */
		val label: String get() = labelKey.orEmpty()
		internal val hasLabel: Boolean get() = labelKey != null

		/** Whether the value is a list: by default for scenes, not for an entity. */
		val multiple: Boolean get() = multipleKey ?: (type == "scenes")

		/** One of a choice's options: [value] is what comes back in the input, [label] what is shown. */
		@Serializable
		class Option(val value: String, val label: String)

		companion object {
			/** The largest file a file field takes, in MiB, when it does not say. */
			const val FILE_DEFAULT_MIB = 8

			/** The most a file field's [maxMib] may be. */
			const val FILE_MAX_MIB = 32

			/**
			 * Text, edited as [format] says; [multiline] is for plain text. The value is markdown for the
			 * rich formats.
			 */
			fun text(
				key: String,
				label: String,
				hint: String? = null,
				required: Boolean = false,
				default: String? = null,
				format: TextFormat = TextFormat.Plain,
				multiline: Boolean = false,
			) = Field(key, "text", label, hint, required, default?.let(::JsonPrimitive), format = format, multiline = multiline)

			/** A checkbox: true or false. */
			fun bool(key: String, label: String, hint: String? = null, default: Boolean? = null, onChange: Boolean = false) =
				Field(key, "bool", label, hint, default = default?.let(::JsonPrimitive), onChange = onChange)

			/** A whole number, within [min] and [max] when they are given. */
			fun int(key: String, label: String, hint: String? = null, default: Int? = null, min: Int? = null, max: Int? = null) =
				Field(key, "int", label, hint, default = default?.let(::JsonPrimitive), min = min, max = max)

			/**
			 * A choice of [options], at least one; [default] is an option's value, and so is the field's
			 * value.
			 */
			fun choice(key: String, label: String, options: List<Option>, hint: String? = null, default: String? = null, onChange: Boolean = false) =
				Field(key, "choice", label, hint, default = default?.let(::JsonPrimitive), options = options, onChange = onChange)

			/**
			 * Markdown shown among the fields, such as a heading over a group of them; [markdown] must not
			 * be blank. It has no label and takes no input, so [key] is not in the next call's input, and
			 * an error under it is shown for the whole page. Needs Hammer 4.1: an older one refuses to
			 * install a plugin whose manifest has a markdown field, and fails a reply with one.
			 */
			fun markdown(key: String, markdown: String) = Field(key, "markdown", markdown = markdown)

			/**
			 * Scenes picked from the project's tree: a list of ids, or with [multiple] false, one id or
			 * null. [default] is the ids picked at first; when not [multiple], more than one leaves none
			 * picked.
			 */
			fun scenes(
				key: String,
				label: String,
				hint: String? = null,
				required: Boolean = false,
				multiple: Boolean = true,
				default: List<Int>? = null,
				onChange: Boolean = false,
			): Field {
				val initial = default?.let { ids ->
					if (multiple) JsonArray(ids.map(::JsonPrimitive)) else ids.singleOrNull()?.let(::JsonPrimitive) ?: JsonNull
				}
				return Field(key, "scenes", label, hint, required, initial, multipleKey = false.takeUnless { multiple }, onChange = onChange)
			}

			/**
			 * An item of the project picked by name: one [EntityRef] or null, or with [multiple] a list.
			 * The picker offers [kinds] of item (`scene`, `note`, `entry`, `event`; all four when empty);
			 * of entries, those of [entryTypes] (`person`, `place`, `thing`, `event`, `idea`; any when
			 * empty), which Hammer refuses when [kinds] leaves out `entry`; and with [tags], only items
			 * tagged with one of them. [default] is picked at first; Hammer shows a default that is gone or
			 * does not match as empty.
			 *
			 * ```
			 * Field.entity("who", "Character", kinds = listOf("entry"), entryTypes = listOf("person"), default = here)
			 * ```
			 */
			fun entity(
				key: String,
				label: String,
				hint: String? = null,
				required: Boolean = false,
				kinds: List<String> = emptyList(),
				entryTypes: List<String> = emptyList(),
				tags: List<String> = emptyList(),
				multiple: Boolean = false,
				default: EntityRef? = null,
				onChange: Boolean = false,
			): Field {
				val initial = default?.let { if (multiple) entityJson(listOf(it)) else entityJson(it) }
				return Field(
					key, "entity", label, hint, required, initial,
					kinds = kinds, entryTypes = entryTypes, tags = tags, multipleKey = true.takeIf { multiple }, onChange = onChange,
				)
			}

			/**
			 * An [entity] field starting with the items in [default]: a list, or with [multiple] false, one
			 * item. Throws [IllegalArgumentException] for more than one [default] when not [multiple].
			 */
			fun entity(
				key: String,
				label: String,
				hint: String? = null,
				required: Boolean = false,
				kinds: List<String> = emptyList(),
				entryTypes: List<String> = emptyList(),
				tags: List<String> = emptyList(),
				multiple: Boolean = true,
				default: List<EntityRef>,
				onChange: Boolean = false,
			): Field {
				require(multiple || default.size <= 1) { "A field of one item starts with one at most, not ${default.size}" }
				if (!multiple) return entity(key, label, hint, required, kinds, entryTypes, tags, default = default.singleOrNull(), onChange = onChange)
				return Field(
					key, "entity", label, hint, required, entityJson(default),
					kinds = kinds, entryTypes = entryTypes, tags = tags, multipleKey = true, onChange = onChange,
				)
			}

			/**
			 * One file the user picks from their device: a [PickedFile], or null until one is picked. The
			 * bytes are not in the value; [PickedFile.read] gets them. The picker offers files with one of
			 * [extensions], each 1 to 16 lowercase letters and digits without the dot; any file when empty.
			 * [maxMib] is the largest it takes, from 1 to [FILE_MAX_MIB]; [FILE_DEFAULT_MIB] when null.
			 *
			 * Hammer refuses a file too large or of another extension when it is picked, saying why under
			 * the field. It also refuses one too large to read on the device, about 16 MiB on a typical
			 * Android phone, so keep the default for a plugin meant for phones. Needs Hammer 4.1: an older
			 * one refuses to install a plugin whose manifest has a file field, and fails to show a page
			 * with one.
			 *
			 * ```
			 * Field.file("file", "File", required = true, extensions = listOf("txt", "md"), maxMib = 1)
			 * ```
			 */
			fun file(
				key: String,
				label: String,
				hint: String? = null,
				required: Boolean = false,
				extensions: List<String> = emptyList(),
				maxMib: Int? = null,
			) = Field(key, "file", label, hint, required, extensions = extensions, maxMib = maxMib)

			private fun entityJson(ref: EntityRef): JsonElement = json.encodeToJsonElement(EntityRef.serializer(), ref)

			private fun entityJson(refs: List<EntityRef>): JsonElement = JsonArray(refs.map(::entityJson))
		}
	}

	/**
	 * A button of a page, showing [label]: pressing it calls the action again with [id] as
	 * [ActionRequest.button]. [primary] marks the main one to press. It sits in the dialog's footer, or
	 * when [inline] under the markdown, for acting on something in it. With [validate] false, Hammer calls
	 * without checking the fields, as it should for Back or Cancel.
	 */
	@Serializable
	class Button(
		val id: String,
		val label: String,
		val primary: Boolean = false,
		val inline: Boolean = false,
		val validate: Boolean = true,
	)

	/**
	 * An item for Hammer to go to: [place] is `project`, `scene`, `note`, `entry`, or `event`, and [id] the
	 * item's (null for `project`). An id that does not exist fails.
	 *
	 * ```
	 * ActionReply(message = "Added $name", open = ActionReply.Open("entry", entry.id))
	 * ```
	 */
	@Serializable
	class Open(val place: String, val id: Int? = null)

	/** What the `action` export returns for this reply, without the parts left unset. `action` calls it. */
	fun toJson(): String = json.encodeToString(serializer(), this)

	companion object {
		/** Ends the action, showing [message] briefly. */
		fun message(message: String) = ActionReply(message = message)

		/**
		 * Shows [markdown] alone, under [title] when given: a report the user can copy or save as a note.
		 * Escape names and other plain text in it with [markdownText].
		 */
		fun document(markdown: String, title: String? = null) = ActionReply(Page(title = title, markdown = markdown))
	}
}

/**
 * An item of the project, as an entity field's value: [kind] is `scene`, `note`, `entry`, or `event`, and
 * [id] the item's. A plugin's input class reads one field as `EntityRef?` and one with `multiple` as
 * `List<EntityRef>`; `ActionReply.Open(ref.kind, ref.id)` goes to it.
 */
@Serializable
data class EntityRef(val kind: String, val id: Int)

/**
 * A file the user picked in a file field: [key] the field's, [name] without its directory, [extension]
 * lowercase and without the dot (`""` when it has none), and [size] in bytes. A plugin's input class reads
 * a file field as `PickedFile?`, or as `PickedFile` when it is required and Hammer checks the fields before
 * every call that reads it (see [input]); a value without all four keys, or with one of the wrong type,
 * fails to decode. [read] gets its bytes.
 *
 * Only the action call given the file can read it: the next page, and a run restored with `keep`, start
 * with file fields empty, so keep what later calls need in the page's state or the cache.
 *
 * ```
 * @Serializable
 * class ReadInput(val file: PickedFile)
 *
 * val file = request.input<ReadInput>().file
 * val words = file.read().decodeToString().words().size
 * ```
 */
@Serializable(with = PickedFile.Serializer::class)
class PickedFile(val key: String, val name: String, val extension: String, val size: Long) {
	/**
	 * The file's bytes, which Hammer sends raw through `action.file`; needs no permission. Throws
	 * [OperationException]: of kind `NotFound` outside the action call whose input held this file, and
	 * `Failed` when the file is too large for the device.
	 *
	 * The bytes and what is made of them are in memory at once, so check [size] first. They are in
	 * Kotlin/Wasm's own heap, which the manifest's `[limits] memory` does not raise: Hammer caps it at 1
	 * GiB, or half of its own heap when that is less.
	 */
	fun read(): ByteArray = callBytes("action.file", buildJsonObject { put("key", key) })

	// Hammer sends all four keys; a value without them, or of other types, is not a picked file.
	internal object Serializer : KSerializer<PickedFile> {
		override val descriptor = buildClassSerialDescriptor("hammer.PickedFile") {
			element<String>("key")
			element<String>("name")
			element<String>("extension")
			element<Long>("size")
		}

		override fun serialize(encoder: Encoder, value: PickedFile) {
			val json = encoder as? JsonEncoder ?: throw SerializationException("A picked file is JSON")
			json.encodeJsonElement(
				buildJsonObject {
					put("key", value.key)
					put("name", value.name)
					put("extension", value.extension)
					put("size", value.size)
				},
			)
		}

		override fun deserialize(decoder: Decoder): PickedFile {
			val element = (decoder as? JsonDecoder ?: throw SerializationException("A picked file is JSON")).decodeJsonElement()
			val fields = element as? JsonObject
			fun text(key: String) = (fields?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
			val size = (fields?.get("size") as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toLongOrNull()
			val key = text("key")
			val name = text("name")
			val extension = text("extension")
			if (key == null || name == null || extension == null || size == null || size < 0) {
				throw SerializationException("Not a picked file: $element")
			}
			return PickedFile(key, name, extension, size)
		}
	}
}

/** What edits a text field: an ordinary text field, or the scene editor, whose value is markdown. */
@Serializable
enum class TextFormat {
	/** An ordinary text field; `plain` in the manifest. */
	@SerialName("plain")
	Plain,

	/** The scene editor with its format bar; `rich` in the manifest. */
	@SerialName("rich")
	Rich,

	/**
	 * The scene editor with the extended format bar: highlight, task lists, and tables; `rich-extended` in
	 * the manifest.
	 */
	@SerialName("rich-extended")
	RichExtended,
}

/** What the `diagnose` export is given: paragraphs of plain text to check for one of the manifest's `[[diagnostics]]`. */
@Serializable
class DiagnoseRequest(
	/** The entry's `name` in the manifest. */
	val diagnostics: String,
	/** The paragraphs to check, which a [Diagnostic] names by index. */
	val paragraphs: List<String>,
	/** The project's BCP 47 tag, or null when it has none. */
	val language: String? = null,
	override val settings: JsonObject = JsonObject(emptyMap()),
	/** The UI's BCP 47 tag, such as `fr-CA`, for replying in the user's language; null when unknown. */
	val locale: String? = null,
	/** The name of the project the text belongs to, for operations such as `entry.list`. */
	val project: String = "",
) : WithSettings

/**
 * An issue in paragraph [paragraph] from [start] to [end], indexes into that paragraph's String, as a
 * [Word]'s `start` and `end` and a LanguageTool [match][hammer.languagetool.Match]'s `offset` and `end`
 * are. The kit turns them into the UTF-8 offsets Hammer reads. [message] says what is wrong, [fixes] are
 * what could replace it, and [severity] is how it is underlined.
 */
class Diagnostic(
	val paragraph: Int,
	val start: Int,
	val end: Int,
	val message: String,
	val fixes: List<Fix> = emptyList(),
	val severity: Severity = Severity.Error,
)

/** How Hammer underlines a [Diagnostic]. */
enum class Severity {
	/** A mistake: a wavy underline. */
	Error,

	/** Something the user may want to change: a quieter, dotted underline. */
	Suggestion,
}

/**
 * Text to put in place of a [Diagnostic]'s range. The user sees [label] instead of [replacement] when there
 * is one: give it where the text alone would not say what it does, and always for an empty [replacement].
 */
class Fix(val replacement: String, val label: String? = null)

/** What the `command` export is given: a line of standard input to one of the manifest's `[[commands]]`. */
@Serializable
class CommandRequest(
	/** The command's `name` in the manifest. */
	val command: String,
	/** The arguments after the name in `hammer <name> [args]`. */
	val args: List<String> = emptyList(),
	/** One line of standard input, without its line break. */
	val line: String,
	/** The settings, which Hammer reads again for each line. */
	override val settings: JsonObject = JsonObject(emptyMap()),
	/** The UI's BCP 47 tag, such as `fr-CA`, for replying in the user's language; null when unknown. */
	val locale: String? = null,
) : WithSettings
