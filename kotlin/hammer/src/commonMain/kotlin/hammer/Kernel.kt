package hammer

// Extism's kernel holds the memory passed between a plugin and Hammer. These read and write it through
// the load and store functions they are given, which the Wasm exports pass the kernel's imports to, so
// the framing here also runs on a plain ByteArray in JVM tests. Inline, so each load and store is a
// direct call.

/** Stores [bytes] at [offset], eight at a time. */
internal inline fun storeKernel(
	offset: Long,
	bytes: ByteArray,
	storeU64: (Long, Long) -> Unit,
	storeU8: (Long, Int) -> Unit,
) {
	var at = 0
	while (at + 8 <= bytes.size) {
		var word = 0L
		for (i in 7 downTo 0) word = (word shl 8) or (bytes[at + i].toLong() and 0xFF)
		storeU64(offset + at, word)
		at += 8
	}
	while (at < bytes.size) {
		storeU8(offset + at, bytes[at].toInt())
		at++
	}
}

/** The size of a dispatch message of [json] and [body], with the 0x00 between them when there is a body. */
internal fun messageSize(json: ByteArray, body: ByteArray?): Long =
	json.size.toLong() + if (body == null) 0 else 1 + body.size

/** Stores a dispatch message of [json], then, when [body] is not null, 0x00 and [body], at [offset]. */
internal inline fun storeMessage(
	offset: Long,
	json: ByteArray,
	body: ByteArray?,
	storeU64: (Long, Long) -> Unit,
	storeU8: (Long, Int) -> Unit,
) {
	storeKernel(offset, json, storeU64, storeU8)
	if (body == null) return
	storeU8(offset + json.size, 0)
	storeKernel(offset + json.size + 1, body, storeU64, storeU8)
}

/**
 * Reads a dispatch message of [size] bytes: its JSON, up to the first 0x00, and the body after it, or
 * null when there is no 0x00. JSON never holds a raw 0x00, and a body's JSON is small, so it is found
 * by scanning from the start.
 */
internal inline fun readMessage(size: Int, loadU64: (Long) -> Long, loadU8: (Long) -> Int): BytesReply {
	val end = jsonEnd(size, loadU64, loadU8)
	val text = readKernelText(end, loadU64, loadU8)
	if (end == size) return BytesReply(text, null)
	val from = end + 1L
	return BytesReply(text, readKernel(size - end - 1, { loadU64(from + it) }, { loadU8(from + it) }))
}

/** The index of the first 0x00 in the [size] bytes, or [size] when there is none. */
internal inline fun jsonEnd(size: Int, loadU64: (Long) -> Long, loadU8: (Long) -> Int): Int {
	var at = 0
	while (at + 8 <= size) {
		val word = loadU64(at.toLong())
		// Nonzero only when some byte of the word is 0x00.
		if ((word - LOW_BITS) and word.inv() and HIGH_BITS != 0L) break
		at += 8
	}
	while (at < size && loadU8(at.toLong()) != 0) at++
	return at
}

internal const val LOW_BITS = 0x0101010101010101L

internal inline fun readKernel(size: Int, loadU64: (Long) -> Long, loadU8: (Long) -> Int): ByteArray {
	val bytes = ByteArray(size)
	var at = 0
	while (at + 8 <= size) {
		var word = loadU64(at.toLong())
		for (i in 0 until 8) {
			bytes[at + i] = word.toByte()
			word = word ushr 8
		}
		at += 8
	}
	while (at < size) {
		bytes[at] = loadU8(at.toLong()).toByte()
		at++
	}
	return bytes
}

// Kotlin's own UTF-8 decoding costs more than the copy itself in the interpreter, so text is read
// from the kernel into a String directly, eight ASCII bytes at a time. Text that is not well-formed
// goes through Kotlin's decoder, which replaces what is malformed.

internal const val HIGH_BITS = -0x7F7F7F7F7F7F7F80L // 0x8080808080808080

internal inline fun readKernelText(size: Int, loadU64: (Long) -> Long, loadU8: (Long) -> Int): String {
	val chars = CharArray(size)
	var count = 0
	var codePoint = 0
	var pending = 0
	var least = 0
	var wellFormed = true
	var at = 0
	read@ while (at < size) {
		val whole = at + 8 <= size
		var word = if (whole) loadU64(at.toLong()) else loadU8(at.toLong()).toLong()
		if (whole && pending == 0 && word and HIGH_BITS == 0L) {
			for (i in 0 until 8) {
				chars[count++] = (word and 0x7F).toInt().toChar()
				word = word ushr 8
			}
			at += 8
			continue
		}
		for (i in 0 until if (whole) 8 else 1) {
			val byte = (word and 0xFF).toInt()
			word = word ushr 8
			if (pending == 0) {
				when {
					byte < 0x80 -> chars[count++] = byte.toChar()
					byte in 0xC2..0xDF -> { codePoint = byte and 0x1F; pending = 1; least = 0x80 }
					byte in 0xE0..0xEF -> { codePoint = byte and 0x0F; pending = 2; least = 0x800 }
					byte in 0xF0..0xF4 -> { codePoint = byte and 0x07; pending = 3; least = 0x10000 }
					else -> { wellFormed = false; break@read }
				}
				continue
			}
			if (byte and 0xC0 != 0x80) { wellFormed = false; break@read }
			codePoint = (codePoint shl 6) or (byte and 0x3F)
			if (--pending > 0) continue
			if (codePoint < least || codePoint in 0xD800..0xDFFF || codePoint > 0x10FFFF) { wellFormed = false; break@read }
			if (codePoint < 0x10000) {
				chars[count++] = codePoint.toChar()
			} else {
				chars[count++] = (0xD7C0 + (codePoint shr 10)).toChar()
				chars[count++] = (0xDC00 or (codePoint and 0x3FF)).toChar()
			}
		}
		at += if (whole) 8 else 1
	}
	if (!wellFormed || pending > 0) return readKernel(size, loadU64, loadU8).decodeToString()
	return chars.concatToString(0, count)
}
