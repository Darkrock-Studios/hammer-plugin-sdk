package hammer

import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import net.peanuuutz.tomlkt.Toml
import net.peanuuutz.tomlkt.TomlArray
import net.peanuuutz.tomlkt.TomlElement
import net.peanuuutz.tomlkt.TomlLiteral
import net.peanuuutz.tomlkt.TomlNull
import net.peanuuutz.tomlkt.TomlTable

/**
 * Runs an action's handler in a JVM test as Hammer runs it. [handle] is the function the `action` export
 * calls, such as `::wave`, and [action] the action's name in the manifest; [project], [settings],
 * [context], and [locale] go in each request. [open] shows the manifest's `[[actions.field]]`s, read from
 * the plugin's `manifest.toml` unless [fields] are given, or calls at once when there are none. [fill] sets
 * a field, [run] presses Run on the manifest's page, and [press] presses a page's button.
 *
 * ```
 * val wave = ActionDriver("wave", ::wave, project = "Storm").open()
 * wave.fill("name", "Mara").press("next")
 * assertEquals("Mara", wave.state<Wave>()?.name)
 * wave.fill("times", 2).press("wave")
 * assertEquals(listOf("Mara waved 2 times"), wave.messages)
 * ```
 *
 * Before calling, Hammer's own checks run (required, an int's bounds, a choice's options, an entity's
 * kinds, a file's size and extension) unless the button has `validate = false` or a change makes the call;
 * what they find is in [errors], and the handler is not called. With no project to look in, it cannot check
 * that an entity's picks exist, or their entry types and tags, so a test fills in what the user could pick.
 *
 * Each call carries the page's values and its state, and its reply is applied as Hammer would: errors keep
 * the page, its values, and its state; a page replaces the one showing; `open` ends the action; and a reply
 * with none of these ends it too or, after a change call ([ActionReply.Field.onChange]), leaves the page as
 * it was. A page replacing the manifest's after a change call keeps its Run. Errors from
 * a call made with no page showing end the action too, their messages joining [messages].
 *
 * During each call the driver answers `action.file` with the files filled in, so [PickedFile.read] works,
 * and passes every other operation on to [host].
 *
 * A reply Hammer would refuse throws [IllegalStateException]:
 *
 * - a field of an unknown type, or with no label unless it is markdown
 * - `onChange` on a field that is not a bool, choice, scenes, or entity
 * - a markdown field with blank markdown
 * - a choice with no options
 * - an entity field with an unknown kind or entry type, entry types without `entry` among its kinds, or a
 *   default that is not an item (a list of them with `multiple`)
 * - a file field with an extension that is not 1 to 16 lowercase letters and digits, a `maxMib` outside 1
 *   to 32, a default, or `multiple`
 * - state over 1 MiB
 * - an `open` to an unknown place
 */
class ActionDriver(
	private val action: String,
	private val handle: (ActionRequest) -> ActionReply?,
	private val project: String = "Project",
	private val settings: JsonObject = JsonObject(emptyMap()),
	private val context: ActionRequest.Context = ActionRequest.Context(),
	private val locale: String? = null,
	private val fields: List<ActionReply.Field> = manifestFields(action),
) {
	/** The page showing, or null before [open] and once the action has ended. */
	var page: ActionReply.Page? = null
		private set

	private val _values = mutableMapOf<String, JsonElement>()

	/**
	 * The page's values by field key, as the next call's input carries them. A new page's start at each
	 * field's default, or its type's empty value; a markdown field has none.
	 */
	val values: Map<String, JsonElement> get() = _values

	/**
	 * Messages shown under the page's fields by key, or for the whole page under `""`: Hammer's checks' or
	 * the plugin's. A plugin's errors for keys that are no field's are joined under `""`, as Hammer shows them.
	 */
	var errors: Map<String, String> = emptyMap()
		private set

	private val _messages = mutableListOf<String>()

	/** Every reply's message, in order, across every run. */
	val messages: List<String> get() = _messages

	/** What the action ended by opening, if it did. */
	var opened: ActionReply.Open? = null
		private set

	/** Whether the action has ended. */
	var ended = false
		private set

	private val _requests = mutableListOf<ActionRequest>()

	/** Every request the handler was called with, in order, across every run. */
	val requests: List<ActionRequest> get() = _requests

	// The bytes of the files picked in the page's file fields, by key.
	private val files = mutableMapOf<String, ByteArray>()

	private var onManifestPage = false
	private var resumed = false

	/**
	 * Opens the action, as from its menu item: a fresh run, whatever came before. Throws
	 * [IllegalStateException] when Hammer would refuse the manifest's fields.
	 */
	fun open(): ActionDriver {
		page = null
		_values.clear()
		files.clear()
		errors = emptyMap()
		opened = null
		ended = false
		resumed = false
		refuse(fields)?.let { error("Hammer would refuse the manifest's fields: $it") }
		onManifestPage = fields.isNotEmpty()
		if (onManifestPage) show(ActionReply.Page(fields = fields)) else call(null)
		return this
	}

	/** Sets a text field to this text, or a choice to the option with this value. */
	fun fill(key: String, value: String) = fill(key, JsonPrimitive(value))

	/** Sets a bool field. */
	fun fill(key: String, value: Boolean) = fill(key, JsonPrimitive(value))

	/** Sets an int field, or a scenes field of one scene to this id. */
	fun fill(key: String, value: Int) = fill(key, JsonPrimitive(value))

	/** Sets a scenes field to these scene ids. */
	fun fill(key: String, value: List<Int>) = fill(key, JsonArray(value.map(::JsonPrimitive)))

	/** Sets an entity field to this pick, or none. */
	fun fill(key: String, value: EntityRef?) = fill(key, json.encodeToJsonElement(value))

	/** Sets an entity field of several items to these picks. */
	@JvmName("fillEntities")
	fun fill(key: String, value: List<EntityRef>) = fill(key, json.encodeToJsonElement(value))

	/**
	 * Sets a file field to a file named [fileName] holding [content], as if the user picked it: its value
	 * is the [PickedFile] Hammer would send, whose [PickedFile.read] returns [content].
	 * `fill(key, JsonNull)` clears it. Throws [IllegalArgumentException] for a field that is not a file
	 * field.
	 *
	 * ```
	 * val read = ActionDriver("read", ::readFile).open()
	 * read.fill("file", "Notes.md", "Rain fell.".encodeToByteArray()).run()
	 * ```
	 */
	fun fill(key: String, fileName: String, content: ByteArray): ActionDriver {
		val type = showing().fields.find { it.key == key }?.type
		require(type == null || type == "file") { "Field $key is $type, not file" }
		val file = PickedFile(key, fileName, extensionOf(fileName), content.size.toLong())
		fill(key, json.encodeToJsonElement(file))
		files[key] = content.copyOf()
		return this
	}

	/**
	 * Sets a field's value, as every other `fill` does through this one; on an [ActionReply.Field.onChange]
	 * field, a new value calls the action as Hammer does. Throws [IllegalStateException] when no page is
	 * showing, and [IllegalArgumentException] when the page has no field [key], or it is a markdown field.
	 */
	fun fill(key: String, value: JsonElement): ActionDriver {
		val page = showing()
		val field = page.fields.find { it.key == key }
			?: throw IllegalArgumentException("No field $key on the page; it has ${page.fields.map { it.key }}")
		require(field.type != "markdown") { "Field $key is markdown, which takes no value" }
		val changed = field.onChange && _values[key] != value
		_values[key] = value
		files.remove(key)
		if (changed) call(null, changed = key)
		return this
	}

	/**
	 * Presses Run on the manifest's page, calling the action with no button. Throws [IllegalStateException]
	 * on any other page, which [press] is for.
	 */
	fun run(): ActionDriver {
		showing()
		check(onManifestPage) { "Run is only on the manifest's page; press one of this page's buttons" }
		submit(null, validate = true)
		return this
	}

	/**
	 * Presses the page's button [id], calling the action once Hammer's checks pass, or without them when
	 * the button has `validate = false`. Throws [IllegalStateException] when the page has no such button.
	 */
	fun press(id: String): ActionDriver {
		val page = showing()
		val button = page.buttons.find { it.id == id }
			?: error("No button $id on the page; it has ${page.buttons.map { it.id }}")
		submit(id, button.validate)
		return this
	}

	/**
	 * Closes the dialog and opens the action again from the same place, as Hammer does with an action that
	 * keeps its runs: the page and its values come back, but for file fields, which Hammer does not keep,
	 * and the next call carries `resumed`.
	 */
	fun resume(): ActionDriver {
		showing().fields.filter { it.type == "file" }.forEach { _values[it.key] = JsonNull }
		files.clear()
		errors = emptyMap()
		resumed = true
		return this
	}

	/** The page's state read into a `T`, as [ActionRequest.state] reads it. */
	inline fun <reified T> state(): T? = decodeState(page?.state)

	private fun showing(): ActionReply.Page = page ?: error(if (ended) "The action has ended" else "The action is not open")

	private fun submit(button: String?, validate: Boolean) {
		if (validate) {
			val problems = showing().fields.mapNotNull { field -> problem(field)?.let { field.key to it } }.toMap()
			if (problems.isNotEmpty()) {
				errors = problems
				return
			}
		}
		call(button)
	}

	private fun call(button: String?, changed: String? = null) {
		val from = page
		val request = ActionRequest(
			action, project, settings, JsonObject(_values.toMap()), context, button,
			changed = changed, state = from?.state, resumed = resumed, locale = locale,
		)
		resumed = false
		_requests += request
		val outer = host
		host = ActionFileHost(outer, files.toMap())
		val handled = try {
			handle(request)
		} finally {
			host = outer
		}
		// Through JSON and back, so the driver sees what Hammer would.
		val reply = json.decodeFromString(ActionReply.serializer(), (handled ?: ActionReply()).toJson())
		refuse(reply)?.let { throw IllegalStateException("Hammer would fail this call: $it") }
		reply.message?.let { _messages += it }
		errors = emptyMap()
		when {
			reply.errors.isNotEmpty() && from != null -> errors = pageErrors(from, reply.errors)
			reply.errors.isNotEmpty() -> {
				_messages += reply.errors.values.filter { it.isNotBlank() }
				end(null)
			}
			reply.open != null -> end(reply.open)
			reply.page != null -> {
				// A page replacing the manifest's on a change keeps its Run.
				onManifestPage = changed != null && onManifestPage
				show(reply.page)
			}
			changed != null -> Unit
			else -> end(null)
		}
	}

	private fun show(page: ActionReply.Page) {
		this.page = page
		_values.clear()
		files.clear()
		page.fields.filter { it.type != "markdown" }
			.forEach { _values[it.key] = it.default?.let { default -> initialValue(it, default) } ?: emptyValue(it) }
	}

	private fun end(open: ActionReply.Open?) {
		page = null
		_values.clear()
		files.clear()
		opened = open
		ended = true
	}

	/** Hammer's check of one field's value before a call: what is wrong, or null. */
	private fun problem(field: ActionReply.Field): String? {
		val value = _values[field.key]
		val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
		return when (field.type) {
			"text" -> "Required".takeIf { field.required && text.isNullOrBlank() }
			"scenes" -> "Required".takeIf { field.required && (value == null || value == JsonNull || (value as? JsonArray)?.isEmpty() == true) }
			"int" -> {
				val number = (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
				when {
					number == null -> "Not a number"
					field.min != null && number < field.min -> "At least ${field.min}"
					field.max != null && number > field.max -> "At most ${field.max}"
					else -> null
				}
			}
			"choice" -> "Not one of the options".takeIf { field.options.none { it.value == text } }
			"entity" -> {
				val picks = entityPicks(field, value)
				when {
					picks == null -> "Not an item"
					field.required && picks.isEmpty() -> "Required"
					picks.any { !allows(field, it) } -> "Not one of its kinds"
					else -> null
				}
			}
			"file" -> {
				val file = if (value == null || value == JsonNull) null else pickedFile(field, value) ?: return "Not a file"
				val maxBytes = (field.maxMib ?: ActionReply.Field.FILE_DEFAULT_MIB).toLong() * MIB
				when {
					file == null -> "Required".takeIf { field.required }
					file.size > maxBytes -> "Larger than ${field.maxMib ?: ActionReply.Field.FILE_DEFAULT_MIB} MiB"
					field.extensions.isNotEmpty() && file.extension !in field.extensions -> "Not one of its extensions"
					else -> null
				}
			}
			else -> null
		}
	}

	/**
	 * A file field's value, when it is one Hammer would send: under its own key, its extension its name's,
	 * and its size that of the bytes picked.
	 */
	private fun pickedFile(field: ActionReply.Field, value: JsonElement): PickedFile? {
		val file = try {
			json.decodeFromJsonElement(PickedFile.serializer(), value)
		} catch (e: IllegalArgumentException) {
			return null
		}
		val bytes = files[field.key] ?: return null
		return file.takeIf { it.key == field.key && it.extension == extensionOf(it.name) && it.size == bytes.size.toLong() }
	}

	companion object {
		private const val STATE_MAX = 1024 * 1024
		private const val MIB = 1024L * 1024
		private val PLACES = setOf("project", "scene", "note", "entry", "event")
		private val TYPES = setOf("text", "bool", "int", "choice", "scenes", "entity", "file", "markdown")
		private val CHANGE_TYPES = setOf("bool", "choice", "scenes", "entity")
		private val EXTENSION = Regex("[a-z0-9]{1,16}")
		private val KINDS = setOf("scene", "note", "entry", "event")
		private val ENTRY_TYPES = setOf("person", "place", "thing", "event", "idea")

		/**
		 * The `[[actions.field]]`s of [action] in [manifest], by default the plugin's own, since Gradle
		 * runs tests in the project's directory. None when there is no such file; throws
		 * [IllegalStateException] when it has no such action.
		 *
		 * ```
		 * assertTrue(ActionDriver.manifestFields("meet").isEmpty())
		 * ```
		 */
		fun manifestFields(action: String, manifest: File = File("manifest.toml")): List<ActionReply.Field> {
			if (!manifest.isFile) return emptyList()
			val actions = Toml.parseToTomlTable(manifest.readText())["actions"] as? TomlArray
			val entry = actions?.filterIsInstance<TomlTable>()?.find { (it["name"] as? TomlLiteral)?.content == action }
				?: error("$manifest has no action $action")
			return (entry["field"] as? TomlArray)?.map { json.decodeFromJsonElement<ActionReply.Field>(it.toJson()) }.orEmpty()
		}

		private fun TomlElement.toJson(): JsonElement = when (this) {
			is TomlTable -> JsonObject(content.mapValues { it.value.toJson() })
			is TomlArray -> JsonArray(content.map { it.toJson() })
			is TomlLiteral -> when (type) {
				TomlLiteral.Type.Boolean -> JsonPrimitive(content.toBoolean())
				TomlLiteral.Type.Integer -> JsonPrimitive(content.toLong())
				TomlLiteral.Type.Float -> JsonPrimitive(content.toDouble())
				else -> JsonPrimitive(content)
			}
			TomlNull -> JsonNull
		}

		private fun pageErrors(page: ActionReply.Page, errors: Map<String, String>): Map<String, String> {
			val keys = page.fields.filter { it.type != "markdown" }.mapTo(HashSet()) { it.key }
			val (onFields, onPage) = errors.entries.partition { it.key.isNotEmpty() && it.key in keys }
			val whole = onPage.map { it.value }.filter { it.isNotBlank() }.joinToString("\n")
			return onFields.associate { it.key to it.value } + listOfNotNull(whole.takeIf { it.isNotEmpty() }?.let { "" to it })
		}

		private fun emptyValue(field: ActionReply.Field): JsonElement = when (field.type) {
			"bool" -> JsonPrimitive(false)
			"int" -> JsonPrimitive(field.min ?: 0)
			"choice" -> JsonPrimitive(field.options.first().value)
			"scenes", "entity" -> if (field.multiple) JsonArray(emptyList()) else JsonNull
			"file" -> JsonNull
			else -> JsonPrimitive("")
		}

		// Hammer shows an entity's default without the picks it does not allow.
		private fun initialValue(field: ActionReply.Field, default: JsonElement): JsonElement {
			if (field.type != "entity") return default
			val allowed = entityPicks(field, default).orEmpty().filter { allows(field, it) }
			return if (field.multiple) json.encodeToJsonElement(allowed) else json.encodeToJsonElement(allowed.singleOrNull())
		}

		/** An entity field's picks in [value], none for an empty pick; null when it is not the field's shape. */
		private fun entityPicks(field: ActionReply.Field, value: JsonElement?): List<EntityRef>? {
			fun ref(element: JsonElement): EntityRef? {
				val ref = (element as? JsonObject)?.let { decodeState<EntityRef>(it) } ?: return null
				val id = (element["id"] as? JsonPrimitive)?.takeUnless { it.isString }?.content
				return ref.takeIf { it.kind in KINDS && id == it.id.toString() }
			}
			return when {
				value == null || value == JsonNull -> if (field.multiple) null else emptyList()
				field.multiple -> (value as? JsonArray)?.map { ref(it) ?: return null }
				else -> ref(value)?.let(::listOf)
			}
		}

		private fun extensionOf(name: String) = name.substringAfterLast('.', "").lowercase()

		private fun allows(field: ActionReply.Field, ref: EntityRef) = field.kinds.isEmpty() || ref.kind in field.kinds

		private fun refuse(fields: List<ActionReply.Field>): String? = fields.firstNotNullOfOrNull { field ->
			when {
				field.type !in TYPES -> "field ${field.key} has the unknown type ${field.type}"
				field.type != "markdown" && !field.hasLabel -> "field ${field.key} has no label"
				field.onChange && field.type !in CHANGE_TYPES -> "field ${field.key} is ${field.type}, which cannot have on_change"
				field.type == "markdown" && field.markdown.isNullOrBlank() -> "markdown ${field.key} has no markdown"
				field.type == "choice" && field.options.isEmpty() -> "choice ${field.key} has no options"
				field.type == "entity" -> refuseEntity(field)
				field.type == "file" -> refuseFile(field)
				else -> null
			}
		}

		private fun refuseFile(field: ActionReply.Field): String? {
			val extension = field.extensions.find { !EXTENSION.matches(it) }
			val maxMib = field.maxMib
			return when {
				extension != null -> "file ${field.key} has the extension '$extension', not lowercase letters and digits without the dot"
				maxMib != null && maxMib !in 1..ActionReply.Field.FILE_MAX_MIB ->
					"file ${field.key} has max_mib $maxMib, not from 1 to ${ActionReply.Field.FILE_MAX_MIB}"
				field.default != null -> "file ${field.key} has a default, which a file field cannot have"
				field.multiple -> "file ${field.key} has multiple, but a file field takes one file"
				else -> null
			}
		}

		private fun refuseEntity(field: ActionReply.Field): String? {
			val kind = field.kinds.find { it !in KINDS }
			val entryType = field.entryTypes.find { it !in ENTRY_TYPES }
			return when {
				kind != null -> "entity ${field.key} has the unknown kind $kind"
				entryType != null -> "entity ${field.key} has the unknown entry type $entryType"
				field.entryTypes.isNotEmpty() && field.kinds.isNotEmpty() && "entry" !in field.kinds ->
					"entity ${field.key} has entry types but does not pick entries"
				field.default != null && entityPicks(field, field.default) == null ->
					"entity ${field.key} has a default that is not ${if (field.multiple) "a list of items" else "an item or null"}"
				else -> null
			}
		}

		private fun refuse(reply: ActionReply): String? {
			reply.page?.let { page ->
				refuse(page.fields)?.let { return it }
				val size = page.state?.toString()?.encodeToByteArray()?.size ?: 0
				if (size > STATE_MAX) return "its state is $size bytes, over 1 MiB"
			}
			reply.open?.let { if (it.place !in PLACES) return "it opens the unknown place ${it.place}" }
			return null
		}
	}
}

/** [inner], but answering `action.file` with [files] by key, as Hammer does during an action call. */
private class ActionFileHost(private val inner: HammerHost, private val files: Map<String, ByteArray>) : HammerHost by inner {
	override fun dispatch(request: String): String {
		check(operation(request).first != FILE_OPERATION) { "$FILE_OPERATION replies with bytes: call it with callBytes" }
		return inner.dispatch(request)
	}

	override fun dispatchBytes(request: String, body: ByteArray?): BytesReply {
		val (name, input) = operation(request)
		if (name != FILE_OPERATION) return inner.dispatchBytes(request, body)
		val key = (input["key"] as? JsonPrimitive)?.takeIf { it.isString }?.content
		val error = when {
			body != null -> "InvalidInput" to "$FILE_OPERATION takes no bytes"
			key == null -> "InvalidInput" to "$FILE_OPERATION needs the file field's key"
			key !in files -> "NotFound" to "No file under $key in this call"
			else -> return BytesReply("""{"output":{}}""", files.getValue(key).copyOf())
		}
		val reply = buildJsonObject {
			putJsonObject("error") {
				put("kind", error.first)
				put("message", error.second)
			}
		}
		return BytesReply(reply.toString(), null)
	}

	private fun operation(request: String): Pair<String?, JsonObject> {
		val parsed = json.parseToJsonElement(request).jsonObject
		val input = parsed["input"] as? JsonObject ?: JsonObject(emptyMap())
		return (parsed["operation"] as? JsonPrimitive)?.content to input
	}

	private companion object {
		const val FILE_OPERATION = "action.file"
	}
}
