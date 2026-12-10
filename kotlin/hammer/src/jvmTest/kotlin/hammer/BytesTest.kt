package hammer

import hammer.ops.Hammer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class BytesTest {
	// Extism's kernel memory, little-endian as Wasm is.
	private class Kernel(size: Int) {
		val memory = ByteArray(size)

		fun loadU8(at: Long) = memory[at.toInt()].toInt() and 0xFF

		fun loadU64(at: Long): Long = (7 downTo 0).fold(0L) { word, i -> (word shl 8) or loadU8(at + i).toLong() }

		fun storeU8(at: Long, value: Int) {
			memory[at.toInt()] = value.toByte()
		}

		fun storeU64(at: Long, value: Long) {
			for (i in 0 until 8) memory[(at + i).toInt()] = (value ushr (8 * i)).toByte()
		}
	}

	private fun framed(json: String, body: ByteArray?): Pair<ByteArray, BytesReply> {
		val text = json.encodeToByteArray()
		val offset = 3L
		val size = messageSize(text, body)
		val kernel = Kernel(offset.toInt() + size.toInt())
		storeMessage(offset, text, body, kernel::storeU64, kernel::storeU8)
		val read = readMessage(size.toInt(), { kernel.loadU64(offset + it) }, { kernel.loadU8(offset + it) })
		return kernel.memory.copyOfRange(offset.toInt(), kernel.memory.size) to read
	}

	@Test
	fun `a message is its JSON, then 0x00 and the body when there is one`() {
		for (length in 0..20) {
			val json = "{\"output\":\"" + "é".repeat(length) + "\"}"
			for (body in listOf(null, byteArrayOf(), byteArrayOf(0), ByteArray(length) { (it * 37).toByte() })) {
				val (stored, read) = framed(json, body)
				val expected = if (body == null) json.encodeToByteArray() else json.encodeToByteArray() + 0.toByte() + body
				assertContentEquals(expected, stored)
				assertEquals(json, read.json)
				if (body == null) assertNull(read.body) else assertContentEquals(body, read.body)
			}
		}
	}

	@Test
	fun `a message's JSON ends at its first 0x00`() {
		val bytes = "{\"a\":1}".encodeToByteArray() + 0.toByte() + byteArrayOf(0, 0, 9)
		for (start in 0..bytes.size) {
			val kernel = Kernel(bytes.size - start)
			bytes.copyInto(kernel.memory, 0, start)
			val zero = bytes.drop(start).indexOf(0.toByte()).let { if (it < 0) bytes.size - start else it }
			assertEquals(zero, jsonEnd(kernel.memory.size, kernel::loadU64, kernel::loadU8))
		}
	}

	private val images = mutableMapOf(5 to byteArrayOf(-119, 80, 78, 71))
	private val added = mutableListOf<JsonObject>()

	private val fake = FakeHammerHost(
		operations = mapOf("scene.read" to { _ -> buildJsonObject { put("markdown", "Rain.") } }),
		bytesInput = mapOf(
			"image.add.bytes" to { input, bytes ->
				added += input
				images[9] = bytes
				buildJsonObject { put("id", 9); put("name", "Map"); put("extension", "png"); put("inUse", false) }
			},
		),
		bytesOutput = mapOf(
			"image.bytes" to { input ->
				images[input.getValue("id").jsonPrimitive.int] ?: throw OperationException("NotFound", "No image")
			},
		),
	)

	private fun request(operation: String, input: JsonObject) =
		buildJsonObject { put("operation", operation); put("input", input) }.toString()

	@Test
	fun `generated operations send and get bytes raw`() {
		host = fake
		assertContentEquals(byteArrayOf(-119, 80, 78, 71), Hammer.image.bytes("Storm", 5))
		val summary = Hammer.image.add.bytes("Storm", "Map", "png", byteArrayOf(1, 0, 2))
		assertEquals(9, summary.id)
		assertEquals(buildJsonObject { put("project", "Storm"); put("name", "Map"); put("extension", "png") }, added.single())
		assertContentEquals(byteArrayOf(1, 0, 2), Hammer.image.bytes("Storm", 9))
		val missing = assertFailsWith<OperationException> { Hammer.image.bytes("Storm", 6) }
		assertEquals("NotFound", missing.kind)
	}

	@Test
	fun `the fake host keeps Hammer's rules for bytes`() {
		host = fake
		val input = buildJsonObject { put("project", "Storm"); put("name", "Map"); put("extension", "png") }
		val both = buildJsonObject { input.forEach { (key, value) -> put(key, value) }; put("content", "AQ==") }
		assertEquals("InvalidInput", assertFailsWith<OperationException> { callJson("image.add.bytes", both, byteArrayOf(1)) }.kind)
		assertEquals("InvalidInput", assertFailsWith<OperationException> { callJson("image.add.bytes", input) }.kind)
		callJson("image.add.bytes", both)
		assertContentEquals(byteArrayOf(1), images[9])
		assertEquals(input, added.last())

		val noBytes = assertFailsWith<OperationException> { callJson("scene.read", JsonObject(emptyMap()), byteArrayOf(1)) }
		assertEquals("InvalidInput" to "scene.read takes no bytes", noBytes.kind to noBytes.message)
		assertEquals("Failed", assertFailsWith<OperationException> { callBytes("scene.read", JsonObject(emptyMap())) }.kind)
		assertFailsWith<IllegalStateException> { callJson("image.bytes", buildJsonObject { put("project", "Storm"); put("id", 5) }) }

		val reply = fake.dispatchBytes(request("image.bytes", buildJsonObject { put("project", "Storm"); put("id", 5) }), null)
		assertEquals("""{"output":{}}""", reply.json)
		val toOutput = fake.dispatchBytes(request("image.bytes", buildJsonObject { put("id", 5) }), byteArrayOf())
		assertEquals("""{"error":{"kind":"InvalidInput","message":"image.bytes takes no bytes"}}""", toOutput.json)
	}

	@Test
	fun `a host without bytes answers only a request without them`() {
		val plain = object : HammerHost {
			override fun dispatch(request: String) = """{"output":1}"""
			override fun cacheGet(key: ByteArray): ByteArray? = null
			override fun cacheSet(key: ByteArray, value: ByteArray) {}
			override fun log(level: LogLevel, message: String) {}
		}
		val reply = plain.dispatchBytes("{}", null)
		assertEquals("""{"output":1}""" to null, reply.json to reply.body)
		assertFailsWith<IllegalStateException> { plain.dispatchBytes("{}", byteArrayOf()) }
	}
}
