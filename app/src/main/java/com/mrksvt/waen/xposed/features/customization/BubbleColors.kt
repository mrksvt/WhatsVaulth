package com.mrksvt.waen.xposed.features.customization

import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import androidx.core.graphics.toColorInt
import com.mrksvt.waen.xposed.core.Feature
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator.loadBallonBorderDrawable
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator.loadBallonDateDrawable
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator.loadBubbleDrawableMethod
import com.mrksvt.waen.xposed.utils.DesignUtils
import com.mrksvt.waen.xposed.utils.Utils
import de.robv.android.xposed.XC_MethodHook
import android.content.SharedPreferences 
import de.robv.android.xposed.XposedBridge


class BubbleColors(loader: ClassLoader, preferences:SharedPreferences) :
    Feature(loader, preferences) {

    override fun doHook() {
        val properties = Utils.getProperties(prefs, "custom_css", "custom_filters")

        val bubbleColor = prefs.getBoolean("bubble_color", false)

        val monetEnabled = DesignUtils.shouldUseMonetColors(prefs)
        if (!bubbleColor && properties.getProperty("bubble_colors") != "true" && !monetEnabled) return

        val manualColors = if (bubbleColor) BubbleColorSettings.Colors(
            prefs.getInt("bubble_left", 0), prefs.getInt("bubble_right", 0)
        ) else null
        val palettes = HashMap<Boolean, BubbleColorSettings.Colors>()
        fun currentColors(): BubbleColorSettings.Colors {
            val nightMode = DesignUtils.isNightMode()
            return palettes.getOrPut(nightMode) {
                BubbleColorSettings.resolve(manualColors, properties, monetEnabled, nightMode) { color ->
                    val resolved = DesignUtils.checkSystemColor(color)
                    if (DesignUtils.isValidColor(resolved)) resolved.toColorInt() else 0
                }!!
            }
        }

        val dateWrapper = loadBallonDateDrawable(classLoader)

        XposedBridge.hookMethod(dateWrapper, object : XC_MethodHook() {
            @Throws(Throwable::class)
            override fun afterHookedMethod(param: MethodHookParam) {
                val drawable = param.result as? Drawable? ?: return
                val (bubbleLeftColor, bubbleRightColor) = currentColors()
                val position = param.args[0] as Int
                if (position == 3) {
                    if (bubbleRightColor == 0) return
                    drawable.colorFilter = PorterDuffColorFilter(
                        bubbleRightColor,
                        PorterDuff.Mode.SRC_IN
                    )
                } else {
                    if (bubbleLeftColor == 0) return
                    drawable.colorFilter = PorterDuffColorFilter(
                        bubbleLeftColor,
                        PorterDuff.Mode.SRC_IN
                    )
                }
            }
        })

        val babblon = loadBallonBorderDrawable(classLoader)
        XposedBridge.hookMethod(babblon, object : XC_MethodHook() {
            @Throws(Throwable::class)
            override fun afterHookedMethod(param: MethodHookParam) {
                val drawable = param.result as? Drawable? ?: return
                val (bubbleLeftColor, bubbleRightColor) = currentColors()
                val position = param.args[1] as Int
                if (position == 3) {
                    if (bubbleRightColor == 0) return
                    drawable.colorFilter = PorterDuffColorFilter(
                        bubbleRightColor,
                        PorterDuff.Mode.SRC_IN
                    )
                } else {
                    if (bubbleLeftColor == 0) return
                    drawable.colorFilter = PorterDuffColorFilter(
                        bubbleLeftColor,
                        PorterDuff.Mode.SRC_IN
                    )
                }
            }
        })


        val bubbleDrawableMethod = loadBubbleDrawableMethod(classLoader)

        XposedBridge.hookMethod(bubbleDrawableMethod, object : XC_MethodHook() {
            @Throws(Throwable::class)
            override fun afterHookedMethod(param: MethodHookParam) {
                val position = param.args[0] as Int
                val draw = param.result as Drawable
                val (bubbleLeftColor, bubbleRightColor) = currentColors()
                val right = position == 3
                if (right) {
                    if (bubbleRightColor == 0) return
                    draw.colorFilter = PorterDuffColorFilter(
                        bubbleRightColor,
                        PorterDuff.Mode.SRC_IN
                    )
                } else {
                    if (bubbleLeftColor == 0) return
                    draw.colorFilter = PorterDuffColorFilter(
                        bubbleLeftColor,
                        PorterDuff.Mode.SRC_IN
                    )
                }
            }
        })
    }

    override fun getPluginName(): String {
        return "Bubble Colors"
    }
}
