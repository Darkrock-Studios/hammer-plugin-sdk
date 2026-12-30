@file:OptIn(ExperimentalWasmInterop::class)

package hammer

import kotlin.wasm.ExperimentalWasmInterop
import kotlin.wasm.WasmImport
import kotlinx.serialization.decodeFromString

/**
 * The `export` export's body: [render] returns the file's bytes, or for a format whose manifest entry sets
 * `output = "archive"`, an [ExportArchive]'s `toJson().encodeToByteArray()`. See [run] for how to write an
 * export.
 */
fun exporter(render: (ExportRequest) -> ByteArray): Int = runBytes { render(json.decodeFromString(inputText())) }

/**
 * The `action` export's body: [handle] returns the reply, or null for an empty one, which ends the action
 * without a word or, after a change call ([ActionReply.Field.onChange]), leaves the page as it was. One
 * export runs every action of the manifest:
 *
 * ```
 * @WasmExport
 * fun action(): Int = action { request ->
 * 	when (request.action) {
 * 		"greet" -> greet(request)
 * 		else -> null
 * 	}
 * }
 * ```
 */
fun action(handle: (ActionRequest) -> ActionReply?): Int = run { handle(json.decodeFromString(inputText()))?.toJson().orEmpty() }

/**
 * The `diagnose` export's body: [check] returns the issues in the request's paragraphs, which
 * [diagnoseReply] writes.
 */
fun diagnose(check: (DiagnoseRequest) -> List<Diagnostic>): Int = run {
	val request = json.decodeFromString<DiagnoseRequest>(inputText())
	diagnoseReply(request.paragraphs, check(request))
}

/** The `command` export's body: [answer] returns the line to write to standard output, or null for none. */
fun command(answer: (CommandRequest) -> String?): Int = run { answer(json.decodeFromString(inputText())).orEmpty() }

/**
 * Runs an export's body: writes its output and returns 0, or on failure writes the exception's message,
 * which is what the user sees, and returns 1. It catches any [Throwable], so even `TODO()` reports its
 * message.
 *
 * [exporter], [action], [diagnose], and [command] are built on it; call it directly only for an export that
 * reads its own [input]. A plugin has at most one export of each kind: a top-level function in its own
 * `wasmWasiMain`, marked `@WasmExport`, named `export`, `action`, `diagnose`, or `command`, taking nothing
 * and returning Int. JVM tests cannot call it, so test the function it wraps.
 *
 * ```
 * @WasmExport
 * fun export(): Int = exporter { helloExport(it).encodeToByteArray() }
 *
 * @WasmExport
 * fun diagnose(): Int = diagnose(::findVery)
 *
 * @WasmExport
 * fun command(): Int = command(::helloCommand)
 * ```
 */
fun run(body: () -> String): Int = runBytes { body().encodeToByteArray() }

/** [run], for output that is not text. Sets [host] to the Extism host, whatever it was before. */
fun runBytes(body: () -> ByteArray): Int {
	host = ExtismHost
	val output = try {
		body()
	} catch (e: Throwable) {
		// The call fails either way; this way the user sees why, even for an Error such as TODO()'s.
		errorSet(toKernel((e.message ?: e.toString()).encodeToByteArray()))
		return 1
	}
	outputSet(toKernel(output), output.size.toLong())
	return 0
}

/** The call's raw input. [exporter], [action], [diagnose], and [command] read it as their request. */
fun input(): ByteArray = readKernel(inputLength().toInt(), ::inputLoadU64, ::inputLoadU8)

/** The call's raw input as UTF-8 text, with anything malformed replaced. */
fun inputText(): String = readKernelText(inputLength().toInt(), ::inputLoadU64, ::inputLoadU8)

private object ExtismHost : HammerHost {
	override fun dispatch(request: String): String {
		val requestHandle = toKernel(request.encodeToByteArray())
		val replyHandle = hammerDispatch(requestHandle)
		free(requestHandle)
		return fromKernelText(replyHandle).also { free(replyHandle) }
	}

	// One copy each way: the request's JSON and body go straight into one kernel block, and the reply's
	// body comes straight out of its own.
	override fun dispatchBytes(request: String, body: ByteArray?): BytesReply {
		val json = request.encodeToByteArray()
		val requestHandle = alloc(messageSize(json, body))
		storeMessage(requestHandle, json, body, ::storeU64, ::storeU8)
		val replyHandle = hammerDispatch(requestHandle)
		free(requestHandle)
		val reply = readMessage(length(replyHandle).toInt(), { loadU64(replyHandle + it) }, { loadU8(replyHandle + it) })
		free(replyHandle)
		return reply
	}

	override fun cacheGet(key: ByteArray): ByteArray? {
		val keyHandle = toKernel(key)
		val value = hammerCacheGet(keyHandle)
		free(keyHandle)
		if (value == 0L) return null
		return fromKernel(value).also { free(value) }
	}

	override fun cacheSet(key: ByteArray, value: ByteArray) {
		val keyHandle = toKernel(key)
		val valueHandle = if (value.isEmpty()) 0L else toKernel(value)
		hammerCacheSet(keyHandle, valueHandle)
		free(keyHandle)
		if (valueHandle != 0L) free(valueHandle)
	}

	override fun resource(name: String): ByteArray? {
		val nameHandle = toKernel(name.encodeToByteArray())
		val value = hammerResource(nameHandle)
		free(nameHandle)
		if (value == 0L) return null
		return fromKernel(value).also { free(value) }
	}

	override fun serverRequest(request: String, body: ByteArray?): String? {
		val requestHandle = toKernel(request.encodeToByteArray())
		val bodyHandle = if (body == null || body.isEmpty()) 0L else toKernel(body)
		val reply = hammerServerRequest(requestHandle, bodyHandle)
		free(requestHandle)
		if (bodyHandle != 0L) free(bodyHandle)
		if (reply == 0L) return null
		return fromKernelText(reply).also { free(reply) }
	}

	override fun progress(report: String) {
		val handle = toKernel(report.encodeToByteArray())
		hammerProgress(handle)
		free(handle)
	}

	override fun log(level: LogLevel, message: String) {
		val handle = toKernel(message.encodeToByteArray())
		when (level) {
			LogLevel.Info -> logInfo(handle)
			LogLevel.Warn -> logWarn(handle)
			LogLevel.Error -> logError(handle)
		}
		free(handle)
	}
}

// Extism's kernel keeps the call's input, output, and any memory passed to or from Hammer. Offsets are
// into the kernel's memory, not the module's.

@WasmImport("extism:host/env", "input_length")
private external fun inputLength(): Long

@WasmImport("extism:host/env", "input_load_u8")
private external fun inputLoadU8(index: Long): Int

@WasmImport("extism:host/env", "input_load_u64")
private external fun inputLoadU64(index: Long): Long

@WasmImport("extism:host/env", "alloc")
private external fun alloc(length: Long): Long

@WasmImport("extism:host/env", "free")
private external fun free(offset: Long)

@WasmImport("extism:host/env", "length")
private external fun length(offset: Long): Long

@WasmImport("extism:host/env", "load_u8")
private external fun loadU8(offset: Long): Int

@WasmImport("extism:host/env", "load_u64")
private external fun loadU64(offset: Long): Long

@WasmImport("extism:host/env", "store_u8")
private external fun storeU8(offset: Long, value: Int)

@WasmImport("extism:host/env", "store_u64")
private external fun storeU64(offset: Long, value: Long)

@WasmImport("extism:host/env", "output_set")
private external fun outputSet(offset: Long, length: Long)

@WasmImport("extism:host/env", "error_set")
private external fun errorSet(offset: Long)

@WasmImport("extism:host/env", "log_info")
private external fun logInfo(offset: Long)

@WasmImport("extism:host/env", "log_warn")
private external fun logWarn(offset: Long)

@WasmImport("extism:host/env", "log_error")
private external fun logError(offset: Long)

@WasmImport("extism:host/user", "hammer_dispatch")
private external fun hammerDispatch(request: Long): Long

@WasmImport("extism:host/user", "hammer_progress")
private external fun hammerProgress(report: Long)

@WasmImport("extism:host/user", "hammer_resource")
private external fun hammerResource(name: Long): Long

@WasmImport("extism:host/user", "hammer_cache_get")
private external fun hammerCacheGet(key: Long): Long

@WasmImport("extism:host/user", "hammer_cache_set")
private external fun hammerCacheSet(key: Long, value: Long)

@WasmImport("extism:host/user", "hammer_server_request")
private external fun hammerServerRequest(request: Long, body: Long): Long

private fun toKernel(bytes: ByteArray): Long =
	alloc(bytes.size.toLong()).also { storeKernel(it, bytes, ::storeU64, ::storeU8) }

private fun fromKernel(offset: Long): ByteArray =
	readKernel(length(offset).toInt(), { loadU64(offset + it) }, { loadU8(offset + it) })

private fun fromKernelText(offset: Long): String =
	readKernelText(length(offset).toInt(), { loadU64(offset + it) }, { loadU8(offset + it) })
