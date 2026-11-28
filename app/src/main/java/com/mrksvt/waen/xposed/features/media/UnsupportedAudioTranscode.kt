package com.mrksvt.waen.xposed.features.media

import android.content.SharedPreferences
import android.media.MediaExtractor
import android.media.MediaFormat
import com.mrksvt.waen.xposed.core.Feature
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.io.File

class UnsupportedAudioTranscode(loader: ClassLoader, preferences: SharedPreferences) :
    Feature(loader, preferences) {

    companion object {
        private const val AUDIO_AAC = "audio/mp4a-latm"
        private val SUPPORTED_AAC_OBJECT_TYPES = setOf(1, 2, 5, 29)
    }

    override fun doHook() {
        val paramsClass = Unobfuscator.loadVideoUploadParamsClass(classLoader)
        val fields = Unobfuscator.loadVideoUploadParamsFields(classLoader)
        val shouldTranscodeAudioField = fields["shouldTranscodeAudio"] ?: return
        val inputFileField = fields["inputFile"]?.takeIf { it.type == File::class.java } ?: return
        val skipAudioField = fields["isSkipAudioTrack"]
        shouldTranscodeAudioField.isAccessible = true
        inputFileField.isAccessible = true
        skipAudioField?.isAccessible = true

        for (constructor in paramsClass.declaredConstructors) {
            XposedBridge.hookMethod(constructor, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val instance = param.thisObject ?: return
                    if (shouldTranscodeAudioField.getBoolean(instance)) return
                    if (skipAudioField?.getBoolean(instance) == true) return
                    val input = inputFileField.get(instance) as? File ?: return
                    val objectType = readUnsupportedAacObjectType(input) ?: return
                    logDebug("Forcing audio transcode for AAC object type $objectType: ${input.name}")
                    shouldTranscodeAudioField.setBoolean(instance, true)
                }
            })
        }
    }

    private fun readUnsupportedAacObjectType(file: File): Int? {
        if (!file.exists() || file.length() == 0L) return null
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("audio/")) continue
                if (mime != AUDIO_AAC) return null
                val objectType = readAacObjectType(format) ?: return null
                return objectType.takeIf { it !in SUPPORTED_AAC_OBJECT_TYPES }
            }
            return null
        } catch (e: Exception) {
            logDebug("Failed to probe ${file.name}: ${e.message}")
            return null
        } finally {
            extractor.release()
        }
    }

    private fun readAacObjectType(format: MediaFormat): Int? {
        val csd = format.getByteBuffer("csd-0")?.duplicate()
        if (csd != null && csd.remaining() >= 1) {
            val b0 = csd.get().toInt() and 0xFF
            val objectType = b0 ushr 3
            if (objectType != 31) return objectType
            if (csd.remaining() < 1) return null
            val b1 = csd.get().toInt() and 0xFF
            return 32 + (((b0 and 0x07) shl 3) or (b1 ushr 5))
        }
        if (!format.containsKey(MediaFormat.KEY_AAC_PROFILE)) return null
        return runCatching { format.getInteger(MediaFormat.KEY_AAC_PROFILE) }.getOrNull()
    }

    override fun getPluginName(): String = "Unsupported Audio Transcode"
}
