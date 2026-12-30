package hammer

/**
 * What the kit reaches Hammer through. Inside Hammer it is the Extism host; in a JVM test, set [host] to a
 * `FakeHammerHost` so plugin code runs without Wasm, or to your own for what the fake does not do, such as
 * replying with raw JSON:
 *
 * ```
 * host = object : HammerHost {
 * 	override fun dispatch(request: String) = """{"output":{"markdown":"Rain."}}"""
 * 	override fun cacheGet(key: ByteArray): ByteArray? = null
 * 	override fun cacheSet(key: ByteArray, value: ByteArray) = Unit
 * 	override fun log(level: LogLevel, message: String) = Unit
 * }
 * ```
 */
interface HammerHost {
	/**
	 * Hammer's reply JSON to [request], `{"operation": ..., "input": ...}`: `{"output": ...}` or
	 * `{"error": {"kind": ..., "message": ...}}`.
	 */
	fun dispatch(request: String): String

	/**
	 * Hammer's reply to [request] sent with [body] raw after it, or with none when null: the reply's JSON
	 * and the bytes after it, null when it has none. By default it calls [dispatch], and throws
	 * [IllegalStateException] for a [body]. Hammer before 4.1 fails a request with a body as
	 * `InvalidInput`.
	 */
	fun dispatchBytes(request: String, body: ByteArray?): BytesReply {
		check(body == null) { "This Hammer host cannot send bytes" }
		return BytesReply(dispatch(request), null)
	}

	/** The value cached under [key], or null when there is none. */
	fun cacheGet(key: ByteArray): ByteArray?

	/** Stores [value] under [key]; an empty value removes it. */
	fun cacheSet(key: ByteArray, value: ByteArray)

	/** Writes [message] to the log at [level]. */
	fun log(level: LogLevel, message: String)

	/** Reports an action's progress, `{"fraction": ..., "message": ...}`; does nothing by default. */
	fun progress(report: String) {}

	/**
	 * A file from the package's `resources/`, or null when there is none by that name, or it is empty; null
	 * by default.
	 */
	fun resource(name: String): ByteArray? = null

	/**
	 * Hammer's reply JSON to a request to a service on the sync server,
	 * `{"service", "method", "path", "headers"}`, with [body] or none: `{"status", "body"}` or
	 * `{"error", "message"}`, or null for no reply; null by default.
	 */
	fun serverRequest(request: String, body: ByteArray?): String? = null
}

/** A reply to [HammerHost.dispatchBytes]: its JSON, and the bytes after it, or null when it has none. */
class BytesReply(val json: String, val body: ByteArray?)

/** A log line's level, as [HammerHost.log] is given it. */
enum class LogLevel { Info, Warn, Error }

/**
 * The host the kit uses. Hammer's exports set it; tests set it themselves. Until it is set, operations, the
 * cache, and the log throw [IllegalStateException] with `No Hammer host: in a test, set hammer.host to a
 * FakeHammerHost`; [progress] does nothing, [resource] gives null, and [serverRequest] throws
 * [ServerException].
 */
var host: HammerHost = NoHost

private object NoHost : HammerHost {
	private fun missing(): Nothing = error("No Hammer host: in a test, set hammer.host to a FakeHammerHost")

	override fun dispatch(request: String): String = missing()

	override fun cacheGet(key: ByteArray): ByteArray = missing()

	override fun cacheSet(key: ByteArray, value: ByteArray): Unit = missing()

	override fun log(level: LogLevel, message: String): Unit = missing()
}
