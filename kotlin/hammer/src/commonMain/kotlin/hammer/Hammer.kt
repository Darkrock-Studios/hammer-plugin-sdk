// Hammer's plugin kit for Kotlin/Wasm. See hammer-editor's docs/CLIENT-PLUGINS.md for the exports a
// plugin provides and the JSON each one is given; the request classes here are that JSON.
package hammer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The longest cache key, in UTF-8 bytes. */
const val CACHE_MAX_KEY = 1024
/** The largest cached value, in bytes: 1 MiB. */
const val CACHE_MAX_VALUE = 1024 * 1024

@PublishedApi
internal val json = Json { ignoreUnknownKeys = true }

/**
 * A failed operation, and why: [kind] is `NotFound`, `InvalidInput`, `PermissionDenied`, `Unauthorized`
 * (the sync server rejected the stored credentials), `Busy` (Hammer is busy with what the call needs, such
 * as a project that is syncing; try again shortly), or `Failed`. The user sees its message when it escapes
 * the plugin; an action can catch it and reply with errors to keep them on the page:
 *
 * ```
 * try {
 * 	rename(request)
 * } catch (e: OperationException) {
 * 	ActionReply(errors = mapOf("" to e.message.orEmpty()))
 * }
 * ```
 */
class OperationException(val kind: String, message: String) : Exception(message)

/**
 * Runs a Hammer operation the manifest has permission for: its output, or [JsonNull] when Hammer sends
 * none. Throws [OperationException] when it fails.
 */
fun callJson(operation: String, input: JsonElement): JsonElement = parseReply(dispatch(operation, input))

/**
 * [callJson]'s output as JSON text, unparsed: for passing a large output on as it is, which parsing and
 * printing again would make slow. Fails as [callJson] does.
 */
fun callJsonText(operation: String, input: JsonElement): String {
	val reply = dispatch(operation, input)
	return outputText(reply) ?: parseReply(reply).toString()
}

/**
 * Runs a Hammer operation whose output is bytes, such as `image.bytes`: the bytes Hammer sends raw after
 * its reply. Fails as [callJson] does, and as `Failed` when Hammer sends no bytes. Needs Hammer 4.1: check
 * `ops.list` first in a plugin that also runs on an older one, which fails it as `NotFound`.
 */
fun callBytes(operation: String, input: JsonElement): ByteArray {
	val reply = host.dispatchBytes(request(operation, input), null)
	parseReply(reply.json)
	return reply.body ?: throw OperationException("Failed", "$operation sent no bytes")
}

/**
 * Runs a Hammer operation that takes bytes, such as `image.add.bytes`, sending [bytes] raw after the
 * request in place of the input's `content`: its output, or [OperationException]. Needs Hammer 4.1: check
 * `ops.list` first in a plugin that also runs on an older one, which fails it as `InvalidInput`.
 */
fun callJson(operation: String, input: JsonElement, bytes: ByteArray): JsonElement =
	parseReply(host.dispatchBytes(request(operation, input), bytes).json)

private fun dispatch(operation: String, input: JsonElement): String = host.dispatch(request(operation, input))

private fun request(operation: String, input: JsonElement): String = buildJsonObject {
	put("operation", operation)
	put("input", input)
}.toString()

/**
 * The output in [reply] when it succeeded, without parsing it. A reply has one key, so the output runs
 * from `"output":` to the object's closing brace.
 */
private fun outputText(reply: String): String? {
	var at = skipSpace(reply, 0)
	if (at == reply.length || reply[at] != '{') return null
	at = skipSpace(reply, at + 1)
	if (!reply.startsWith(OUTPUT_KEY, at)) return null
	at = skipSpace(reply, at + OUTPUT_KEY.length)
	if (at == reply.length || reply[at] != ':') return null
	val start = skipSpace(reply, at + 1)
	var end = reply.lastIndexOf('}')
	while (end > start && reply[end - 1].isWhitespace()) end--
	return if (end > start) reply.substring(start, end) else null
}

private fun skipSpace(text: String, from: Int): Int {
	var at = from
	while (at < text.length && text[at].isWhitespace()) at++
	return at
}

private const val OUTPUT_KEY = "\"output\""

private fun parseReply(text: String): JsonElement {
	val reply = json.parseToJsonElement(text).jsonObject
	reply["error"]?.jsonObject?.let { error ->
		throw OperationException(
			error["kind"]?.jsonPrimitive?.contentOrNull ?: "Failed",
			error["message"]?.jsonPrimitive?.contentOrNull ?: "Failed",
		)
	}
	return reply["output"] ?: JsonNull
}

/**
 * Runs a Hammer operation and reads its output into a `T`, a `@Serializable` class. Unknown keys are
 * ignored, so it needs only the properties used. Fails as [callJson] does. Prefer [hammer.ops.Hammer]'s
 * typed functions; this is for an output type of your own.
 *
 * ```
 * @Serializable
 * class SceneText(val markdown: String)
 *
 * val text = call<SceneText>("scene.read", buildJsonObject {
 * 	put("project", request.project)
 * 	put("id", scene.id)
 * })
 * ```
 */
inline fun <reified T> call(operation: String, input: JsonElement): T =
	json.decodeFromJsonElement(callJson(operation, input))

/**
 * The value cached under [key], or null when there is none, as for a key over [CACHE_MAX_KEY] bytes.
 *
 * The cache is the plugin's own, kept by Hammer between calls and runs. Hammer may drop any value at any
 * time, and clears them all when the plugin is installed again or uninstalled. A call still running on the
 * old version during an install may write after the clear, so put a version in keys whose values' format
 * may change.
 */
fun cacheGet(key: String): ByteArray? {
	val keyBytes = key.encodeToByteArray()
	return if (keyBytes.size > CACHE_MAX_KEY) null else host.cacheGet(keyBytes)
}

/**
 * Caches [value] under [key], for [cacheGet]; an empty value removes it. False, storing nothing, when the
 * key is over [CACHE_MAX_KEY] bytes or the value over [CACHE_MAX_VALUE].
 */
fun cacheSet(key: String, value: ByteArray): Boolean {
	val keyBytes = key.encodeToByteArray()
	if (keyBytes.size > CACHE_MAX_KEY || value.size > CACHE_MAX_VALUE) return false
	host.cacheSet(keyBytes, value)
	return true
}

/**
 * Reads a file from the package's `resources/` by its path there, such as `words/en.txt`: null when the
 * package has none by that name, or it is empty. Hammer reads it from the package on every call, so keep
 * one you use often.
 */
fun resource(name: String): ByteArray? = host.resource(name)

/**
 * [resource] as UTF-8 text.
 *
 * ```
 * val tips = resourceText("tips.txt").orEmpty().lines().filter { it.isNotBlank() }
 * ```
 */
fun resourceText(name: String): String? = resource(name)?.decodeToString()

/**
 * Reports how far an action has got: [fraction] from 0 to 1 (clamped to it), or null when not known, and
 * [message], a line saying what it is doing. Hammer shows it while the action runs, with a Stop button.
 * When the user has stopped the run, the call does not return: the action ends there.
 *
 * ```
 * scenes.forEachIndexed { i, scene ->
 * 	progress(i.toDouble() / scenes.size, "Counting ${scene.name}")
 * 	count(scene)
 * }
 * ```
 */
fun progress(fraction: Double? = null, message: String? = null) {
	host.progress(
		buildJsonObject {
			fraction?.let { put("fraction", it.coerceIn(0.0, 1.0)) }
			message?.let { put("message", it) }
		}.toString(),
	)
}

/**
 * The `diagnose` export's reply for [diagnostics] in [paragraphs], at UTF-8 offsets. A diagnostic whose
 * `paragraph` is not an index into [paragraphs] is left out. A [Severity.Suggestion] is written as
 * `"severity": "suggestion"`; a [Severity.Error], Hammer's default, is not written. `diagnose` calls it;
 * call it in a test to check the offsets Hammer gets.
 */
fun diagnoseReply(paragraphs: List<String>, diagnostics: List<Diagnostic>): String = buildJsonObject {
	put("diagnostics", buildJsonArray {
		diagnostics.forEach { issue ->
			val paragraph = paragraphs.getOrNull(issue.paragraph) ?: return@forEach
			add(buildJsonObject {
				put("paragraph", issue.paragraph)
				put("start", utf8Offset(paragraph, issue.start))
				put("end", utf8Offset(paragraph, issue.end))
				put("message", issue.message)
				if (issue.severity == Severity.Suggestion) put("severity", "suggestion")
				put("fixes", buildJsonArray {
					issue.fixes.forEach { fix ->
						if (fix.label == null) {
							add(fix.replacement)
						} else {
							add(buildJsonObject {
								put("replacement", fix.replacement)
								put("label", fix.label)
							})
						}
					}
				})
			})
		}
	})
}.toString()

private fun utf8Offset(text: String, index: Int): Int {
	var bytes = 0
	var i = 0
	val end = index.coerceIn(0, text.length)
	while (i < end) {
		val c = text[i]
		bytes += when {
			c.code < 0x80 -> 1
			c.code < 0x800 -> 2
			c.isHighSurrogate() && i + 1 < text.length -> { i++; 4 }
			else -> 3
		}
		i++
	}
	return bytes
}

/** Writes a message to Hammer's log, at each function's level, as `Plugin '<id>': <message>`. */
object Log {
	/** Logs [message] as information. */
	fun info(message: String) = host.log(LogLevel.Info, message)

	/** Logs [message] as a warning. */
	fun warn(message: String) = host.log(LogLevel.Warn, message)

	/** Logs [message] as an error. */
	fun error(message: String) = host.log(LogLevel.Error, message)
}
