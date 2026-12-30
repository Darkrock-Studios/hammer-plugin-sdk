package hammer

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import kotlin.io.encoding.Base64

/**
 * A stand-in for Hammer in JVM tests: [operations] answer calls by name, each given the input and returning
 * the output. An operation with no handler fails as `NotFound`; a handler throws [OperationException] to
 * fail.
 *
 * ```
 * val fake = FakeHammerHost(mapOf("scene.read" to { input -> buildJsonObject { put("markdown", "Rain.") } }))
 * host = fake
 * report(request)
 * assertEquals(listOf("Counting Storm"), fake.progress.map { it["message"]!!.jsonPrimitive.content })
 * ```
 *
 * Operations that carry bytes, as `"bytes"` in their descriptor says, answer from [bytesInput] or
 * [bytesOutput], which are looked up before [operations]. A [bytesInput] handler is given the input without
 * `content` and the bytes, sent raw or as base64 `content`; both, or neither, fail as `InvalidInput`. A
 * [bytesOutput] handler returns the bytes, which come back raw after an output of `{}`: only [callBytes]
 * reads them, and [callJson] throws [IllegalStateException]. Bytes sent to any other operation fail as
 * `InvalidInput`.
 *
 * ```
 * host = FakeHammerHost(bytesOutput = mapOf("image.bytes" to { input -> mapImage }))
 * assertContentEquals(mapImage, Hammer.image.bytes("Rain", id = 5))
 * ```
 *
 * Resources are read from [resourceDirectory], by default the plugin's own `resources/`, since Gradle runs
 * tests in the project's directory. One outside it, or empty, is null, as in Hammer.
 *
 * [services] answer [serverRequest] and [hammer.languagetool.LanguageTool] by the service's name. One with
 * no handler fails as [NotPermitted][ServerErrorKind.NotPermitted], and a handler throws [ServerException]
 * to fail; for a kind made from a status, such as [RateLimited][ServerErrorKind.RateLimited], it returns
 * that status instead. As in Hammer, a method other than `GET` or `POST` fails as
 * [Invalid][ServerErrorKind.Invalid], as does a path that is not segments of letters, digits, `.`, `_`, and
 * `-`, each after a `/`, or has a `.` or `..` segment; and headers other than `Content-Type` and `Accept`
 * are dropped.
 *
 * ```
 * val fake = FakeHammerHost(services = mapOf("languagetool" to { _ -> ServerResponse(200, reply) }))
 * host = fake
 * LanguageTool.check(CheckRequest(text, language = "en-US"))
 * assertEquals("/v2/check", fake.serviceCalls.single().path)
 * ```
 */
class FakeHammerHost(
	private val operations: Map<String, (JsonObject) -> JsonElement> = emptyMap(),
	private val resourceDirectory: File = File("resources"),
	private val services: Map<String, (ServiceCall) -> ServerResponse> = emptyMap(),
	private val bytesInput: Map<String, (JsonObject, ByteArray) -> JsonElement> = emptyMap(),
	private val bytesOutput: Map<String, (JsonObject) -> ByteArray> = emptyMap(),
) : HammerHost {
	/** The plugin's cache by key, to fill before a call or read after it. */
	val cache = mutableMapOf<String, ByteArray>()
	/** Every log line with its level, in order. */
	val logged = mutableListOf<Pair<LogLevel, String>>()
	/** Every progress report, `{"fraction": ..., "message": ...}`, in order. */
	val progress = mutableListOf<JsonObject>()
	/** Every request to a service, in order, failed ones included. */
	val serviceCalls = mutableListOf<ServiceCall>()

	// Hammer always sends an output's bytes raw, which a reply read as text alone cannot hold.
	override fun dispatch(request: String): String {
		val reply = dispatchBytes(request, null)
		check(reply.body == null) {
			"${json.parseToJsonElement(request).jsonObject["operation"]} replies with bytes: call it with callBytes"
		}
		return reply.json
	}

	override fun dispatchBytes(request: String, body: ByteArray?): BytesReply {
		val parsed = json.parseToJsonElement(request).jsonObject
		val name = parsed.getValue("operation").jsonPrimitive.content
		val input = parsed["input"] as? JsonObject ?: JsonObject(emptyMap())
		return try {
			val takes = bytesInput[name]
			val gives = bytesOutput[name]
			when {
				takes != null -> BytesReply(output(takes(JsonObject(input - "content"), content(name, input, body))), null)
				gives != null -> {
					if (body != null) throw OperationException("InvalidInput", "$name takes no bytes")
					BytesReply(output(JsonObject(emptyMap())), gives(input))
				}
				else -> {
					val handler = operations[name] ?: throw OperationException("NotFound", "No operation $name")
					if (body != null) throw OperationException("InvalidInput", "$name takes no bytes")
					BytesReply(output(handler(input)), null)
				}
			}
		} catch (e: OperationException) {
			val error = buildJsonObject {
				putJsonObject("error") {
					put("kind", e.kind)
					put("message", e.message)
				}
			}
			BytesReply(error.toString(), null)
		}
	}

	override fun cacheGet(key: ByteArray): ByteArray? = cache[key.decodeToString()]

	override fun cacheSet(key: ByteArray, value: ByteArray) {
		if (value.isEmpty()) cache.remove(key.decodeToString()) else cache[key.decodeToString()] = value
	}

	// Only paths inside the directory, as Hammer only has the files under resources/.
	override fun resource(name: String): ByteArray? {
		if (name.split('/').any { it.isEmpty() || it == "." || it == ".." || '\\' in it }) return null
		return File(resourceDirectory, name).takeIf { it.isFile }?.readBytes()?.takeIf { it.isNotEmpty() }
	}

	override fun serverRequest(request: String, body: ByteArray?): String {
		val parsed = json.parseToJsonElement(request).jsonObject
		val call = ServiceCall(
			service = parsed.getValue("service").jsonPrimitive.content,
			method = parsed.getValue("method").jsonPrimitive.content.uppercase(),
			path = parsed.getValue("path").jsonPrimitive.content,
			headers = parsed["headers"]?.jsonObject.orEmpty()
				.filterKeys { name -> SERVER_HEADERS.any { it.equals(name, ignoreCase = true) } }
				.mapValues { it.value.jsonPrimitive.content },
			body = body,
		)
		serviceCalls += call
		val reply = try {
			val handler = services[call.service]
				?: throw ServerException(ServerErrorKind.NotPermitted, "The manifest doesn't name ${call.service}")
			val dotSegment = call.path.split('/').any { it == "." || it == ".." }
			if (call.method !in SERVER_METHODS || !SERVER_PATH.matches(call.path) || dotSegment) {
				throw ServerException(ServerErrorKind.Invalid, "Refused ${call.method} ${call.path}")
			}
			val response = handler(call)
			buildJsonObject {
				put("status", response.status)
				put("body", response.body)
			}
		} catch (e: ServerException) {
			buildJsonObject {
				put("error", e.kind.wire ?: ServerErrorKind.Invalid.wire)
				put("message", e.message)
			}
		}
		return reply.toString()
	}

	override fun log(level: LogLevel, message: String) {
		logged += level to message
	}

	override fun progress(report: String) {
		progress += json.parseToJsonElement(report).jsonObject
	}
}

private fun output(value: JsonElement) = buildJsonObject { put("output", value) }.toString()

// An operation taking bytes has them raw after the request or, from a JSON-only caller, as base64 content.
private fun content(name: String, input: JsonObject, body: ByteArray?): ByteArray {
	val content = input["content"]
	if (body != null) {
		if (content != null) throw OperationException("InvalidInput", "$name takes its bytes raw or as content, not both")
		return body
	}
	val text = (content as? JsonPrimitive)?.takeIf { it.isString }?.content
		?: throw OperationException("InvalidInput", "$name needs its bytes, raw or as content")
	return try {
		Base64.decode(text)
	} catch (e: IllegalArgumentException) {
		throw OperationException("InvalidInput", "$name's content is not base64")
	}
}

// What Hammer allows a request to a service: the same checks as its own.
private val SERVER_METHODS = setOf("GET", "POST")
private val SERVER_PATH = Regex("(/[A-Za-z0-9._-]+)+")
private val SERVER_HEADERS = listOf("Content-Type", "Accept")

/**
 * A request a plugin sent to a service on the sync server, as [FakeHammerHost] received it: the [service]'s
 * name, the [method] in upper case, the [path] under the service, only the [headers] Hammer would send, and
 * the [body], null when there is none.
 */
class ServiceCall(
	val service: String,
	val method: String,
	val path: String,
	val headers: Map<String, String>,
	val body: ByteArray?,
) {
	/** [body] as UTF-8 text, or null when there is none. */
	val bodyText: String? get() = body?.decodeToString()
}
