package hammer.languagetool

import hammer.ServerErrorKind
import hammer.ServerException
import hammer.ServerResponse
import hammer.formEncode
import hammer.json
import hammer.serverRequest
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.DeserializationStrategy

/**
 * LanguageTool on the user's sync server: the `languagetool` service, which forwards to the LanguageTool
 * server its admin set up. The manifest names it under `permissions.hammerServer`:
 *
 * ```toml
 * [permissions]
 * hammerServer = ["languagetool"]
 * ```
 *
 * A failure throws [ServerException]. Send several paragraphs in one check, and cache what comes back,
 * rather than checking each every time.
 *
 * ```
 * val checked = LanguageTool.check(CheckRequest(text, language = request.language ?: "auto"))
 * checked.matches.map {
 * 	Diagnostic(paragraph, it.offset, it.end, it.message, it.replacements.map { fix -> Fix(fix.value) })
 * }
 * ```
 */
object LanguageTool {
	/** The service's name, as the manifest and [serverRequest] take it. */
	const val SERVICE = "languagetool"
	/** The path [check] sends to. */
	const val CHECK_PATH = "/v2/check"
	/** The path [languages] reads. */
	const val LANGUAGES_PATH = "/v2/languages"

	/**
	 * The most bytes a check's encoded form may be on a sync server left at its defaults; an admin may
	 * allow more. Encoding can triple text that isn't ASCII, so keep a check's text to about 30,000 bytes.
	 */
	const val DEFAULT_MAX_REQUEST_BYTES = 100_000

	/**
	 * Checks [request]'s text on the sync server's LanguageTool, as a form `POST` to [CHECK_PATH]. A status
	 * other than success throws its [ServerResponse.error], and a body that can't be read throws
	 * [ServerException] of kind [Invalid][ServerErrorKind.Invalid].
	 */
	fun check(request: CheckRequest): CheckResponse {
		val headers = mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json")
		return parse(serverRequest(SERVICE, "POST", CHECK_PATH, headers, request.form().encodeToByteArray()), CheckResponse.serializer())
	}

	/** The languages the sync server's LanguageTool checks. Fails as [check] does. */
	fun languages(): List<Language> = parse(
		serverRequest(SERVICE, "GET", LANGUAGES_PATH, mapOf("Accept" to "application/json")),
		ListSerializer(Language.serializer()),
	)

	internal fun <T> parse(response: ServerResponse, deserializer: DeserializationStrategy<T>): T {
		response.error()?.let { throw it }
		return try {
			json.decodeFromString(deserializer, response.body)
		} catch (e: SerializationException) {
			throw ServerException(ServerErrorKind.Invalid, "LanguageTool's reply couldn't be read: ${e.message}")
		}
	}
}

/** How picky a check is. */
enum class Level {
	/** LanguageTool's usual checks. */
	Default,

	/** More checks of style and typography. */
	Picky,
}

/** A check of [text]. Rules and categories are LanguageTool's ids, such as `EN_A_VS_AN` or `TYPOS`. */
data class CheckRequest(
	/** The text to check. */
	val text: String,
	/**
	 * A language code such as `en-US`, or `auto` for LanguageTool to detect it; a blank one is sent as
	 * `auto`.
	 */
	val language: String = "auto",
	/** The user's first language, for rules about false friends. */
	val motherTongue: String? = null,
	/** With `auto`, the variants to prefer, such as `en-GB` and `de-AT`. */
	val preferredVariants: List<String> = emptyList(),
	/** Rules to turn on. */
	val enabledRules: List<String> = emptyList(),
	/** Rules to turn off. */
	val disabledRules: List<String> = emptyList(),
	/** Categories to turn on. */
	val enabledCategories: List<String> = emptyList(),
	/** Categories to turn off. */
	val disabledCategories: List<String> = emptyList(),
	/** Run only the enabled rules and categories, none of the rest. */
	val enabledOnly: Boolean = false,
	/** How picky the check is. */
	val level: Level = Level.Default,
) {
	/**
	 * The form LanguageTool reads, URL-encoded, without empty lists, a null [motherTongue], or
	 * [enabledOnly] and [level] at their defaults.
	 */
	fun form(): String {
		val fields = mutableListOf("text" to text, "language" to language.trim().ifEmpty { "auto" })
		motherTongue?.let { fields += "motherTongue" to it }
		listOf(
			"preferredVariants" to preferredVariants,
			"enabledRules" to enabledRules,
			"disabledRules" to disabledRules,
			"enabledCategories" to enabledCategories,
			"disabledCategories" to disabledCategories,
		).forEach { (name, values) -> if (values.isNotEmpty()) fields += name to values.joinToString(",") }
		if (enabledOnly) fields += "enabledOnly" to "true"
		if (level == Level.Picky) fields += "level" to "picky"
		return formEncode(fields)
	}
}

/** What a check found: the [language] it was made in, the [matches], in order, and any [warnings]. */
@Serializable
data class CheckResponse(
	val language: CheckedLanguage? = null,
	val matches: List<Match> = emptyList(),
	val warnings: Warnings = Warnings(),
)

/** What LanguageTool warns of about its own check. */
@Serializable
data class Warnings(
	/** LanguageTool stopped before the end of the text, as when a check takes too long. */
	val incompleteResults: Boolean = false,
)

/**
 * The language the text was checked in, by [name] and [code], and [detectedLanguage], the one LanguageTool
 * detected in it.
 */
@Serializable
data class CheckedLanguage(
	val name: String = "",
	val code: String = "",
	val detectedLanguage: DetectedLanguage? = null,
)

/**
 * The language LanguageTool detected in the text, by [name] and [code], and its [confidence] in it, null
 * when not given.
 */
@Serializable
data class DetectedLanguage(
	val name: String = "",
	val code: String = "",
	val confidence: Double? = null,
)

/**
 * A problem LanguageTool found. [offset] and [length] count UTF-16 units of the text checked, as a Kotlin
 * String does, so they index it directly, and [offset] and [end] go to a [hammer.Diagnostic] as they are.
 */
@Serializable
data class Match(
	/** What is wrong, at length. */
	val message: String = "",
	/** What is wrong, in brief. */
	val shortMessage: String = "",
	/** Where the match starts. */
	val offset: Int,
	/** How long the match is. */
	val length: Int,
	/** Suggestions for the matched text. */
	val replacements: List<Replacement> = emptyList(),
	/** Some of the text around the match. */
	val context: Context = Context(),
	/** The sentence the match is in. */
	val sentence: String = "",
	/** The rule that matched. */
	val rule: Rule = Rule(),
) {
	/** Where the match ends: [offset] + [length]. */
	val end: Int get() = offset + length

	/** The matched part of [text], the text that was checked; null when the match runs past its end. */
	fun textIn(text: String): String? = if (offset >= 0 && length >= 0 && end <= text.length) text.substring(offset, end) else null
}

/** A suggestion for the matched text: [value], with an optional [shortDescription] of it. */
@Serializable
data class Replacement(
	val value: String,
	val shortDescription: String? = null,
)

/** Some of the [text] around a match, with the match's [offset] and [length] in it. */
@Serializable
data class Context(
	val text: String = "",
	val offset: Int = 0,
	val length: Int = 0,
)

/** The LanguageTool rule behind a [Match]. */
@Serializable
data class Rule(
	/** The rule's id, such as `EN_A_VS_AN`, which a [CheckRequest] turns on or off. */
	val id: String = "",
	/** The id of the part of the rule that matched, when it has several. */
	val subId: String? = null,
	/** What the rule is about. */
	val description: String = "",
	/** Such as `misspelling`, `grammar`, `style`, `typographical`, or `register`. */
	val issueType: String = "",
	/** The category the rule is in. */
	val category: Category = Category(),
	/** Pages explaining the rule. */
	val urls: List<RuleUrl> = emptyList(),
)

/** A category of rules. */
@Serializable
data class Category(
	/**
	 * The category's id, such as `TYPOS`, `GRAMMAR`, `STYLE`, or `REDUNDANCY`, which a [CheckRequest] turns
	 * on or off.
	 */
	val id: String = "",
	/** The category's name. */
	val name: String = "",
)

/** A page explaining the rule, at [value]. */
@Serializable
data class RuleUrl(val value: String)

/** A language the sync server's LanguageTool checks. */
@Serializable
data class Language(
	/** The language's name. */
	val name: String,
	/** The language code, without the variant [longCode] has. */
	val code: String,
	/** The code with its variant, such as `en-US`, which a [CheckRequest] takes as its language. */
	val longCode: String,
)
