package hammer

private const val ESCAPED = "\\*_`[]<>#|~="

/**
 * [text] as it should read in Markdown, such as a name or a message on an action's page, with what would
 * format it escaped: ``\ * _ ` [ ] < > # | ~ =`` anywhere, and at the start of a line, after any spaces,
 * a `-` or `+`, or the `.` or `)` after a number, which would start a list. The Rust kit's
 * `markdown_text` and the C kit's `hammer_put_markdown_text` escape the same way.
 *
 * ```
 * ActionReply.document(scenes.joinToString("\n") { "- ${markdownText(it.name)}" })
 * ```
 */
fun markdownText(text: String): String = buildString(text.length) {
	var lineStart = true
	var i = 0
	while (i < text.length) {
		val c = text[i]
		if (lineStart && c in '0'..'9') {
			var end = i
			while (end < text.length && text[end] in '0'..'9') end++
			if (end < text.length && (text[end] == '.' || text[end] == ')')) {
				appendRange(text, i, end).append('\\').append(text[end])
				i = end + 1
				lineStart = false
				continue
			}
		}
		if (c in ESCAPED || (lineStart && (c == '-' || c == '+'))) append('\\')
		append(c)
		lineStart = c == '\n' || (lineStart && (c == ' ' || c == '\t'))
		i++
	}
}
