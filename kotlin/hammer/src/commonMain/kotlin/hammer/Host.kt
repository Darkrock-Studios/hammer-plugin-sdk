package hammer

/**
 * What the kit reaches Hammer through. Inside Hammer it is the Extism host; in a JVM test, set [host]
 * to a [FakeHammerHost] (or your own) so plugin code runs without Wasm.
 */
interface HammerHost {
	/** Hammer's reply JSON to [request], `{"operation": ..., "input": ...}`. */
	fun dispatch(request: String): String

	/**
	 * Hammer's reply to [request] sent with [body] after it, or with none when null: the reply's JSON and
	 * the bytes after it, null when it has none. A host that cannot send a body only answers one without.
	 */
	fun dispatchBytes(request: String, body: ByteArray?): BytesReply {
		check(body == null) { "This Hammer host cannot send bytes" }
		return BytesReply(dispatch(request), null)
	}

	fun cacheGet(key: ByteArray): ByteArray?

	/** Stores [value] under [key]; an empty value removes it. */
	fun cacheSet(key: ByteArray, value: ByteArray)

	fun log(level: LogLevel, message: String)

	/** Reports an action's progress, `{"fraction": ..., "message": ...}`. */
	fun progress(report: String) {}

	/** A file from the package's `resources/`, or null when there is none by that name, or it is empty. */
	fun resource(name: String): ByteArray? = null

	/**
	 * Hammer's reply JSON to a request to a service on the sync server, `{"service", "method", "path",
	 * "headers"}`: `{"status", "body"}` or `{"error", "message"}`, or null for no reply.
	 */
	fun serverRequest(request: String, body: ByteArray?): String? = null
}

/** A reply to [HammerHost.dispatchBytes]: its JSON, and the bytes after it, or null when it has none. */
class BytesReply(val json: String, val body: ByteArray?)

enum class LogLevel { Info, Warn, Error }

/** The host the kit uses. Hammer's exports set it; tests set it themselves. */
var host: HammerHost = NoHost

private object NoHost : HammerHost {
	private fun missing(): Nothing = error("No Hammer host: in a test, set hammer.host to a FakeHammerHost")

	override fun dispatch(request: String): String = missing()

	override fun cacheGet(key: ByteArray): ByteArray = missing()

	override fun cacheSet(key: ByteArray, value: ByteArray): Unit = missing()

	override fun log(level: LogLevel, message: String): Unit = missing()
}
