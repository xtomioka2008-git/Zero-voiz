package com.ffvoice.local.data

import com.ffvoice.local.model.VoiceClip

/**
 * Clean repository contract so a future Admin Panel / remote sync backend
 * can be plugged in alongside local storage without modifying the UI or OverlayService.
 */
interface VoiceRepository {
    fun list(): List<VoiceClip>
    fun rename(id: String, newName: String, newCategory: String? = null): Boolean
    fun delete(id: String): Boolean
}
