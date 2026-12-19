package com.personal.aivideostudio

import org.json.JSONArray
import org.json.JSONObject

object BridgeInputPolicy {
    const val MAX_PROJECT_JSON_CHARS = 20 * 1024 * 1024
    private const val MAX_STRING_CHARS = 250_000
    private val requestIdPattern = Regex("[A-Za-z0-9._:-]{1,80}")
    private val mimePattern = Regex("[A-Za-z0-9.+-]{1,64}/[A-Za-z0-9.+-]{1,64}")

    fun validateProjectJson(payload: String) {
        require(payload.isNotBlank()) { "Project data is empty." }
        require(payload.length <= MAX_PROJECT_JSON_CHARS) { "Project data is too large to export safely." }
        require(!payload.contains('\u0000')) { "Project data contains an invalid control character." }
        val root = JSONObject(payload)
        validateValue(root, 0)
    }

    fun isSafeRequestId(value: String): Boolean = requestIdPattern.matches(value)

    fun safeMimeType(value: String): String {
        val baseType = value.substringBefore(';').trim()
        return baseType.takeIf { mimePattern.matches(it) } ?: "application/octet-stream"
    }

    fun safeFileName(value: String): String {
        val leaf = value.substringAfterLast('/').substringAfterLast(92.toChar())
        return leaf.filter { it.isLetterOrDigit() || it in "._- " }
            .trimStart('.')
            .take(120)
            .ifBlank { "export.bin" }
    }

    private fun validateValue(value: Any?, depth: Int) {
        require(depth <= 32) { "Project data is nested too deeply." }
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    require(key.length <= 256 && !key.contains('\u0000')) { "Project data contains an invalid field name." }
                    validateValue(value.opt(key), depth + 1)
                }
            }
            is JSONArray -> for (index in 0 until value.length()) validateValue(value.opt(index), depth + 1)
            is String -> require(value.length <= MAX_STRING_CHARS && !value.contains('\u0000')) {
                "A project text field is too long or contains an invalid character."
            }
        }
    }
}
