package hammer

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class MarkdownTest {
	@Test
	fun `markdown text escapes the shared cases as every kit does`() {
		val escape = Regex("""\\u\{([0-9A-Fa-f]+)}""")
		fun unescape(s: String) = escape.replace(s) { String(Character.toChars(it.groupValues[1].toInt(16))) }
		File("../../tests/markdown.txt").readLines().filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
			val (text, expected) = line.split('\t').map(::unescape)
			assertEquals(expected, markdownText(text), line)
		}
	}
}
