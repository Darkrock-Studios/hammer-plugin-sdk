package hammer.codegen

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class GeneratorTest {
	private fun api(input: String, output: String) = readApi(
		"""{"operations": [{"name": "thing.get", "description": "Gets a thing.", "access": "read", "scope": "content",
			"x-since": "1.0.0", "input": $input, "output": $output}]}"""
	)

	private val noInput = """{"type": "object", "properties": {}, "x-name": "NoInput"}"""

	@Test
	fun `only an empty object output is no output`() {
		assertEquals(null, api(noInput, """{"type": "object", "properties": {}}""").operations.single().output)
		assertEquals(Type.ListOf(Type.Integer), api(noInput, """{"type": "array", "items": {"type": "integer"}}""").operations.single().output)
		assertEquals(
			Type.Nullable(Type.Text(null)),
			api(noInput, """{"anyOf": [{"type": "string"}, {"type": "null"}]}""").operations.single().output,
		)
	}

	@Test
	fun `a required nullable text input borrows with a lifetime`() {
		val api = api(
			"""{"type": "object", "properties": {"group": {"anyOf": [{"type": "string"}, {"type": "null"}]}}, "required": ["group"]}""",
			"""{"type": "object", "properties": {"id": {"type": "integer"}}, "required": ["id"], "x-name": "Thing"}""",
		)
		val file = File(createTempDirectory().toFile(), "ops.rs")
		RustGenerator(api).write(file)
		val rust = file.readText()
		assertContains(rust, "pub fn get(group: Option<&str>) -> crate::Result<Thing>")
		assertContains(rust, "struct Input<'a> {")
		assertContains(rust, "group: Option<&'a str>,")
	}

	private fun op(name: String, input: String, output: String, bytes: String? = null, since: String = "1.1.0") =
		"""{"name": "$name", "description": "$name.", "access": "write", "scope": "content", "x-since": "$since", "input": $input, "output": $output""" +
			(bytes?.let { """, "bytes": "$it"}""" } ?: "}")

	private val addInput = """{"type": "object", "properties": {"project": {"type": "string"}, "name": {"type": "string"},
		"content": {"type": "string", "contentEncoding": "base64"}}, "required": ["project", "name", "content"]}"""
	private val idInput = """{"type": "object", "properties": {"project": {"type": "string"}, "id": {"type": "integer"}},
		"required": ["project", "id"]}"""
	private val summary = """{"type": "object", "properties": {"id": {"type": "integer"}}, "required": ["id"], "x-name": "Summary"}"""
	private val content = """{"type": "object", "properties": {"content": {"type": "string", "contentEncoding": "base64"}},
		"required": ["content"], "x-name": "Content"}"""

	private val bytesApi = readApi(
		"""{"operations": [${op("image.add", addInput, summary, since = "1.0.0")}, ${op("image.add.bytes", addInput, summary, "input")},
			${op("image.bytes", idInput, content, "output")}]}"""
	)

	@Test
	fun `an operation's bytes side is read, and its bytes output is the bytes alone`() {
		val (add, addBytes, bytes) = bytesApi.operations
		assertEquals(null, add.bytes)
		assertEquals(BytesSide.Input, addBytes.bytes)
		assertEquals(Type.Named("Summary"), addBytes.output)
		assertEquals(BytesSide.Output, bytes.bytes)
		assertEquals(Type.Bytes, bytes.output)
		assertEquals(listOf("Summary"), bytesApi.reachable().map { it.name })
		assertFailsWith<IllegalArgumentException> { readApi("""{"operations": [${op("image.bytes", idInput, summary, "output")}]}""") }
		assertFailsWith<IllegalArgumentException> { readApi("""{"operations": [${op("image.add", idInput, summary, "input")}]}""") }
		assertFailsWith<IllegalStateException> { readApi("""{"operations": [${op("image.add", addInput, summary, "both")}]}""") }
	}

	@Test
	fun `an operation names the kit version it first shipped in`() {
		assertEquals(listOf("1.0.0", "1.1.0", "1.1.0"), bytesApi.operations.map { it.since })
		assertFailsWith<IllegalArgumentException> { readApi("""{"operations": [${op("image.add", addInput, summary, since = "4.1")}]}""") }
		assertFailsWith<NoSuchElementException> {
			readApi("""{"operations": [${op("image.add", addInput, summary).replace(""""x-since": "1.1.0", """, "")}]}""")
		}
	}

	@Test
	fun `Kotlin sends and gets bytes raw, beside a function of the same name`() {
		val dir = File(createTempDirectory().toFile(), "hammer/ops")
		KotlinGenerator(bytesApi).write(dir)
		val kotlin = dir.resolve("Operations.kt").readText()
		assertContains(kotlin, "public val add: ImageAddOperations = ImageAddOperations")
		assertContains(kotlin, "public fun add(\n\t\tproject: String,\n\t\tname: String,\n\t\tcontent: ByteArray,\n\t): Summary =")
		val addBytes = kotlin.substringAfter("public object ImageAddOperations")
		assertContains(addBytes, "public fun bytes(\n\t\tproject: String,\n\t\tname: String,\n\t\tcontent: ByteArray,\n\t): Summary =")
		assertContains(addBytes, "operation(\"image.add.bytes\", buildJsonObject {\n\t\tput(\"project\", operationValue(project))\n\t\tput(\"name\", operationValue(name))\n\t}, content)")
		assertFalse("put(\"content\"" in addBytes)
		assertContains(kotlin, "public fun bytes(project: String, id: Int): ByteArray = callBytes(\"image.bytes\", buildJsonObject {")
		assertContains(kotlin, "import hammer.callBytes")
		assertContains(kotlin, "@since 1.1.0\n\t */\n\tpublic fun bytes(project: String, id: Int)")
	}

	@Test
	fun `Rust sends and gets bytes raw, beside a function of the same name`() {
		val file = File(createTempDirectory().toFile(), "ops.rs")
		RustGenerator(bytesApi).write(file)
		val rust = file.readText()
		assertContains(rust, "    pub fn add(project: &str, name: &str, content: &[u8]) -> crate::Result<Summary> {")
		assertContains(rust, "    pub mod add {")
		assertContains(rust, "        pub fn bytes(project: &str, name: &str, content: &[u8]) -> crate::Result<Summary> {")
		val addBytes = rust.substringAfter("    pub mod add {")
		assertContains(addBytes, "struct Input<'a> {\n                project: &'a str,\n                name: &'a str,\n            }")
		assertContains(addBytes, "crate::call_with_bytes(\"image.add.bytes\", &Input { project, name }, content)")
		assertContains(rust, "    pub fn bytes(project: &str, id: i32) -> crate::Result<Vec<u8>> {")
		assertContains(rust, "crate::call_bytes(\"image.bytes\", &Input { project, id })")
		assertContains(rust, "    /// Needs `image.add` or `content:write` in the manifest's `[permissions]`. Since 1.0.0.\n    pub fn add(")
	}
}
