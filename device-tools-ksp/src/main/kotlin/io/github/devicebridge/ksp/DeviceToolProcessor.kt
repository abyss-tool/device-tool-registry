package io.github.devicebridge.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueArgument
import com.google.devtools.ksp.symbol.KSValueParameter
import io.github.devicebridge.core.Json
import io.github.devicebridge.core.JsonValue
import io.github.devicebridge.core.ToolType

private const val ANNOTATION = "io.github.devicebridge.core.DeviceTool"
private const val PARAM_ANNOTATION = "io.github.devicebridge.core.DeviceParam"
private const val INJECT_ANNOTATION = "io.github.devicebridge.core.InjectDeviceContext"
private const val RESULT_TYPE = "io.github.devicebridge.core.ToolResult"
private const val OUTPUT_PACKAGE = "io.github.devicebridge.generated"
private const val OUTPUT_FILE = "GeneratedDeviceTools"

class DeviceToolProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        DeviceToolProcessor(environment.codeGenerator, environment.logger)
}

internal data class ParamModel(
    val kotlinName: String,
    val exposedName: String,
    val description: String,
    val type: ToolType,
    val nullable: Boolean,
    val defaultJson: String?,
    val enumValues: List<String>,
    val optional: Boolean = false,
)

internal data class ToolModel(
    val owner: String,
    val function: String,
    val name: String,
    val description: String,
    val group: String,
    val permissions: List<String>,
    val dangerous: Boolean,
    val requireConfirmation: Boolean,
    val enabledByDefault: Boolean,
    val minSdk: Int,
    val maxSdk: Int,
    val timeoutMs: Long,
    val maxResultChars: Int,
    val params: List<ParamModel>,
    val injectContext: Boolean,
)

class DeviceToolProcessor(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger,
) : SymbolProcessor {

    // 多轮 KSP / 增量编译下，符号可能分批出现：process() 只累积，finish() 统一聚合生成。
    private val accumulated = mutableListOf<ToolModel>()
    private val seenFunctions = mutableSetOf<String>()
    private val sourceFiles = mutableSetOf<KSFile>()
    private var errors = 0
    private var finished = false

    override fun process(resolver: Resolver): List<KSAnnotated> {
        if (finished) return emptyList()
        val functions = resolver.getSymbolsWithAnnotation(ANNOTATION)
            .filterIsInstance<KSFunctionDeclaration>()
        functions.forEach { fn ->
            val key = fn.qualifiedName?.asString() ?: fn.simpleName.asString()
            if (!seenFunctions.add(key)) return@forEach
            fn.containingFile?.let { sourceFiles += it }
            runCatching { accumulated += buildModel(fn) }
                .onFailure { errors++; logger.error("[@DeviceTool] $key: ${it.message}", fn) }
        }
        // 不 defer 任何符号：每轮都已完整消费，剩余工作交给 finish()。
        return emptyList()
    }

    override fun finish() {
        if (finished) return
        finished = true

        accumulated.groupBy { it.name }.filter { it.value.size > 1 }
            .forEach { (name, list) ->
                errors++
                logger.error("Duplicate tool name '$name' in ${list.map { "${it.owner}.${it.function}" }}")
            }

        if (errors > 0 || accumulated.isEmpty()) {
            logger.warn(
                "[@DeviceTool] " +
                    (if (errors > 0) "$errors invalid declaration(s)" else "no @DeviceTool found") +
                    "; skipping generation",
            )
            return
        }

        val file = codeGenerator.createNewFile(
            Dependencies(aggregating = true, *sourceFiles.toTypedArray()),
            OUTPUT_PACKAGE,
            OUTPUT_FILE,
        )
        file.bufferedWriter().use { it.write(render(accumulated)) }
        logger.info("[@DeviceTool] generated ${accumulated.size} tools into $OUTPUT_PACKAGE.$OUTPUT_FILE")
    }

    private fun buildModel(fn: KSFunctionDeclaration): ToolModel {
        val ann = fn.annotations.first { it.shortName.asString() == "DeviceTool" }
        val args = ann.arguments.associateBy { it.name?.asString() ?: "" }

        val owner = fn.parentDeclaration as? KSClassDeclaration
            ?: error("@DeviceTool must be declared inside a @DeviceToolSet class")
        val ownerName = owner.qualifiedName?.asString() ?: error("Cannot resolve owner class name")
        val fnName = fn.simpleName.asString()
        val name = args.str("name").ifEmpty { toSnakeCase(fnName) }
        require(Regex("^[a-z][a-z0-9_]{1,63}$").matches(name)) { "Illegal tool name '$name'" }

        val description = args.str("description")
        require(description.isNotBlank()) { "description is required for the model to choose this tool" }

        val returnDecl = fn.returnType?.resolve()?.declaration?.qualifiedName?.asString()
        require(returnDecl == RESULT_TYPE || returnDecl?.startsWith("$RESULT_TYPE.") == true) {
            "return type must be ToolResult (got $returnDecl)"
        }

        val params = fn.parameters.mapIndexed { index, p -> buildParam(p, index, name) }
        val injected = fn.parameters.firstOrNull()?.annotations?.any { it.shortName.asString() == "InjectDeviceContext" } == true
        if (injected) {
            require(fn.parameters.drop(1).none { it.annotations.any { a -> a.shortName.asString() == "InjectDeviceContext" } }) {
                "only the first parameter may be @InjectDeviceContext"
            }
        }

        return ToolModel(
            owner = ownerName,
            function = fnName,
            name = name,
            description = description,
            group = args.str("group").ifEmpty { "general" },
            permissions = args.strList("permissions"),
            dangerous = args.bool("dangerous"),
            requireConfirmation = args.bool("requireConfirmation"),
            enabledByDefault = args.bool("enabledByDefault", default = true),
            minSdk = args.int("minSdk", 23),
            maxSdk = args.int("maxSdk", 9999),
            timeoutMs = args.long("timeoutMs", 10_000L),
            maxResultChars = args.int("maxResultChars", 16_000),
            params = params,
            injectContext = injected,
        )
    }

    private fun buildParam(p: KSValueParameter, index: Int, tool: String): ParamModel {
        val injected = p.annotations.any { it.shortName.asString() == "InjectDeviceContext" }
        if (injected) {
            require(index == 0) { "@InjectDeviceContext must be the first parameter" }
        }
        val ann = p.annotations.firstOrNull { it.shortName.asString() == "DeviceParam" }
        val args = ann?.arguments?.associateBy { it.name?.asString() ?: "" } ?: emptyMap()
        val kotlinName = p.name?.asString() ?: error("Parameter name required (compile with -parameters or Kotlin metadata)")
        val exposed = args.str("name").ifEmpty { toSnakeCase(kotlinName) }
        require(Regex("^[a-z][a-z0-9_]{0,47}$").matches(exposed)) { "Illegal param name '$exposed' in '$tool'" }

        if (injected) {
            return ParamModel(kotlinName, exposed, "", ToolType.TString, false, null, emptyList())
        }

        val ksType: KSType = p.type.resolve()
        val enumValues = args.strList("enumValues")
        val type = mapType(ksType, enumValues)
            ?: error("Unsupported parameter type '${ksType.declaration.qualifiedName?.asString()}' on '$kotlinName'")
        val def = args.str("defaultValue")
        if (def.isNotEmpty()) {
            runCatching { Json.parse(def) }
                .onFailure { error("defaultValue of '$kotlinName' is not valid JSON: $def") }
        }
        val nullable = ksType.isMarkedNullable
        val optional = args.bool("optional")
        require(!optional || nullable || def.isNotEmpty()) {
            "optional=true on '$kotlinName' requires a nullable Kotlin type or defaultValue"
        }
        require(!(enumValues.isNotEmpty() && type !is ToolType.TEnum)) { "enumValues only valid on String params" }

        return ParamModel(
            kotlinName = kotlinName,
            exposedName = exposed,
            description = args.str("description"),
            type = type,
            nullable = nullable,
            defaultJson = def.ifEmpty { null },
            enumValues = enumValues,
            optional = args.bool("optional"),
        )
    }

    private fun mapType(type: KSType, enumValues: List<String>): ToolType? {
        val qn = type.declaration.qualifiedName?.asString() ?: return null
        if (enumValues.isNotEmpty()) {
            require(qn == "kotlin.String") { "enumValues requires kotlin.String" }
            return ToolType.TEnum(enumValues)
        }
        return when (qn) {
            "kotlin.Boolean" -> ToolType.TBool
            "kotlin.Int" -> ToolType.TInt
            "kotlin.Long" -> ToolType.TLong
            "kotlin.Float" -> ToolType.TFloat
            "kotlin.Double" -> ToolType.TDouble
            "kotlin.String" -> ToolType.TString
            "kotlin.collections.List", "kotlin.collections.MutableList" ->
                type.arguments.firstOrNull()?.type?.resolve()?.let { mapType(it, emptyList()) }?.let { ToolType.TList(it) }
            "kotlin.collections.Map", "kotlin.collections.MutableMap" ->
                type.arguments.getOrNull(1)?.type?.resolve()?.let { mapType(it, emptyList()) }?.let { ToolType.TMap(it) }
            "io.github.devicebridge.core.JsonValue" -> ToolType.TJson
            else -> null
        }
    }

    /** 供契约测试直接调用，验证生成代码可被 Kotlin 编译器编译；KSP 流程仍走 process()。 */
    internal fun renderForContract(models: List<ToolModel>): String = render(models)

    private fun render(models: List<ToolModel>): String = buildString {
        appendLine("// Generated by device-tools-ksp. DO NOT EDIT.")
        appendLine("package $OUTPUT_PACKAGE")
        appendLine()
        appendLine("import io.github.devicebridge.core.*")
        appendLine()
        models.map { it.owner }.distinct().forEach { appendLine("import $it") }
        appendLine()
        appendLine("object $OUTPUT_FILE {")
        appendLine("    const val GENERATOR_VERSION = \"0.1.1\"")
        appendLine("    val TOOL_NAMES: List<String> = listOf(")
        models.forEach { appendLine("        ${q(it.name)},") }
        appendLine("    )")
        appendLine()
        appendLine("    /** 静态注册表：零反射、R8 友好，与反射扫描器产出同一类型。 */")
        appendLine("    fun registry(runtime: DeviceRuntime<*>, config: DeviceToolsConfig = DeviceToolsConfig()): ToolRegistry =")
        appendLine("        ToolRegistry.Builder(runtime, config).registerAll(specs(runtime)).build()")
        appendLine()
        appendLine("    fun specs(runtime: DeviceRuntime<*>): List<ToolSpec> = listOf(")
        models.forEach { m -> append(renderSpec(m)) }
        appendLine("    )")
        appendLine("}")
    }

    private fun renderSpec(m: ToolModel): String = buildString {
        // 注入参数由 injectContext 判定，领域参数即剩余全部
        val realParams = if (m.injectContext) m.params.drop(1) else m.params
        appendLine("        ToolSpec(")
        appendLine("            name = ${q(m.name)},")
        appendLine("            description = ${q(m.description)},")
        appendLine("            group = ${q(m.group)},")
        if (realParams.isEmpty()) {
            appendLine("            params = emptyList(),")
        } else {
            appendLine("            params = listOf(")
            realParams.forEach { p ->
                val required = !p.nullable && p.defaultJson == null && !p.optional
                appendLine("                ParamSpec(")
                appendLine("                    name = ${q(p.exposedName)},")
                appendLine("                    type = ${renderType(p.type)},")
                appendLine("                    description = ${q(p.description)},")
                appendLine("                    required = $required,")
                appendLine("                    defaultValue = ${p.defaultJson?.let { "Json.parse(${q(it)})" } ?: "null"},")
                appendLine("                    enumValues = ${renderStringList(p.enumValues)},")
                appendLine("                ),")
            }
            appendLine("            ),")
        }
        appendLine("            permissions = ${renderStringList(m.permissions)},")
        appendLine("            dangerous = ${m.dangerous},")
        appendLine("            requireConfirmation = ${m.requireConfirmation},")
        appendLine("            enabledByDefault = ${m.enabledByDefault},")
        appendLine("            minSdk = ${m.minSdk},")
        appendLine("            maxSdk = ${m.maxSdk},")
        appendLine("            timeoutMs = ${m.timeoutMs}L,")
        appendLine("            maxResultChars = ${m.maxResultChars},")
        appendLine("            source = \"ksp\",")
        appendLine("            handler = ToolHandler { c ->")
        val callArgs = mutableListOf<String>()
        if (m.injectContext) callArgs += "runtime"
        realParams.forEach { p ->
            val expr = when {
                p.nullable -> "c.argOrNull<${kotlinTypeName(p.type)}>(${q(p.exposedName)})"
                else -> "c.arg<${kotlinTypeName(p.type)}>(${q(p.exposedName)})"
            }
            callArgs += expr
        }
        appendLine("                ${m.owner.substringAfterLast('.')}(runtime).${m.function}(${callArgs.joinToString(", ")})")
        appendLine("            },")
        appendLine("        ),")
    }

    private fun kotlinTypeName(t: ToolType): String = when (t) {
        ToolType.TBool -> "Boolean"
        ToolType.TInt -> "Int"
        ToolType.TLong -> "Long"
        ToolType.TFloat -> "Float"
        ToolType.TDouble -> "Double"
        ToolType.TString, is ToolType.TEnum -> "String"
        is ToolType.TList -> "List<${kotlinTypeName(t.element)}>"
        is ToolType.TMap -> "Map<String, ${kotlinTypeName(t.value)}>"
        ToolType.TJson -> "JsonValue"
    }

    private fun renderType(t: ToolType): String = when (t) {
        ToolType.TBool -> "ToolType.TBool"
        ToolType.TInt -> "ToolType.TInt"
        ToolType.TLong -> "ToolType.TLong"
        ToolType.TFloat -> "ToolType.TFloat"
        ToolType.TDouble -> "ToolType.TDouble"
        ToolType.TString -> "ToolType.TString"
        is ToolType.TEnum -> "ToolType.TEnum(${renderStringList(t.values)})"
        is ToolType.TList -> "ToolType.TList(${renderType(t.element)})"
        is ToolType.TMap -> "ToolType.TMap(${renderType(t.value)})"
        ToolType.TJson -> "ToolType.TJson"
    }

    private fun renderStringList(values: List<String>): String =
        if (values.isEmpty()) "emptyList()" else values.joinToString(", ", "listOf(", ")") { q(it) }

    private fun toSnakeCase(s: String): String = buildString {
        s.forEach { ch ->
            if (ch.isUpperCase() && isNotEmpty()) append('_')
            append(ch.lowercaseChar())
        }
    }

    private fun q(s: String): String = "\"" + s
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("$", "\\$")
        .replace("\n", "\\n")
        .replace("\r", "\\r") + "\""

    private fun Map<String, KSValueArgument>.str(key: String): String =
        (this[key]?.value as? String) ?: ""

    private fun Map<String, KSValueArgument>.strList(key: String): List<String> =
        (this[key]?.value as? List<*>)?.map { it.toString() } ?: emptyList()

    private fun Map<String, KSValueArgument>.bool(key: String, default: Boolean = false): Boolean =
        this[key]?.value as? Boolean ?: default

    private fun Map<String, KSValueArgument>.int(key: String, default: Int): Int =
        (this[key]?.value as? Number)?.toInt() ?: default

    private fun Map<String, KSValueArgument>.long(key: String, default: Long): Long =
        (this[key]?.value as? Number)?.toLong() ?: default
}
