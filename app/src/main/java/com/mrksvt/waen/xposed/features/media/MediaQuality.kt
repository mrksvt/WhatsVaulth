package com.mrksvt.waen.xposed.features.media

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.RecordingCanvas
import android.media.MediaCodecInfo
import android.os.Build
import androidx.core.content.edit
import com.mrksvt.waen.xposed.core.Feature
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator
import com.mrksvt.waen.xposed.core.devkit.UnobfuscatorCache
import com.mrksvt.waen.xposed.features.general.Others
import com.mrksvt.waen.xposed.utils.ReflectionUtils
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Field

class MediaQuality(loader: ClassLoader, preferences: SharedPreferences) :
    Feature(loader, preferences) {

    companion object {
        const val EDGE_WIDTH = 1920
        const val BITRATE = 10_000
    }

    override fun doHook() {
        val videoQuality = prefs.getBoolean("videoquality", false)
        val imageQuality = prefs.getBoolean("imagequality", false)
        val maxSize = kotlin.math.max(prefs.getFloat("video_limit_size", 60f).toInt(), 90)

        if (!videoQuality && !imageQuality) return

        enableMediaQualityForStories()

        if (videoQuality) {
            Others.propsBoolean[14447] = false
            Others.propsBoolean[5549] = true

            val processVideoQualityClass = Unobfuscator.loadProcessVideoQualityClass(classLoader)
            val fieldsVideoQuality = Unobfuscator.getAllMapFields(processVideoQualityClass)

            fieldsVideoQuality.keys.forEach {
                fieldsVideoQuality[it]?.isAccessible = true
            }

            XposedBridge.hookAllConstructors(processVideoQualityClass, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val instance = param.thisObject
                    fieldsVideoQuality["videoLimitMb"]?.setInt(instance, maxSize)
                    fieldsVideoQuality["videoMaxEdge"]?.setInt(instance, EDGE_WIDTH)
                    fieldsVideoQuality["videoMaxBitrate"]?.setInt(instance, BITRATE * 1000)
                    fieldsVideoQuality["mainHighBitRate"]?.set(instance, null)
                    fieldsVideoQuality["videoBitrateMode"]?.set(
                        instance,
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                    )
                }
            })

            val mediaDataVideoConfiguration =
                Unobfuscator.loadMediaDataVideoConfigurationClass(classLoader)
            val fieldsMediaDataVideoConfiguration =
                Unobfuscator.getAllMapFields(mediaDataVideoConfiguration)

            XposedBridge.hookAllConstructors(mediaDataVideoConfiguration, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    fieldsMediaDataVideoConfiguration["forceSingleTranscoding"]
                        ?.setBoolean(param.thisObject, true)
                }
            })

            val videoTranscoderStart = Unobfuscator.loadVideoTranscoderStartMethod(classLoader)
            XposedBridge.hookMethod(videoTranscoderStart, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val videoProcessor = param.args[0]
                    val booleanParams = ReflectionUtils.getFieldsByType(
                        videoProcessor.javaClass,
                        java.lang.Boolean.TYPE
                    )
                    if (booleanParams.size > 2) {
                        val field: Field = booleanParams[2]
                        field.setBoolean(videoProcessor, false)
                    }
                    val configuration = param.args.asSequence()
                        .filterNotNull()
                        .map { arg ->
                            if (mediaDataVideoConfiguration.isInstance(arg)) arg
                            else ReflectionUtils.getFieldByType(
                                arg.javaClass,
                                mediaDataVideoConfiguration
                            )?.get(arg)
                        }
                        .firstOrNull { it != null }
                        ?: return
                    val forceSingleTranscoding =
                        fieldsMediaDataVideoConfiguration["forceSingleTranscoding"]
                    forceSingleTranscoding?.setBoolean(configuration, true)
                }
            })

            Others.propsBoolean[18888] = true
            XposedBridge.hookMethod(
                Unobfuscator.loadMediaTranscoderStart(classLoader),
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val processSpec = param.args[0] ?: return
                        val booleanField = processSpec.javaClass.declaredFields.first {
                            it.type == Boolean::class.javaPrimitiveType
                        }
                        booleanField.isAccessible = true
                        booleanField.set(
                            processSpec,
                            true
                        )
                    }
                })

            Others.propsBoolean[5549] = true
            listOf(594, 12852).forEach { Others.propsInteger[it] = EDGE_WIDTH }
            listOf(4686, 3654, 3183, 4685).forEach { Others.propsInteger[it] = EDGE_WIDTH }
            listOf(3755, 3756, 3757, 3758).forEach { Others.propsInteger[it] = BITRATE }
        }

        if (imageQuality) {
            val processImageQualityClass = Unobfuscator.loadProcessImageQualityClass(classLoader)
            val fieldsProcessImageQuality = Unobfuscator.getAllMapFields(processImageQualityClass)

            XposedBridge.hookAllConstructors(processImageQualityClass, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val processImageQuality = param.thisObject
                    val fieldimageMaxSize = fieldsProcessImageQuality["maxKb"]
                    val fieldimageMaxQuality = fieldsProcessImageQuality["quality"]
                    val fieldimageMaxEdge = fieldsProcessImageQuality["maxEdge"]

                    fieldimageMaxSize?.setInt(processImageQuality, 50 * 1024)
                    fieldimageMaxQuality?.setInt(processImageQuality, 100)
                    fieldimageMaxEdge?.setInt(processImageQuality, 6000)
                }
            })

            val maxKb = 50 * 1024
            listOf(1577, 6030, 2656, 15752, 15746).forEach { Others.propsInteger[it] = maxKb }
            listOf(1581, 1575, 1578, 6029, 2655, 15749, 2655).forEach {
                Others.propsInteger[it] = 100
            }
            Others.propsBoolean[6033] = true
            Others.propsBoolean[9569] = false
            Others.propsBoolean[26289] = true
            Others.propsBoolean[22375] = true
            listOf(1576, 2654, 6032, 15748, 3068).forEach { Others.propsInteger[it] = 3840 }

            // Prevent crashes in Media preview
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                XposedHelpers.findAndHookMethod(
                    RecordingCanvas::class.java,
                    "throwIfCannotDraw",
                    Bitmap::class.java,
                    XC_MethodReplacement.DO_NOTHING
                )
            }
        }
    }

    private fun enableMediaQualityForStories() {
        val prefs = UnobfuscatorCache.getInstance().sPrefsCacheHooks
        var legacyQualitySelection = prefs.getInt("legacy_quality_selection", -1)

        if (legacyQualitySelection != 0) {
            try {
                val hookMediaQualitySelection =
                    Unobfuscator.loadMediaQualitySelectionMethod(classLoader)
                XposedBridge.hookMethod(
                    hookMediaQualitySelection,
                    XC_MethodReplacement.returnConstant(true)
                )
                legacyQualitySelection = 1
            } catch (_: Exception) {
                legacyQualitySelection = 0
            }
        }

        if (legacyQualitySelection != 1) {
            val bottomBarConfigClass = Unobfuscator.loadBottomBarConfigClass(classLoader)
            val fieldsBottomBarConfig = Unobfuscator.getAllMapFields(bottomBarConfigClass)
            XposedBridge.hookAllConstructors(bottomBarConfigClass, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val supportsHdQuality = fieldsBottomBarConfig["supportsHdQuality"]
                    supportsHdQuality?.set(param.thisObject, true)
                }
            })
            legacyQualitySelection = 0
        }
        prefs.edit(commit = true) {
            putInt("legacy_quality_selection", legacyQualitySelection)
        }
    }

    override fun getPluginName(): String {
        return "Media Quality"
    }
}
