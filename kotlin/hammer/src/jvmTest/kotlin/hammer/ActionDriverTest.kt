package hammer

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class ActionDriverTest {
	@Serializable
	class Visit(val name: String, val want: String = "")

	@Serializable
	class Names(val name: String)

	@Serializable
	class Wants(val want: String)

	@Serializable
	class Meeting(val a: EntityRef? = null, val b: EntityRef? = null, val cast: List<EntityRef> = emptyList())

	private val nameField = ActionReply.Field.text("name", "Name", required = true)

	// Asks for a name on the manifest's page, then what they want, with Back; Next adds them and opens the entry.
	private fun visit(request: ActionRequest): ActionReply? {
		val visit = request.state<Visit>()
		return when (request.button) {
			null, "name" -> {
				val name = request.input<Names>().name.trim()
				if (name == "Nobody") return ActionReply(errors = mapOf("name" to "Pick someone"))
				wantPage(Visit(name, visit?.want.orEmpty()))
			}
			"back" -> ActionReply(
				ActionReply.Page(
					fields = listOf(ActionReply.Field.text("name", "Name", required = true, default = visit!!.name)),
					buttons = listOf(ActionReply.Button("name", "Next", primary = true)),
					state = stateOf(visit),
				),
			)
			"next" -> {
				val want = request.input<Wants>().want
				if (want == "nothing") return ActionReply(message = "Really?", errors = mapOf("" to "Everyone wants something"))
				ActionReply(message = "Added ${visit!!.name}", open = ActionReply.Open("entry", 12))
			}
			"cancel" -> null
			else -> error("No button ${request.button}")
		}
	}

	private fun wantPage(visit: Visit) = ActionReply(
		ActionReply.Page(
			title = "${visit.name}: wants",
			fields = listOf(ActionReply.Field.text("want", "Wants", required = true, default = visit.want, format = TextFormat.Rich)),
			buttons = listOf(
				ActionReply.Button("back", "Back", validate = false),
				ActionReply.Button("cancel", "Cancel", validate = false),
				ActionReply.Button("next", "Add", primary = true),
			),
			state = stateOf(visit),
		),
	)

	private fun driver() = ActionDriver("visit", ::visit, fields = listOf(nameField)).open()

	@Test
	fun `the manifest's page is checked by Hammer before the first call`() {
		val driver = driver()
		assertEquals(mapOf("name" to JsonPrimitive("")), driver.values)
		driver.run()
		assertEquals(setOf("name"), driver.errors.keys)
		assertTrue(driver.requests.isEmpty())

		driver.fill("name", "Mara").run()
		assertEquals("Mara: wants", driver.page?.title)
		assertEquals(emptyMap(), driver.errors)
		assertNull(driver.requests.single().button)
		assertNull(driver.requests.single().state)
		assertFailsWith<IllegalStateException> { driver.run() }
	}

	@Test
	fun `state is carried forward, and Back skips the checks`() {
		val driver = driver().fill("name", "Mara").run()
		driver.press("next")
		assertEquals(setOf("want"), driver.errors.keys)
		assertEquals(1, driver.requests.size)

		driver.fill("want", "To go *home*").press("back")
		assertEquals("Mara", driver.state<Visit>()?.name)
		assertEquals(JsonPrimitive("Mara"), driver.values["name"])
		assertEquals("To go *home*", driver.requests.last().input["want"]?.jsonPrimitive?.content)

		driver.press("name")
		assertEquals(JsonPrimitive(""), driver.values["want"])
	}

	@Test
	fun `errors keep the page, its values, and its state`() {
		val driver = driver().fill("name", "Nobody").run()
		assertEquals(mapOf("name" to "Pick someone"), driver.errors)
		assertEquals(JsonPrimitive("Nobody"), driver.values["name"])
		assertNull(driver.page?.title)

		driver.fill("name", "Mara").run().fill("want", "nothing").press("next")
		assertEquals(mapOf("" to "Everyone wants something"), driver.errors)
		assertEquals(listOf("Really?"), driver.messages)
		assertEquals("Mara: wants", driver.page?.title)
		assertEquals(JsonPrimitive("nothing"), driver.values["want"])
		assertEquals("Mara", driver.state<Visit>()?.name)
	}

	@Test
	fun `errors for no field of the page are shown for the whole page`() {
		val driver = ActionDriver(
			"odd",
			{ ActionReply(errors = mapOf("name" to "Pick someone", "age" to "Too old", "" to "Try again")) },
			fields = listOf(nameField),
		).open()
		driver.fill("name", "Mara").run()
		assertEquals(mapOf("name" to "Pick someone", "" to "Too old\nTry again"), driver.errors)
	}

	@Test
	fun `errors with no page to keep end the action`() {
		val driver = ActionDriver("none", { ActionReply(errors = mapOf("" to "Nothing to do")) }).open()
		assertTrue(driver.ended)
		assertEquals(listOf("Nothing to do"), driver.messages)
	}

	@Test
	fun `opening again starts afresh`() {
		var calls = 0
		val driver = ActionDriver("again", { request ->
			calls++
			if (request.button == null) {
				ActionReply(ActionReply.Page(fields = listOf(nameField), buttons = listOf(ActionReply.Button("go", "Go")), state = stateOf(calls)))
			} else {
				null
			}
		}).open()
		driver.fill("name", "Mara").open()
		assertEquals(JsonObject(emptyMap()), driver.requests.last().input)
		assertNull(driver.requests.last().state)
		assertEquals(2, driver.state<Int>())
	}

	@Test
	fun `open ends the action, as does a reply of nothing`() {
		val driver = driver().fill("name", "Mara").run().fill("want", "Home").press("next")
		assertTrue(driver.ended)
		assertEquals("entry" to 12, driver.opened?.let { it.place to it.id })
		assertEquals(listOf("Added Mara"), driver.messages)
		assertNull(driver.page)
		assertFailsWith<IllegalStateException> { driver.press("next") }

		val cancelled = driver().fill("name", "Mara").run().press("cancel")
		assertTrue(cancelled.ended)
		assertNull(cancelled.opened)
	}

	@Test
	fun `a resumed run says so on its next call only`() {
		val driver = driver().fill("name", "Mara").run().fill("want", "Home").resume()
		assertEquals(JsonPrimitive("Home"), driver.values["want"])
		driver.press("back")
		assertTrue(driver.requests.last().resumed)
		driver.press("name")
		assertFalse(driver.requests.last().resumed)
	}

	@Test
	fun `an action without fields is called when opened`() {
		val driver = ActionDriver("hi", { ActionReply.message("Hi from ${it.project}") }, project = "Storm").open()
		assertTrue(driver.ended)
		assertEquals(listOf("Hi from Storm"), driver.messages)
	}

	@Test
	fun `Hammer's checks cover numbers, choices, and scenes`() {
		val fields = listOf(
			ActionReply.Field.int("count", "Count", min = 2, max = 4),
			ActionReply.Field.choice("set", "Set", listOf(ActionReply.Field.Option("quick", "Quick"), ActionReply.Field.Option("full", "Full"))),
			ActionReply.Field.scenes("scenes", "Scenes", required = true),
			ActionReply.Field.scenes("scene", "Scene", multiple = false),
			ActionReply.Field.bool("all", "All"),
		)
		val driver = ActionDriver("check", { null }, fields = fields).open()
		assertEquals(
			mapOf("count" to JsonPrimitive(2), "set" to JsonPrimitive("quick"), "scenes" to JsonArray(emptyList()), "scene" to JsonNull, "all" to JsonPrimitive(false)),
			driver.values,
		)
		driver.fill("count", 5).fill("set", "slow").run()
		assertEquals(setOf("count", "set", "scenes"), driver.errors.keys)
		driver.fill("count", 4).fill("set", "full").fill("scenes", listOf(3)).run()
		assertTrue(driver.ended)
	}

	@Test
	fun `entity fields start from their defaults, and Hammer checks what it can`() {
		val mara = EntityRef("entry", 12)
		val fields = listOf(
			ActionReply.Field.entity("a", "First", required = true, kinds = listOf("entry"), entryTypes = listOf("person"), default = mara),
			ActionReply.Field.entity("b", "Second", required = true, kinds = listOf("entry")),
			ActionReply.Field.entity("cast", "Cast", required = true, multiple = true),
			ActionReply.Field.entity("where", "Where", kinds = listOf("scene"), default = EntityRef("entry", 4)),
			ActionReply.Field.entity("seen", "Seen", kinds = listOf("scene"), default = listOf(EntityRef("scene", 3), mara)),
		)
		var met: Meeting? = null
		val driver = ActionDriver("meet", { met = it.input<Meeting>(); null }, fields = fields).open()
		val maraJson = buildJsonObject { put("kind", "entry"); put("id", 12) }
		val sceneJson = buildJsonObject { put("kind", "scene"); put("id", 3) }
		assertEquals(
			mapOf("a" to maraJson, "b" to JsonNull, "cast" to JsonArray(emptyList()), "where" to JsonNull, "seen" to JsonArray(listOf(sceneJson))),
			driver.values,
		)

		driver.run()
		assertEquals(mapOf("b" to "Required", "cast" to "Required"), driver.errors)
		driver.fill("b", EntityRef("scene", 3)).fill("cast", listOf(mara)).fill("where", JsonPrimitive(3)).fill("seen", null).run()
		assertEquals(mapOf("b" to "Not one of its kinds", "where" to "Not an item", "seen" to "Not an item"), driver.errors)
		driver.fill("a", buildJsonObject { put("kind", "entry"); put("id", "12") }).fill("b", EntityRef("chapter", 1)).run()
		assertEquals(setOf("a", "b", "where", "seen"), driver.errors.keys)

		// Entry types are the project's to check, so a place passes here.
		driver.fill("a", EntityRef("entry", 99)).fill("b", EntityRef("entry", 13)).fill("where", null).fill("seen", emptyList<EntityRef>()).run()
		assertTrue(driver.ended)
		assertEquals(listOf(EntityRef("entry", 99), EntityRef("entry", 13)), listOf(met?.a, met?.b))
		assertEquals(listOf(mara), met?.cast)
	}

	@Test
	fun `Hammer refuses an entity field it cannot show`() {
		fun refused(field: ActionReply.Field) = assertFailsWith<IllegalStateException> { ActionDriver("meet", { null }, fields = listOf(field)).open() }
		fun parsed(text: String) = json.decodeFromString(ActionReply.Field.serializer(), text)
		refused(ActionReply.Field.entity("a", "A", kinds = listOf("chapter")))
		refused(ActionReply.Field.entity("a", "A", entryTypes = listOf("villain")))
		refused(ActionReply.Field.entity("a", "A", kinds = listOf("scene"), entryTypes = listOf("person")))
		refused(parsed("""{"key":"a","type":"entity","label":"A","default":[{"kind":"entry","id":1}]}"""))
		refused(parsed("""{"key":"a","type":"entity","label":"A","multiple":true,"default":{"kind":"entry","id":1}}"""))
		refused(parsed("""{"key":"a","type":"entity","label":"A","default":{"kind":"entry"}}"""))
		ActionDriver("meet", { null }, fields = listOf(ActionReply.Field.entity("a", "A", entryTypes = listOf("person")))).open()
	}

	@Serializable
	class Upload(val book: PickedFile? = null, val notes: PickedFile? = null)

	@Test
	fun `file fields start empty, and Hammer checks a pick's size and extension`() {
		val fields = listOf(
			ActionReply.Field.file("book", "Book", required = true, extensions = listOf("zip"), maxMib = 1),
			ActionReply.Field.file("notes", "Notes"),
		)
		var got: Upload? = null
		var read: ByteArray? = null
		val driver = ActionDriver("upload", { request ->
			got = request.input<Upload>()
			read = got?.book?.read()
			null
		}, fields = fields).open()
		assertEquals(mapOf("book" to JsonNull, "notes" to JsonNull), driver.values)

		driver.run()
		assertEquals(mapOf("book" to "Required"), driver.errors)
		driver.fill("book", "Book.txt", "x".encodeToByteArray()).run()
		assertEquals(mapOf("book" to "Not one of its extensions"), driver.errors)
		driver.fill("book", "Book.ZIP", ByteArray(1024 * 1024 + 1)).run()
		assertEquals(mapOf("book" to "Larger than 1 MiB"), driver.errors)
		fun file(key: String, name: String, extension: String, size: Int) =
			buildJsonObject { put("key", key); put("name", name); put("extension", extension); put("size", size) }
		driver.fill("book", file("book", "Book.zip", "zip", 1)).run()
		assertEquals(mapOf("book" to "Not a file"), driver.errors, "no bytes were picked")
		driver.fill("book", buildJsonObject { put("name", "Book.zip"); put("extension", "zip"); put("size", 1) }).run()
		assertEquals(mapOf("book" to "Not a file"), driver.errors)

		val bytes = byteArrayOf(80, 75, 0, 4)
		driver.fill("book", "Book One.ZIP", bytes).run()
		assertTrue(driver.ended)
		val book = got?.book!!
		assertEquals(listOf("book", "Book One.ZIP", "zip", "4"), listOf(book.key, book.name, book.extension, book.size.toString()))
		assertContentEquals(bytes, read)
		assertNull(got?.notes)
		assertEquals(file("book", "Book One.ZIP", "zip", 4), driver.requests.single().input["book"])
	}

	@Test
	fun `a picked file is read only during the call it was picked for`() {
		var picked: PickedFile? = null
		val failures = mutableListOf<String>()
		host = FakeHammerHost(mapOf("scene.read" to { _ -> buildJsonObject { put("markdown", "Rain.") } }))
		val driver = ActionDriver("upload", { request ->
			picked = request.input<Upload>().notes
			fun kind(input: JsonObject, bytes: ByteArray? = null) = try {
				if (bytes == null) callBytes("action.file", input) else callJson("action.file", input, bytes)
				"read"
			} catch (e: OperationException) {
				e.kind
			}
			failures += kind(buildJsonObject { put("key", "book") })
			failures += kind(buildJsonObject { put("key", "notes") }, byteArrayOf())
			failures += kind(JsonObject(emptyMap()))
			failures += call<JsonObject>("scene.read", JsonObject(emptyMap())).toString()
			null
		}, fields = listOf(ActionReply.Field.file("book", "Book"), ActionReply.Field.file("notes", "Notes"))).open()
		driver.fill("notes", "a.md", byteArrayOf(7)).run()
		assertEquals(listOf("NotFound", "InvalidInput", "InvalidInput", """{"markdown":"Rain."}"""), failures)
		assertEquals("NotFound", assertFailsWith<OperationException> { picked!!.read() }.kind)
	}

	@Test
	fun `a picked file keeps its bytes, and a fresh run starts without it`() {
		val reads = mutableListOf<String>()
		val page = ActionReply.Page(fields = listOf(ActionReply.Field.file("book", "Book")), buttons = listOf(ActionReply.Button("go", "Go")))
		val driver = ActionDriver("fresh", { _ ->
			val key = buildJsonObject { put("key", "book") }
			reads += try {
				callBytes("action.file", key)[0] = 9
				callBytes("action.file", key).joinToString()
			} catch (e: OperationException) {
				e.kind
			}
			ActionReply(page)
		}).open()
		val content = byteArrayOf(7)
		driver.fill("book", "a.md", content)
		content[0] = 8
		driver.press("go").open()
		assertEquals(listOf("NotFound", "7", "NotFound"), reads)
	}

	@Test
	fun `a resumed run comes back without its files`() {
		val page = ActionReply.Page(
			fields = listOf(ActionReply.Field.text("name", "Name"), ActionReply.Field.file("book", "Book")),
			buttons = listOf(ActionReply.Button("go", "Go")),
		)
		val driver = ActionDriver("resume", { ActionReply(page) }).open()
		driver.fill("name", "Mara").fill("book", "a.md", byteArrayOf(1)).resume()
		assertEquals(mapOf("name" to JsonPrimitive("Mara"), "book" to JsonNull), driver.values)
	}

	@Test
	fun `Hammer refuses a file field it cannot show`() {
		fun refused(field: ActionReply.Field) = assertFailsWith<IllegalStateException> { ActionDriver("up", { null }, fields = listOf(field)).open() }
		fun parsed(text: String) = json.decodeFromString(ActionReply.Field.serializer(), text)
		refused(ActionReply.Field.file("f", "F", extensions = listOf(".zip")))
		refused(ActionReply.Field.file("f", "F", extensions = listOf("ZIP")))
		refused(ActionReply.Field.file("f", "F", maxMib = 0))
		refused(ActionReply.Field.file("f", "F", maxMib = ActionReply.Field.FILE_MAX_MIB + 1))
		refused(parsed("""{"key":"f","type":"file","label":"F","default":"a"}"""))
		refused(parsed("""{"key":"f","type":"file","label":"F","multiple":true}"""))
		val field = parsed("""{"key":"f","type":"file","label":"F","extensions":["md","txt"],"max_mib":32,"required":true}""")
		assertEquals(listOf("md", "txt"), field.extensions)
		assertEquals(32, field.maxMib)
		assertFalse(field.multiple)
		ActionDriver("up", { null }, fields = listOf(field)).open()
	}

	@Test
	fun `a reply Hammer would refuse fails the test`() {
		val big = ActionDriver("big", { ActionReply(ActionReply.Page(state = JsonPrimitive("x".repeat(1024 * 1024)))) })
		assertFailsWith<IllegalStateException> { big.open() }
		val nowhere = ActionDriver("nowhere", { ActionReply(open = ActionReply.Open("chapter", 1)) })
		assertFailsWith<IllegalStateException> { nowhere.open() }
	}

	@Test
	fun `the manifest's fields are read from it`() {
		val manifest = Files.createTempFile("manifest", ".toml").toFile().apply {
			writeText(
				"""
				id = "visit"
				api = 1

				[[actions]]
				name = "other"
				label = "Other"

				[[actions]]
				name = "visit"
				label = "Visit"
				keep = true

				[[actions.field]]
				key = "name"
				type = "text"
				label = "Name"
				required = true

				[[actions.field]]
				key = "set"
				type = "choice"
				label = "Set"
				default = "full"
				options = [
					{ value = "quick", label = "Quick" },
					{ value = "full", label = "Full" },
				]

				[[actions.field]]
				key = "count"
				type = "int"
				label = "Count"
				default = 8

				[[actions.field]]
				key = "who"
				type = "entity"
				label = "Who"
				kinds = ["entry"]
				entry_types = ["person"]
				default = { kind = "entry", id = 12 }
				""".trimIndent(),
			)
		}
		val fields = ActionDriver.manifestFields("visit", manifest)
		assertEquals(listOf("name", "set", "count", "who"), fields.map { it.key })
		assertEquals(listOf("person"), fields[3].entryTypes)
		assertFalse(fields[3].multiple)
		assertTrue(fields[0].required)
		assertEquals(listOf("quick", "full"), fields[1].options.map { it.value })
		val driver = ActionDriver("visit", ::visit, fields = fields).open()
		assertEquals(JsonPrimitive("full"), driver.values["set"])
		assertEquals(JsonPrimitive(8), driver.values["count"])
		assertEquals(buildJsonObject { put("kind", "entry"); put("id", 12) }, driver.values["who"])
		assertEquals(emptyList(), ActionDriver.manifestFields("other", manifest))
		assertFailsWith<IllegalStateException> { ActionDriver.manifestFields("missing", manifest) }
	}

	@Test
	fun `the request carries the driver's project, settings, place, and locale`() {
		val settings = buildJsonObject { put("greeting", "Ahoy") }
		val driver = ActionDriver(
			"hi", { ActionReply.message("Hi") }, project = "Storm", settings = settings,
			context = ActionRequest.Context("scene", 3), locale = "fr",
		).open()
		val request = driver.requests.single()
		assertEquals(listOf("hi", "Storm", "scene", "fr"), listOf(request.action, request.project, request.context.place, request.locale))
		assertEquals(3, request.context.id)
		assertEquals(settings, request.settings)
	}

	private val pos = ActionReply.Field.choice(
		"pos", "Part of speech", listOf(ActionReply.Field.Option("noun", "Noun"), ActionReply.Field.Option("verb", "Verb")), onChange = true,
	)
	private val gender = ActionReply.Field.choice("gender", "Gender", listOf(ActionReply.Field.Option("f", "Feminine")))

	// On a change to pos, shows gender only for nouns; pos "skip" answers nothing.
	private fun word(request: ActionRequest): ActionReply? {
		if (request.changed == null) return null
		val chosen = request.input["pos"]?.jsonPrimitive?.content
		if (chosen == "skip") return ActionReply(message = "Noted")
		val fields = listOfNotNull(
			ActionReply.Field.text("lemma", "Word", required = true, default = request.input["lemma"]?.jsonPrimitive?.content),
			ActionReply.Field.choice("pos", "Part of speech", pos.options + ActionReply.Field.Option("skip", "Skip"), default = chosen, onChange = true),
			gender.takeIf { chosen == "noun" },
		)
		return ActionReply(ActionReply.Page(fields = fields))
	}

	@Test
	fun `filling an on_change field calls with its key and the page as it stands, without Hammer's checks`() {
		val driver = ActionDriver("word", ::word, fields = listOf(ActionReply.Field.text("lemma", "Word", required = true), pos)).open()

		driver.fill("pos", "verb")

		val request = driver.requests.single()
		assertEquals("pos", request.changed)
		assertNull(request.button)
		assertEquals(JsonPrimitive(""), request.input["lemma"])
		assertEquals(emptyMap(), driver.errors)
		assertEquals(listOf("lemma", "pos"), driver.page?.fields?.map { it.key })
	}

	@Test
	fun `a change reply keeps Run on the first page, and an empty one leaves the page`() {
		val driver = ActionDriver("word", ::word, fields = listOf(ActionReply.Field.text("lemma", "Word"), pos)).open()
		driver.fill("pos", "noun")
		assertEquals(0, driver.requests.size, "a fill to the value it has calls nothing")
		driver.fill("pos", "verb").fill("pos", "skip")
		assertEquals(listOf("Noted"), driver.messages)
		assertEquals(JsonPrimitive("skip"), driver.values["pos"])

		driver.fill("lemma", "читать").run()
		assertNull(driver.requests.last().changed)
		assertTrue(driver.ended)
	}

	@Test
	fun `a markdown field has no value`() {
		val driver = ActionDriver("word", ::word, fields = listOf(ActionReply.Field.markdown("intro", "## Grammar"), pos)).open()
		assertEquals(setOf("pos"), driver.values.keys)
	}

	@Test
	fun `on_change on a field that cannot take it is refused`() {
		val bad = Json.decodeFromString(ActionReply.Field.serializer(), """{"key":"a","type":"text","label":"A","on_change":true}""")
		assertFailsWith<IllegalStateException> { ActionDriver("word", ::word, fields = listOf(bad)).open() }
	}

	@Test
	fun `a field other than markdown needs a label, if an empty one`() {
		fun field(json: String) = Json.decodeFromString(ActionReply.Field.serializer(), json)
		fun open(field: ActionReply.Field) = ActionDriver("word", ::word, fields = listOf(field)).open()
		assertFailsWith<IllegalStateException> { open(field("""{"key":"a","type":"text"}""")) }
		open(field("""{"key":"a","type":"text","label":""}"""))
	}

	@Test
	fun `errors about a markdown field are the page's`() {
		val page = ActionReply(ActionReply.Page(fields = listOf(ActionReply.Field.markdown("intro", "## Grammar"), nameField), buttons = listOf(ActionReply.Button("go", "Go"))))
		val driver = ActionDriver("word", { request -> if (request.button == "go") ActionReply(errors = mapOf("intro" to "Too short")) else page }).open()
		driver.fill("name", "Mara").press("go")
		assertEquals(mapOf("" to "Too short"), driver.errors)
	}
}
