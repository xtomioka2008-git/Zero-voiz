package com.ffvoice.local.model

import org.json.JSONObject

data class VoiceClip(
    val id: String,
    val name: String,
    val category: String = "সাধারণ",
    val pcmFileName: String,
    val sampleRate: Int = 48000,
    val channels: Int = 1,
    val durationMs: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val coverFileName: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("category", category)
        put("pcmFileName", pcmFileName)
        put("sampleRate", sampleRate)
        put("channels", channels)
        put("durationMs", durationMs)
        put("createdAt", createdAt)
        if (!coverFileName.isNullOrBlank()) {
            put("coverFileName", coverFileName)
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): VoiceClip = VoiceClip(
            id = obj.getString("id"),
            name = obj.getString("name"),
            category = obj.optString("category", "সাধারণ"),
            pcmFileName = obj.getString("pcmFileName"),
            sampleRate = obj.optInt("sampleRate", 48000),
            channels = obj.optInt("channels", 1),
            durationMs = obj.optLong("durationMs", 0L),
            createdAt = obj.optLong("createdAt", 0L),
            coverFileName = obj.optString("coverFileName", "").ifBlank { null }
        )
    }
}
