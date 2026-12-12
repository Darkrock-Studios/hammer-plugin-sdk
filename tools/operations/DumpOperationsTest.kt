package operations

import com.darkrockstudios.apps.hammer.operations.PLUGIN_WITHHELD_OPERATIONS
import com.darkrockstudios.apps.hammer.operations.core.OperationList
import com.darkrockstudios.apps.hammer.operations.core.coreOperations
import com.darkrockstudios.apps.hammer.operations.core.descriptor
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test

class DumpOperationsTest {
	private val docs = mutableMapOf<String, MutableMap<String, String>>()

	private companion object {
		/** The host's name for an object or enum type. */
		const val NAME_KEY = "x-name"

		/** The kit version an operation first shipped in. */
		const val SINCE_KEY = "x-since"
	}

	@Test
	fun dump() {
		File("src/commonMain/kotlin").walkTopDown().filter { it.extension == "kt" }.forEach { readDocs(it.readText()) }
		val ops = coreOperations().filter { it.name !in PLUGIN_WITHHELD_OPERATIONS }.sortedBy { it.name }.map { op ->
			val d = op.descriptor()
			d.copy(input = annotate(op.input.descriptor, d.input), output = annotate(op.output.descriptor, d.output))
		}
		val json = Json { prettyPrint = true }
		val list = json.encodeToJsonElement(OperationList.serializer(), OperationList(ops)).jsonObject
		val stamped = list.getValue("operations").jsonArray.map { stampSince(it.jsonObject) }
		File("build/operations.json").writeText(json.encodeToString(JsonObject(list + ("operations" to JsonArray(stamped)))))
	}

	/**
	 * Adds [SINCE_KEY] after the operation's scope: the SDK snapshot's value, or the kit version about to
	 * ship for an operation that snapshot lacks. dump-operations.sh puts both in ../sdk.
	 */
	private fun stampSince(op: JsonObject): JsonObject {
		val since = previousSince[op.getValue("name").jsonPrimitive.content] ?: JsonPrimitive(kitVersion)
		return JsonObject(op.entries.flatMap { (key, value) ->
			if (key == "scope") listOf(key to value, SINCE_KEY to since) else listOf(key to value)
		}.toMap())
	}

	private val previousSince: Map<String, JsonElement> by lazy {
		Json.parseToJsonElement(File("../sdk/operations.json").readText()).jsonObject.getValue("operations").jsonArray
			.mapNotNull { op -> op.jsonObject[SINCE_KEY]?.let { op.jsonObject.getValue("name").jsonPrimitive.content to it } }
			.toMap()
	}

	private val kitVersion: String by lazy { File("../sdk/kit-version").readText().trim() }

	private fun readDocs(source: String) {
		val header = Regex("""class\s+(\w+)\s*\(""")
		// A doc never runs past its own */, and annotations may sit on the field's line or above it.
		val field = Regex("""/\*\*((?:(?!\*/).)*)\*/\s*(?:@\w+(?:\([^)]*\))?\s*)*va[lr]\s+(\w+)""", RegexOption.DOT_MATCHES_ALL)
		header.findAll(source).forEach { match ->
			var depth = 1
			var i = match.range.last + 1
			while (i < source.length && depth > 0) {
				when (source[i]) { '(' -> depth++; ')' -> depth-- }
				i++
			}
			val params = source.substring(match.range.last + 1, i - 1)
			field.findAll(params).forEach { f ->
				val text = f.groupValues[1].lines().joinToString(" ") { it.trim().removePrefix("*").trim() }.trim()
				docs.getOrPut(match.groupValues[1]) { mutableMapOf() }[f.groupValues[2]] = text
			}
		}
	}

	@OptIn(ExperimentalSerializationApi::class)
	private fun annotate(desc: SerialDescriptor, schema: JsonObject): JsonObject {
		schema["anyOf"]?.let { any ->
			return JsonObject(schema + ("anyOf" to JsonArray(any.jsonArray.map {
				val o = it.jsonObject
				if (o["type"] == JsonPrimitive("null")) o else annotate(desc, o)
			})))
		}
		val owner = desc.serialName.removeSuffix("?").substringAfterLast('.')
		return when (desc.kind) {
			// Generated kits name their types after the host's.
			SerialKind.ENUM -> JsonObject(schema + (NAME_KEY to JsonPrimitive(owner)))
			PrimitiveKind.STRING -> when (owner) {
				"Instant" -> JsonObject(schema + ("format" to JsonPrimitive("date-time")))
				"LocalDate" -> JsonObject(schema + ("format" to JsonPrimitive("date")))
				else -> schema
			}
			PrimitiveKind.LONG -> JsonObject(schema + ("format" to JsonPrimitive("int64")))
			StructureKind.CLASS, StructureKind.OBJECT -> {
				val props = schema["properties"]?.jsonObject ?: return JsonObject(schema + (NAME_KEY to JsonPrimitive(owner)))
				val annotated = props.mapValues { (name, prop) ->
					val index = desc.getElementIndex(name)
					var p = if (index >= 0) annotate(desc.getElementDescriptor(index), prop.jsonObject) else prop.jsonObject
					docs[owner]?.get(name)?.let { p = JsonObject(p + ("description" to JsonPrimitive(it))) }
					p
				}
				JsonObject(schema + ("properties" to JsonObject(annotated)) + (NAME_KEY to JsonPrimitive(owner)))
			}
			StructureKind.LIST -> schema["items"]?.let {
				JsonObject(schema + ("items" to annotate(desc.getElementDescriptor(0), it.jsonObject)))
			} ?: schema
			StructureKind.MAP -> schema["additionalProperties"]?.let {
				if (it is JsonObject) JsonObject(schema + ("additionalProperties" to annotate(desc.getElementDescriptor(1), it))) else schema
			} ?: schema
			else -> schema
		}
	}
}
