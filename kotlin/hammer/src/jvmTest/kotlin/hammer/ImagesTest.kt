package hammer

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ImagesTest {
	@Test
	fun `a reference names its image id`() {
		assertEquals(3, parseImageReference("hammer://image/3"))
		assertEquals(3, parseImageReference("<hammer://image/3>"))
		assertEquals(7, parseImageReference("hammer://image/007"))
		assertEquals(42, parseImageReference(imageReference(42)))
		assertEquals("hammer://image/42", imageReference(42))
		assertEquals(Int.MAX_VALUE, parseImageReference("hammer://image/2147483647"))
	}

	@Test
	fun `settings after the id name the same image`() {
		assertEquals(3, parseImageReference("hammer://image/3?w=50"))
		assertEquals(3, parseImageReference("<hammer://image/3?w=50&align=left>"))
		assertEquals(3, parseImageReference("hammer://image/3?"))
		listOf("hammer://image/3?x=%20", "hammer://image/3?w=5 0", "hammer://image/3?w=50#a", "hammer://image/?w=50")
			.forEach { assertEquals(null, parseImageReference(it), it) }
	}

	@Test
	fun `a reference carries a width and a side`() {
		assertEquals(ImageLayout(), parseImageLayout("hammer://image/3"))
		assertEquals(ImageLayout(widthPercent = 50), parseImageLayout("hammer://image/3?w=50"))
		assertEquals(ImageLayout(align = ImageAlign.RIGHT), parseImageLayout("hammer://image/3?align=right"))
		assertEquals(ImageLayout(100, ImageAlign.LEFT), parseImageLayout("<hammer://image/3?w=100&align=LEFT>"))
		assertEquals(1, parseImageLayout("hammer://image/3?align=left&w=1").widthPercent)
	}

	@Test
	fun `a setting out of range or unknown takes the default`() {
		listOf(
			"hammer://image/3?w=0", "hammer://image/3?w=101", "hammer://image/3?w=-5", "hammer://image/3?w=",
			"hammer://image/3?w=x", "hammer://image/3?w=99999999999999999999", "hammer://image/3?align=center",
			"hammer://image/3?color=red", "hammer://image/3?w", "hammer://image/3?&&",
			"hammer://image/x?w=50", "https://example.com/3.png?w=50", "",
		).forEach { assertEquals(ImageLayout(), parseImageLayout(it), it) }
		assertEquals(ImageAlign.LEFT, parseImageLayout("hammer://image/3?w=0&align=left").align)
	}

	@Test
	fun `a layout writes only what it sets`() {
		assertEquals("hammer://image/12", imageReference(12, ImageLayout()))
		assertEquals("hammer://image/12?w=50", imageReference(12, ImageLayout(widthPercent = 50)))
		val both = ImageLayout(50, ImageAlign.LEFT)
		assertEquals("hammer://image/12?w=50&align=left", imageReference(12, both))
		assertEquals(both, parseImageLayout(imageReference(12, both)))
		assertEquals(setOf(12), findImageIds(imageReference(12, both)))
	}

	@Test
	fun `anything else names no image`() {
		listOf(
			"https://example.com/3.png", "hammer://scene/3", "hammer://image/", "hammer://image/3x",
			"hammer://image/-3", "hammer://image/+3", "hammer://image/3 ", " hammer://image/3",
			"hammer://image/99999999999", "hammer://image/2147483648", "<hammer://image/3", "hammer://image/3>",
			"<<hammer://image/3>>", "<>", "", "hammer://image/３",
		).forEach { assertEquals(null, parseImageReference(it), it) }
	}

	@Test
	fun `finds every referenced id`() {
		val text = "![a](hammer://image/1)\n\nSee ![b](<hammer://image/12> \"t\") and [c]: hammer://image/7"
		assertEquals(listOf(1, 12, 7), findImageIds(text).toList())
		assertEquals(listOf(9, 2), findImageIds("hammer://image/9 hammer://image/2 hammer://image/9").toList())
		assertEquals(setOf(5), findImageIds("```\n![x](hammer://image/5)\n```\n![y](hammer://image/5)"))
		assertEquals(setOf(3), findImageIds("A [link](hammer://image/3)."))
		assertEquals(setOf(4), findImageIds("éhammer://image/4é"))
		assertEquals(emptySet(), findImageIds("No images here."))
	}

	@Test
	fun `an id runs to its last digit and the scheme stands alone`() {
		assertEquals(setOf(12), findImageIds("![a](hammer://image/12)"))
		assertEquals(setOf(12), findImageIds("hammer://image/12"))
		assertEquals(setOf(12), findImageIds("hammer://image/12.png"))
		listOf(
			"hammer://image/12x", "hammer://image/12_", "xhammer://image/3", "_hammer://image/3", "+hammer://image/3",
			".hammer://image/3", "-hammer://image/3", "9hammer://image/3", "hammer://image/", "hammer://image/x",
		).forEach { assertEquals(emptySet(), findImageIds(it), it) }
	}

	@Test
	fun `an id too large for an Int names no image`() {
		assertEquals(setOf(3), findImageIds("![a](hammer://image/3) ![b](hammer://image/99999999999)"))
	}

	@Test
	fun `getImage reads the image a reference names`() {
		val inputs = mutableListOf<JsonObject>()
		host = FakeHammerHost(mapOf("image.get" to { input ->
			inputs += input
			buildJsonObject { put("id", 3); put("name", "Map"); put("extension", "png"); put("content", "AP8=") }
		}))
		val image = getImage("Novel", "<hammer://image/3>")
		assertEquals(buildJsonObject { put("project", "Novel"); put("id", 3) }, inputs.single())
		assertEquals("Map" to "png", image.name to image.extension)
		assertContentEquals(byteArrayOf(0, -1), image.content)

		val failure = assertFailsWith<OperationException> { getImage("Novel", "https://example.com/3.png") }
		assertEquals("InvalidInput", failure.kind)
		assertEquals(1, inputs.size)
	}
}
