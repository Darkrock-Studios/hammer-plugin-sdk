package hammer

import hammer.ops.Hammer
import hammer.ops.ImageContent

/**
 * What every image reference starts with.
 *
 * Markdown shows a project image as `![image](hammer://image/<id>)`, or with the destination in angle
 * brackets, `<hammer://image/<id>>`. The alt text means nothing: Hammer shows the image's own name. A
 * reference may carry the image's layout after a `?`, `hammer://image/<id>?w=50&align=left`.
 * [imageReference] writes a reference; [parseImageReference] and [parseImageLayout] read one, and
 * [findImageIds] finds them in text.
 */
const val IMAGE_REFERENCE_PREFIX = "hammer://image/"

/** The reference to the image [imageId], `hammer://image/<id>`, for Markdown such as `![image](…)`. */
fun imageReference(imageId: Int): String = "$IMAGE_REFERENCE_PREFIX$imageId"

/**
 * The side of the text an image sits against; an image without one is centred. [key] is how a reference and
 * a prose block spell it.
 */
enum class ImageAlign(val key: String) {
	/** Against the left side. */
	LEFT("left"),
	/** Against the right side. */
	RIGHT("right");

	companion object {
		/** The side [key] spells, ignoring case; null for anything but `left` and `right`. */
		fun fromKey(key: String): ImageAlign? = entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
	}
}

/**
 * How an image is laid out on its line: [widthPercent], 1 to 100, of the text width, and the side it
 * sits against. Null is the default, 70% of the text width and centred.
 */
data class ImageLayout(val widthPercent: Int? = null, val align: ImageAlign? = null) {
	companion object {
		/** [value] when it is a width Hammer accepts, 1 to 100; null for anything else, which takes the default. */
		fun width(value: Long?): Int? = value?.takeIf { it in 1..100 }?.toInt()
	}
}

/**
 * The reference to the image [imageId] laid out as [layout], such as `hammer://image/12?w=50&align=left`:
 * each setting only when it is set, so a default layout is the plain [imageReference].
 */
fun imageReference(imageId: Int, layout: ImageLayout): String {
	val settings = listOfNotNull(
		layout.widthPercent?.let { "w=$it" },
		layout.align?.let { "align=${it.key}" },
	)
	return if (settings.isEmpty()) imageReference(imageId) else imageReference(imageId) + "?" + settings.joinToString("&")
}

/**
 * The image id a reference names: `hammer://image/3`, or `<hammer://image/3>`, is 3, and so is
 * `hammer://image/3?w=50&align=left`, whose settings follow the id. Null for anything else, such as
 * another scheme, an id that is empty, not all ASCII digits, or too large for an Int, or settings
 * holding anything but ASCII letters, digits, `=`, and `&`.
 */
fun parseImageReference(reference: String): Int? = splitImageReference(reference)?.first

/**
 * The layout a reference carries, `w` as a percentage from 1 to 100 and `align` as `left` or `right`.
 * A setting Hammer does not know, or a value out of range, is left at its default, as is the layout
 * of anything that [parseImageReference] reads no image from.
 */
fun parseImageLayout(reference: String): ImageLayout {
	val settings = splitImageReference(reference)?.second ?: return ImageLayout()
	var layout = ImageLayout()
	for (setting in settings.split('&')) {
		val key = setting.substringBefore('=')
		val value = setting.substringAfter('=', "")
		when (key) {
			"w" -> layout = layout.copy(widthPercent = ImageLayout.width(value.toLongOrNull()))
			"align" -> layout = layout.copy(align = ImageAlign.fromKey(value))
		}
	}
	return layout
}

// The id and the settings after its `?`, empty when there are none.
private fun splitImageReference(reference: String): Pair<Int, String>? {
	val source = if (reference.length >= 2 && reference.first() == '<' && reference.last() == '>') {
		reference.substring(1, reference.length - 1)
	} else {
		reference
	}
	if (!source.startsWith(IMAGE_REFERENCE_PREFIX)) return null
	val rest = source.substring(IMAGE_REFERENCE_PREFIX.length)
	val digits = rest.substringBefore('?')
	val settings = rest.substringAfter('?', "")
	if (digits.isEmpty() || !digits.all { it in '0'..'9' }) return null
	if (!settings.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '=' || it == '&' }) return null
	return digits.toIntOrNull()?.let { it to settings }
}

/**
 * Every image id [markdown] refers to, each once, in the order they first appear: in images, angle-bracket
 * destinations, reference definitions (`[map]: hammer://image/3`), and code alike, as Hammer counts them. A
 * reference is `hammer://image/` and its digits where no letter, digit, `_`, `+`, `.`, or `-` comes just
 * before it and no letter, digit, or `_` just after, so `hammer://image/12x` names none. An id too large
 * for an Int names none either.
 *
 * An id can name an image since deleted, for which `image.get` fails as `NotFound`:
 *
 * ```
 * val images = findImageIds(markdown).mapNotNull { id ->
 * 	try {
 * 		Hammer.image.get(request.project, id)
 * 	} catch (e: OperationException) {
 * 		if (e.kind == "NotFound") null else throw e
 * 	}
 * }
 * ```
 */
fun findImageIds(markdown: String): Set<Int> {
	val ids = linkedSetOf<Int>()
	var at = markdown.indexOf(IMAGE_REFERENCE_PREFIX)
	while (at >= 0) {
		val start = at + IMAGE_REFERENCE_PREFIX.length
		var end = start
		while (end < markdown.length && markdown[end] in '0'..'9') end++
		val bounded = (at == 0 || !isImageReferenceLead(markdown[at - 1])) &&
			(end == markdown.length || !isAsciiWordChar(markdown[end]))
		if (end > start && bounded) markdown.substring(start, end).toIntOrNull()?.let(ids::add)
		at = markdown.indexOf(IMAGE_REFERENCE_PREFIX, end)
	}
	return ids
}

/**
 * The image a reference names, as [parseImageReference] reads it, with its bytes: `image.get`, which
 * the manifest must ask for. Throws [OperationException] of kind `InvalidInput` for a reference that
 * names no image, and as `image.get` does for one not in [project].
 */
fun getImage(project: String, reference: String): ImageContent {
	val id = parseImageReference(reference) ?: throw OperationException("InvalidInput", "Not an image reference: $reference")
	return Hammer.image.get(project, id)
}

private fun isAsciiWordChar(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_'

private fun isImageReferenceLead(c: Char): Boolean = isAsciiWordChar(c) || c == '+' || c == '.' || c == '-'
