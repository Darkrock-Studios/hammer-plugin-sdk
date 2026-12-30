package hammer.dokka

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.dokka.CoreExtensions
import org.jetbrains.dokka.DokkaConfiguration.DokkaSourceSet
import org.jetbrains.dokka.Timer
import org.jetbrains.dokka.base.DokkaBase
import org.jetbrains.dokka.base.generation.SingleModuleGeneration
import org.jetbrains.dokka.generation.Generation
import org.jetbrains.dokka.links.PointingToDeclaration
import org.jetbrains.dokka.links.TypeConstructor
import org.jetbrains.dokka.model.*
import org.jetbrains.dokka.model.doc.*
import org.jetbrains.dokka.model.properties.WithExtraProperties
import org.jetbrains.dokka.plugability.DokkaContext
import org.jetbrains.dokka.plugability.DokkaPlugin
import org.jetbrains.dokka.plugability.DokkaPluginApiPreview
import org.jetbrains.dokka.plugability.PluginApiPreviewAcknowledgement

/** Has Dokka write kotlin.json, a flat list of the module's symbols, which tools/kit_api/kotlin.py arranges. */
class JsonPlugin : DokkaPlugin() {
	@Suppress("unused")
	val json by extending {
		CoreExtensions.generation providing ::JsonGeneration override plugin<DokkaBase>().singleGeneration
	}

	@DokkaPluginApiPreview
	override fun pluginApiPreviewAcknowledgement() = PluginApiPreviewAcknowledgement
}

class JsonGeneration(private val context: DokkaContext) : Generation {
	override val generationName = "API JSON"

	override fun Timer.generate() {
		val steps = SingleModuleGeneration(context)
		val separate = steps.transformDocumentationModelBeforeMerge(steps.createDocumentationModels())
		val merged = checkNotNull(steps.mergeDocumentationModels(separate)) { "Dokka found nothing to document" }
		val module = steps.transformDocumentationModelAfterMerge(merged)
		val symbols = module.packages.flatMap { Symbols(it.packageName).apply { scope(it, "") }.found }
		context.configuration.outputDir.apply { mkdirs() }.resolve("kotlin.json")
			.writeText(Json.encodeToString(JsonArray.serializer(), JsonArray(symbols)))
	}
}

private class Symbols(private val packageName: String) {
	val found = mutableListOf<JsonObject>()

	/**
	 * Adds what [scope] declares under [path], its companion object's members as its own, and an extension's
	 * receiver in its id, as in `ActionRequest.input`.
	 */
	fun scope(scope: WithScope, path: String) {
		fun id(name: String) = if (path.isEmpty()) name else "$path.$name"
		fun id(callable: Callable, name: String) = id(receiver(callable) + name)
		val inInterface = scope is DInterface
		// What the compiler gives every enum.
		val stock = if (scope is DEnum) setOf("entries", "values", "valueOf") else emptySet()
		scope.properties.filterNot { it.name in stock }.forEach { add(id(it, it.name), "property", it, property(it, inInterface), it.sources) }
		scope.functions.filterNot { it.name in stock }.forEach { add(id(it, it.name), "function", it, function(it, inInterface), it.sources) }
		scope.classlikes.forEach { type ->
			val name = checkNotNull(type.name)
			val companion = type is DObject && path.isNotEmpty() && name == "Companion"
			if (!companion) add(id(name), "class", type, classlike(type), type.sources)
			if (type is DEnum) type.entries.forEach { add("${id(name)}.${it.name}", "entry", it, it.name, type.sources) }
			scope(type, if (companion) path else id(name))
		}
		(scope as? DPackage)?.typealiases?.forEach {
			val aliased = it.underlyingType.values.first()
			add(id(it.name), "typealias", it, "typealias ${it.name}${generics(it.generics)} = ${type(aliased)}", it.sources)
		}
	}

	private fun add(id: String, kind: String, symbol: Documentable, signature: String, sources: Map<DokkaSourceSet, DocumentableSource>) {
		if (extra<InheritedMember>(symbol) != null) return
		val (sourceSet, source) = sources.entries.first()
		val documentation = symbol.documentation.values.firstOrNull()?.children.orEmpty()
		found += buildJsonObject {
			put("id", id)
			put("kind", kind)
			put("package", packageName)
			put("file", source.path.replace('\\', '/').substringAfterLast('/'))
			put("line", source.computeLineNumber() ?: 0)
			put("sourceSet", sourceSet.displayName)
			put("extension", (symbol as? Callable)?.receiver != null)
			put("override", ExtraModifiers.KotlinOnlyModifiers.Override in modifiers(symbol))
			serialName(symbol)?.let { put("serialName", it) }
			put("signature", signature)
			put("doc", documentation.filterIsInstance<Description>().joinToString("\n\n") { markdown(it.root) }.trim())
			// Only the description and @property, which Dokka gives to the property, are read.
			documentation.filterNot { it is Description || it is Property }.firstOrNull()
				?.let { put("unread", it::class.simpleName) }
		}
	}

	private inline fun <reified T : Any> extra(symbol: Documentable): T? =
		(symbol as? WithExtraProperties<*>)?.extra?.allOfType<T>()?.firstOrNull()

	private fun modifiers(symbol: Documentable): Set<ExtraModifiers> =
		extra<AdditionalModifiers>(symbol)?.content?.values?.flatten().orEmpty().toSet()

	/** The modifiers written before [symbol], without `abstract` and `open` where they are the default. */
	private fun prefix(symbol: Documentable, inInterface: Boolean = false): String {
		val default = inInterface || symbol is DInterface || ExtraModifiers.KotlinOnlyModifiers.Override in modifiers(symbol)
		val inheritance = (symbol as? WithAbstraction)?.modifier?.values?.firstOrNull()?.name.orEmpty()
			.takeIf { it == "sealed" || !default && it in setOf("abstract", "open") }
		return (listOfNotNull(inheritance) + modifiers(symbol).map { it.name }.sorted()).joinToString("") { "$it " }
	}

	private fun serialName(symbol: Documentable): String? =
		extra<Annotations>(symbol)?.directAnnotations?.values?.flatten()
			?.firstOrNull { it.dri.classNames == "SerialName" }
			?.let { (it.params["value"] as? StringValue)?.value }

	private fun default(symbol: Documentable): String {
		val expression = extra<DefaultValue>(symbol)?.expression?.values?.firstOrNull() ?: return ""
		return " = " + when (expression) {
			is ComplexExpression -> expression.value
			is StringConstant -> "\"${expression.value}\""
			is IntegerConstant -> expression.value.toString()
			is BooleanConstant -> expression.value.toString()
			is DoubleConstant -> expression.value.toString()
			is FloatConstant -> "${expression.value}f"
			else -> error("${symbol.name} has a default value of ${expression::class.simpleName}")
		}
	}

	private fun parameters(parameters: List<DParameter>): String {
		val each = parameters.map { "${prefix(it)}${it.name}: ${type(it.type)}${default(it)}" }
		val line = each.joinToString(", ")
		return if (line.length <= 90) line else each.joinToString("", "\n") { "\t$it,\n" }
	}

	private fun generics(parameters: List<DTypeParameter>): String =
		if (parameters.isEmpty()) "" else parameters.joinToString(", ", "<", ">") { parameter ->
			val bounds = parameter.bounds.map(::type).filter { it != "Any?" }
			prefix(parameter) + projection(parameter.variantTypeParameter) + if (bounds.isEmpty()) "" else " : ${bounds.first()}"
		}

	private fun receiver(callable: Callable) = callable.receiver?.let { "${type(it.type)}." }.orEmpty()

	private fun function(function: DFunction, inInterface: Boolean): String {
		val generics = generics(function.generics).let { if (it.isEmpty()) it else "$it " }
		val returned = type(function.type).let { if (it == "Unit") "" else ": $it" }
		return "${prefix(function, inInterface)}fun $generics${receiver(function)}${function.name}(${parameters(function.parameters)})$returned"
	}

	private fun property(property: DProperty, inInterface: Boolean): String {
		val keyword = if (property.setter != null) "var" else "val"
		return "${prefix(property, inInterface)}$keyword ${receiver(property)}${property.name}: ${type(property.type)}${default(property)}"
	}

	private fun classlike(symbol: DClasslike): String {
		if (symbol is DEnum) return "enum class ${symbol.name} { ${symbol.entries.joinToString { it.name }} }"
		val keyword = when (symbol) {
			is DInterface -> "interface"
			is DObject -> "object"
			else -> "class"
		}
		val generics = generics((symbol as? WithGenerics)?.generics.orEmpty())
		val primary = (symbol as? WithConstructors)?.constructors?.firstOrNull { extra<PrimaryConstructorExtra>(it) != null }
		val properties = symbol.properties.associateBy { it.name }
		val constructor = primary?.parameters?.takeIf { it.isNotEmpty() }?.joinToString("", "(\n", ")") {
			val property = properties[it.name]?.let { p -> if (p.setter != null) "var " else "val " }.orEmpty()
			"\t$property${it.name}: ${type(it.type)}${default(it)},\n"
		}.orEmpty()
		val supertypes = (symbol as? WithSupertypes)?.supertypes?.values?.flatten().orEmpty()
			.map { type(it.typeConstructor) }.distinct()
			.let { if (it.isEmpty()) "" else " : ${it.joinToString()}" }
		return "${prefix(symbol)}$keyword ${symbol.name}$generics$constructor$supertypes"
	}

	private fun projection(projection: Projection): String = when (projection) {
		is Star -> "*"
		is Covariance<*> -> "out ${type(projection.inner)}"
		is Contravariance<*> -> "in ${type(projection.inner)}"
		is Variance<*> -> type(projection.inner)
		is Bound -> type(projection)
	}

	private fun type(bound: Bound): String = when (bound) {
		is Nullable -> type(bound.inner).let { if (bound.inner is FunctionalTypeConstructor) "($it)?" else "$it?" }
		is DefinitelyNonNullable -> "${type(bound.inner)} & Any"
		is TypeParameter -> bound.name
		is FunctionalTypeConstructor -> {
			val types = bound.projections.map { if (it is Variance<*>) type(it.inner) else projection(it) }
			val given = types.dropLast(1)
			val receiver = if (bound.isExtensionFunction) "${given.first()}." else ""
			"$receiver(${given.drop(if (bound.isExtensionFunction) 1 else 0).joinToString()}) -> ${types.last()}"
		}
		is GenericTypeConstructor -> bound.dri.classNames +
			if (bound.projections.isEmpty()) "" else bound.projections.joinToString(", ", "<", ">", transform = ::projection)
		is TypeAliased -> type(bound.typeAlias)
		is PrimitiveJavaType -> bound.name
		is UnresolvedBound -> bound.name
		is JavaObject -> "Any"
		Void -> "Unit"
		Dynamic -> "dynamic"
	}

	private fun markdown(tag: DocTag): String {
		fun children() = tag.children.joinToString("") { markdown(it) }
		return when (tag) {
			is Text -> tag.body + children()
			is CodeInline -> "`${children()}`"
			is CodeBlock -> "```${tag.params["lang"] ?: "kotlin"}\n${children().trim('\n')}\n```\n\n"
			// A parameter's name is a link too, to nowhere of its own.
			is DocumentationLink -> if (tag.dri.target != PointingToDeclaration) "`${children()}`" else {
				// An extension's ends in (), since its receiver may have a property of the same name.
				val receiver = (tag.dri.callable?.receiver as? TypeConstructor)?.fullyQualifiedName?.substringAfterLast('.')
				val target = listOfNotNull(tag.dri.packageName, receiver ?: tag.dri.classNames, tag.dri.callable?.name)
				"[`${children()}`](api:${target.joinToString(".")}${if (receiver == null) "" else "()"})"
			}
			is A -> "[${children()}](${tag.params["href"]})"
			is P -> "${children()}\n\n"
			is Ul -> tag.children.joinToString("", postfix = "\n") { "- ${item(it)}\n" }
			is Ol -> tag.children.withIndex().joinToString("", postfix = "\n") { (n, it) -> "${n + 1}. ${item(it)}\n" }
			is Strong, is B -> "**${children()}**"
			is Em, is I -> "*${children()}*"
			is Br -> "\n"
			is CustomDocTag -> children()
			else -> error("$packageName: a doc comment has a ${tag::class.simpleName}, which has no Markdown here")
		}
	}

	private fun item(tag: DocTag) = tag.children.joinToString("") { markdown(it) }.trim().replace("\n", "\n  ")
}
