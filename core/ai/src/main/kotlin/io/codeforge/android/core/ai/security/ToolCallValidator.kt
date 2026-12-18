package io.codeforge.android.core.ai.security

import io.codeforge.android.core.ai.model.AiToolCall
import io.codeforge.android.core.ai.model.AiToolDefinition
import io.codeforge.android.core.common.AppResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Validates structured model tool calls against the registered allowlist, JSON schema types,
 * required fields, and project path boundaries.
 */
object ToolCallValidator {
    fun validate(
        call: AiToolCall,
        allowedTools: List<AiToolDefinition>,
        projectRoot: File? = null,
    ): AppResult<AiToolCall> {
        val definition = allowedTools.firstOrNull { it.name == call.name }
            ?: return AppResult.Error("Tool '${call.name}' is not in the active tool allowlist")

        val schema = definition.parametersSchema
        val properties = (schema["properties"] as? JsonObject).orEmpty()
        val requiredFields = (schema["required"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }
            .orEmpty()

        for (req in requiredFields) {
            if (!call.argumentsJson.containsKey(req)) {
                return AppResult.Error("Tool '${call.name}' missing required parameter '$req'")
            }
        }

        // Reject unknown parameters when schema defines properties
        if (properties.isNotEmpty()) {
            val unknown = call.argumentsJson.keys.filterNot { it in properties.keys }
            if (unknown.isNotEmpty()) {
                return AppResult.Error("Tool '${call.name}' received unexpected parameters: $unknown")
            }
        }

        for ((argName, argVal) in call.argumentsJson) {
            val propSchema = properties[argName] as? JsonObject ?: continue
            val expectedType = propSchema["type"]?.jsonPrimitive?.content ?: continue
            val typeOk = when (expectedType) {
                "string" -> argVal is JsonPrimitive && argVal.isString
                "integer" -> argVal is JsonPrimitive && argVal.intOrNull != null
                "number" -> argVal is JsonPrimitive && argVal.doubleOrNull != null
                "boolean" -> argVal is JsonPrimitive && argVal.booleanOrNull != null
                "array" -> argVal is JsonArray
                "object" -> argVal is JsonObject
                else -> true
            }
            if (!typeOk) {
                return AppResult.Error("Tool '${call.name}' parameter '$argName' expected type '$expectedType'")
            }

            if (projectRoot != null && expectedType == "string" && isPathField(argName)) {
                val pathValue = (argVal as JsonPrimitive).content
                val pathCheck = PathSafetyGuard.resolveInsideRoot(projectRoot, pathValue)
                if (pathCheck is AppResult.Error) {
                    return AppResult.Error("Tool '${call.name}' path validation failed: ${pathCheck.message}")
                }
            }
        }

        return AppResult.Success(call)
    }

    private fun isPathField(name: String): Boolean =
        name.lowercase() in setOf("path", "file_path", "filepath", "dir", "directory", "target_path")
}
