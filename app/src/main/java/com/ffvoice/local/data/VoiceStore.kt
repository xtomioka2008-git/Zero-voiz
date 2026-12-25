package com.ffvoice.local.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import com.ffvoice.local.model.VoiceClip
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Local voice library storage (audio PCM + optional custom cover photos).
 */
class VoiceStore(private val context: Context) : VoiceRepository {

    val voicesDir: File = File(context.filesDir, "voices").apply { mkdirs() }
    val coversDir: File = File(voicesDir, "covers").apply { mkdirs() }
    private val manifestFile: File = File(voicesDir, "manifest.json")

    @Synchronized
    override fun list(): List<VoiceClip> {
        if (!manifestFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(manifestFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    add(VoiceClip.fromJson(arr.getJSONObject(i)))
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun saveList(items: List<VoiceClip>) {
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        val tmp = File(voicesDir, "manifest.json.tmp")
        tmp.writeText(arr.toString(2), Charsets.UTF_8)
        tmp.renameTo(manifestFile)
    }

    fun pcmFileFor(clip: VoiceClip): File = File(voicesDir, clip.pcmFileName)

    fun coverFileFor(clip: VoiceClip): File? {
        val name = clip.coverFileName?.takeIf { it.isNotBlank() } ?: return null
        val f = File(coversDir, File(name).name)
        return if (f.exists()) f else null
    }

    fun loadCoverBitmap(clip: VoiceClip): Bitmap? {
        val f = coverFileFor(clip) ?: return null
        return runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
    }

    @Synchronized
    fun setCoverImage(id: String, imageUri: Uri): Boolean {
        val current = list().toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val old = current[idx]
        val coverName = saveScaledCover(id, imageUri)
        if (!old.coverFileName.isNullOrBlank() && old.coverFileName != coverName) {
            runCatching { File(coversDir, File(old.coverFileName).name).delete() }
        }
        current[idx] = old.copy(coverFileName = coverName)
        saveList(current)
        return true
    }

    @Synchronized
    fun removeCoverImage(id: String): Boolean {
        val current = list().toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val old = current[idx]
        if (!old.coverFileName.isNullOrBlank()) {
            runCatching { File(coversDir, File(old.coverFileName).name).delete() }
        }
        current[idx] = old.copy(coverFileName = null)
        saveList(current)
        return true
    }

    private fun saveScaledCover(clipId: String, uri: Uri): String {
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it)
        } ?: throw IllegalStateException("ছবিটি পড়া যায়নি")

        val maxDim = 512f
        val largest = max(raw.width, raw.height).toFloat()
        val scaled = if (largest > maxDim) {
            val ratio = maxDim / largest
            Bitmap.createScaledBitmap(
                raw,
                (raw.width * ratio).roundToInt().coerceAtLeast(1),
                (raw.height * ratio).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            raw
        }

        val name = "cover_${clipId}_${System.currentTimeMillis() % 10000}.jpg"
        val out = File(coversDir, name)
        FileOutputStream(out).use { fos ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, fos)
        }
        if (scaled !== raw) raw.recycle()
        scaled.recycle()
        return name
    }

    @Synchronized
    override fun rename(id: String, newName: String, newCategory: String?): Boolean {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return false
        val current = list().toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val old = current[idx]
        current[idx] = old.copy(
            name = cleanName,
            category = newCategory?.trim()?.ifEmpty { old.category } ?: old.category
        )
        saveList(current)
        return true
    }

    @Synchronized
    override fun delete(id: String): Boolean {
        val current = list().toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val removed = current.removeAt(idx)
        runCatching { pcmFileFor(removed).delete() }
        if (!removed.coverFileName.isNullOrBlank()) {
            runCatching { File(coversDir, File(removed.coverFileName).name).delete() }
        }
        saveList(current)
        return true
    }

    @Synchronized
    fun clearAll() {
        list().forEach {
            runCatching { pcmFileFor(it).delete() }
            if (!it.coverFileName.isNullOrBlank()) {
                runCatching { File(coversDir, File(it.coverFileName).name).delete() }
            }
        }
        saveList(emptyList())
    }

    fun queryDisplayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) {
                        return name.substringBeforeLast('.')
                    }
                }
            }
        return "ভয়েস ক্লিপ"
    }

    fun importMedia(
        uri: Uri,
        customName: String?,
        category: String = "সাধারণ",
        coverUri: Uri? = null
    ): VoiceClip {
        val id = UUID.randomUUID().toString().replace("-", "").take(12)
        val pcmName = "clip_$id.pcm"
        val outFile = File(voicesDir, pcmName)

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var fos: FileOutputStream? = null

        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) {
                throw IllegalArgumentException("এই ফাইলে কোনো অডিও ট্র্যাক পাওয়া যায়নি")
            }

            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalArgumentException("অডিও ফরম্যাট শনাক্ত করা যায়নি")
            extractor.selectTrack(audioTrackIndex)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            fos = FileOutputStream(outFile)
            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
            } else {
                1
            }
            var totalBytes = 0L

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx) ?: continue
                        val read = extractor.readSampleData(inBuf, 0)
                        if (read < 0) {
                            codec.queueInputBuffer(
                                inIdx, 0, 0, 0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            val chunk = ByteArray(bufferInfo.size)
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            outBuf.get(chunk)
                            val monoChunk = downmixToMonoIfNeeded(chunk, channels)
                            fos.write(monoChunk)
                            totalBytes += monoChunk.size
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            fos.flush()
            if (totalBytes <= 0L) {
                throw IllegalStateException("অডিও ডিকোড করা যায়নি (ফাঁকা ফাইল)")
            }

            val savedCover = if (coverUri != null) {
                runCatching { saveScaledCover(id, coverUri) }.getOrNull()
            } else {
                null
            }

            val bytesPerSecond = sampleRate * 2L
            val durationMs = (totalBytes * 1000L) / bytesPerSecond.coerceAtLeast(1L)
            val clip = VoiceClip(
                id = id,
                name = customName?.trim()?.ifEmpty { null } ?: queryDisplayName(uri),
                category = category.trim().ifEmpty { "সাধারণ" },
                pcmFileName = pcmName,
                sampleRate = sampleRate,
                channels = 1,
                durationMs = durationMs,
                coverFileName = savedCover
            )
            synchronized(this) {
                val updated = list().toMutableList().apply { add(0, clip) }
                saveList(updated)
            }
            return clip
        } catch (t: Throwable) {
            runCatching { outFile.delete() }
            throw t
        } finally {
            runCatching { fos?.close() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun downmixToMonoIfNeeded(pcm: ByteArray, channels: Int): ByteArray {
        if (channels <= 1) return pcm
        val frameCount = pcm.size / (channels * 2)
        if (frameCount <= 0) return ByteArray(0)
        val input = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val output = ByteArray(frameCount * 2)
        val outBuf = ByteBuffer.wrap(output).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (i in 0 until frameCount) {
            var sum = 0
            for (c in 0 until channels) {
                sum += input.get(i * channels + c).toInt()
            }
            outBuf.put((sum / channels).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
        }
        return output
    }

    fun exportBackupZip(): File {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val zipFile = File(exportDir, "ffvoice_backup_${System.currentTimeMillis()}.zip")
        val clips = list()

        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            val manifestObj = JSONObject().apply {
                put("format", "ffvoice_local_backup")
                put("version", 2)
                put("clips", JSONArray().apply { clips.forEach { put(it.toJson()) } })
            }
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifestObj.toString(2).toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            clips.forEach { clip ->
                val f = pcmFileFor(clip)
                if (f.exists()) {
                    zos.putNextEntry(ZipEntry(clip.pcmFileName))
                    FileInputStream(f).use { it.copyTo(zos) }
                    zos.closeEntry()
                }
                val cf = coverFileFor(clip)
                if (cf != null) {
                    zos.putNextEntry(ZipEntry("covers/${cf.name}"))
                    FileInputStream(cf).use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }
        return zipFile
    }

    fun importBackupZip(uri: Uri): Int {
        val tempDir = File(context.cacheDir, "import_${System.currentTimeMillis()}").apply { mkdirs() }
        val tempCovers = File(tempDir, "covers").apply { mkdirs() }
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("ফাইল খোলা যায়নি")
            input.use { stream ->
                ZipInputStream(BufferedInputStream(stream)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val safeName = File(entry.name).name
                        if (!entry.isDirectory) {
                            val dest = when {
                                entry.name.startsWith("covers/") &&
                                    (safeName.endsWith(".jpg") || safeName.endsWith(".png")) ->
                                    File(tempCovers, safeName)
                                safeName == "manifest.json" || safeName.endsWith(".pcm") ->
                                    File(tempDir, safeName)
                                else -> null
                            }
                            if (dest != null) {
                                FileOutputStream(dest).use { out -> zis.copyTo(out) }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }

            val importedManifest = File(tempDir, "manifest.json")
            if (!importedManifest.exists()) {
                throw IllegalArgumentException("এই ব্যাকআপ ফাইলে manifest.json নেই")
            }
            val root = JSONObject(importedManifest.readText(Charsets.UTF_8))
            val arr = root.getJSONArray("clips")
            var added = 0

            synchronized(this) {
                val current = list().toMutableList()
                for (i in 0 until arr.length()) {
                    val clip = VoiceClip.fromJson(arr.getJSONObject(i))
                    val srcPcm = File(tempDir, File(clip.pcmFileName).name)
                    if (!srcPcm.exists()) continue

                    val newId = UUID.randomUUID().toString().replace("-", "").take(12)
                    val newFileName = "clip_$newId.pcm"
                    srcPcm.copyTo(File(voicesDir, newFileName), overwrite = true)

                    var newCoverName: String? = null
                    if (!clip.coverFileName.isNullOrBlank()) {
                        val srcCover = File(tempCovers, File(clip.coverFileName).name)
                        if (srcCover.exists()) {
                            val ext = srcCover.extension.ifBlank { "jpg" }
                            newCoverName = "cover_${newId}.$ext"
                            srcCover.copyTo(File(coversDir, newCoverName), overwrite = true)
                        }
                    }

                    current.add(
                        0,
                        clip.copy(
                            id = newId,
                            pcmFileName = newFileName,
                            coverFileName = newCoverName
                        )
                    )
                    added++
                }
                saveList(current)
            }
            return added
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }
}
