package com.mrksvt.waen.xposed.features.others

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.mrksvt.waen.R
import com.mrksvt.waen.xposed.core.Feature
import com.mrksvt.waen.xposed.core.ViewHookDispatcher
import com.mrksvt.waen.xposed.core.components.AlertDialogWpp
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator
import com.mrksvt.waen.xposed.utils.Utils
import com.mrksvt.waen.xposed.utils.setTouchClickAndLongClickListener
import de.robv.android.xposed.XC_MethodHook
import android.content.SharedPreferences 
import de.robv.android.xposed.XposedBridge

class Stickers(classLoader: ClassLoader, preferences:SharedPreferences) :
    Feature(classLoader, preferences) {

    override fun doHook() {

        if (prefs.getBoolean("alertsticker", false)) {
            val stickerContainerId = Utils.getID("stickerContainer", "id")
            ViewHookDispatcher.onAttachedToWindow { view ->
                if (view.id != stickerContainerId) return@onAttachedToWindow
                if (view.tag == "wae_hooked") return@onAttachedToWindow
                view.tag = "wae_hooked"
                view.setTouchClickAndLongClickListener(
                    onClick = {
                        if (isMultiSelecting(view)) view.performClick() else showAlertDialog(view)
                    },
                    onLongClick = {
                        view.performLongClick()
                    }
                )
            }
        }
        if (prefs.getBoolean("remove_sticker_white_outline", false)) {
            try {
                val stickerColoredOutline = Unobfuscator.loadStickerColoredOutline(classLoader)
                XposedBridge.hookMethod(stickerColoredOutline, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val source = param.args[0] as Bitmap
                        val safeConfig = source.config ?: Bitmap.Config.ARGB_8888
                        param.result = source.copy(safeConfig, true)
                    }
                })
            } catch (t: Throwable) {
                logDebug("Stickers: sticker outline hook skipped: ${t.message}")
            }
        }
    }


    private fun isMultiSelecting(container: View): Boolean {
        val ids = MULTI_SELECT_VIEWS.map { Utils.getID(it, "id") }.filter { it > 0 }
        if (ids.isEmpty()) return false
        var current: View? = container
        repeat(MULTI_SELECT_SEARCH_DEPTH) {
            val cell = current ?: return false
            if (ids.any { cell.findViewById<View>(it)?.isShown == true }) return true
            current = cell.parent as? View
        }
        return false
    }

    private fun showAlertDialog(view: View) {
        val context = view.context
        val stickerView = view.findViewById<ImageView?>(
            Utils.getID("sticker", "id")
        ) ?: return

        val dialog = AlertDialogWpp(context)
        dialog.setTitle(context.getString(R.string.send_sticker))
        val linearLayout = LinearLayout(context)
        linearLayout.orientation = LinearLayout.VERTICAL
        linearLayout.gravity = Gravity.CENTER_HORIZONTAL
        val padding = Utils.dipToPixels(16)
        linearLayout.setPadding(padding, padding, padding, padding)
        val image = ImageView(context)
        val size = Utils.dipToPixels(72)
        val params = LinearLayout.LayoutParams(size, size)
        params.bottomMargin = padding
        image.layoutParams = params
        stickerView.drawable?.let { source ->
            image.setImageDrawable(object : Drawable() {
                private val sourceBounds = Rect()

                override fun draw(canvas: Canvas) {
                    source.copyBounds(sourceBounds)
                    source.bounds = bounds
                    try {
                        source.draw(canvas)
                    } finally {
                        source.bounds = sourceBounds
                    }
                    invalidateSelf()
                }

                override fun getIntrinsicWidth(): Int = source.intrinsicWidth

                override fun getIntrinsicHeight(): Int = source.intrinsicHeight

                override fun setAlpha(alpha: Int) = Unit

                override fun setColorFilter(colorFilter: ColorFilter?) = Unit

                @Deprecated("Deprecated in Java")
                override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
            })
        }
        linearLayout.addView(image)

        val text = TextView(context)
        text.text = context.getString(R.string.do_you_want_to_send_sticker)
        text.textAlignment = View.TEXT_ALIGNMENT_CENTER
        linearLayout.addView(text)


        dialog.setView(linearLayout)
        dialog.setPositiveButton(
            context.getString(R.string.send)
        ) { _, _ -> view.performClick() }
        dialog.setNegativeButton(
            context.getString(R.string.cancel),
            null
        )
        dialog.show()
    }


    override fun getPluginName(): String {
        return "Stickers"
    }

    companion object {
        const val MULTI_SELECT_SEARCH_DEPTH = 3
        val MULTI_SELECT_VIEWS = listOf(
            "icon_unselected_circle",
            "icon_selected_circle",
            "icon_background_panel",
            "sticker_disable_foreground",
            "multiselect_checkmark_icon",
            "multiselect_disabled_panel"
        )
    }
}
