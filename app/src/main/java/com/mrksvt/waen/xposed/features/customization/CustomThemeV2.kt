package com.mrksvt.waen.xposed.features.customization

import android.Manifest
import android.R as AndroidR
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import com.mrksvt.waen.utils.ColorReplacement.replaceColors
import com.mrksvt.waen.utils.DrawableColors.replaceColor
import com.mrksvt.waen.utils.IColors
import com.mrksvt.waen.views.WallpaperView
import com.mrksvt.waen.xposed.core.Feature
import com.mrksvt.waen.xposed.core.ViewHookDispatcher
import com.mrksvt.waen.xposed.core.WppCore
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator
import com.mrksvt.waen.xposed.utils.DesignUtils
import com.mrksvt.waen.xposed.utils.ReflectionUtils
import com.mrksvt.waen.xposed.utils.Utils
import de.robv.android.xposed.XC_MethodHook
import android.content.SharedPreferences 
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.ref.WeakReference
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

class CustomThemeV2(loader: ClassLoader, preferences:SharedPreferences) :
    Feature(loader, preferences) {

    companion object {
        private val SYSTEM_BAR_BACKGROUNDS =
            intArrayOf(AndroidR.id.statusBarBackground, AndroidR.id.navigationBarBackground)

        @JvmStatic
        private fun processColors(color: String, mapColors: HashMap<String, String>) {
            val inputColorFull: String = when (color.length) {
                7 -> {
                    "#ff" + color.substring(1)
                }
                9 -> {
                    "#ff" + color.substring(3)
                }
                else -> {
                    return
                }
            }

            val inputR: Int
            val inputG: Int
            val inputB: Int
            try {
                inputR = inputColorFull.substring(3, 5).toInt(16)
                inputG = inputColorFull.substring(5, 7).toInt(16)
                inputB = inputColorFull.substring(7, 9).toInt(16)
            } catch (_: NumberFormatException) {
                return
            }

            for (c in mapColors.keys) {
                val value = mapColors[c]

                if (c.length == 9) {
                    var finalColorStr = inputColorFull

                    if (value != null && value.length == 9 && !value.startsWith("#ff")) {
                        try {
                            val existingAlphaInt = value.substring(1, 3).toInt(16)
                            val alphaFactor = existingAlphaInt / 255.0f

                            var newR = (inputR * alphaFactor + 255 * (1 - alphaFactor)).toInt()
                            var newG = (inputG * alphaFactor + 255 * (1 - alphaFactor)).toInt()
                            var newB = (inputB * alphaFactor + 255 * (1 - alphaFactor)).toInt()

                            newR = newR.coerceIn(0, 255)
                            newG = newG.coerceIn(0, 255)
                            newB = newB.coerceIn(0, 255)

                            finalColorStr = "#ff%02x%02x%02x".format(newR, newG, newB)

                        } catch (_: NumberFormatException) {
                            finalColorStr = inputColorFull
                        }
                    }
                    mapColors[c] = finalColorStr

                } else if (c.length == 7) {
                    mapColors[c] = inputColorFull.substring(3)
                }
            }
        }
    }

    private var wallAlpha: HashMap<String, String>? = null
    private var navAlpha: HashMap<String, String>? = null
    private var toolbarAlpha: HashMap<String, String>? = null
    private var properties: Properties? = null
    private val resolvedColors = ConcurrentHashMap<Int, Int>()

    @Volatile
    private var conversationBackgroundColors: Map<Int, Int> = emptyMap()

    @Volatile
    private var colorsReady = false

    @Volatile
    private var conversationCheck: ConversationCheck? = null

    private val toolbarIds by lazy {
        intArrayOf(
            Utils.getID("toolbar", "id"),
            Utils.getID("toolbar_container", "id")
        ).filter { it > 0 }.toIntArray()
    }

    @Throws(Throwable::class)
    override fun doHook() {
        properties = Utils.getProperties(prefs, "custom_css", "custom_filters")
        hookTheme()
        if (DesignUtils.shouldUseMonetColors(prefs)) {
            hookChatInfoTheme()
            runCatching { hookDefaultChatWallpaper() }.onFailure {
                log("Default Monet wallpaper unavailable: $it")
            }
        }
        hookThemeSchemes()
        hookWallpaper()
        XposedBridge.hookAllMethods(
            XposedHelpers.findClass("android.app.ActivityThread", classLoader),
            "handleRelaunchActivity",
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    loadAndApplyColors()
                    loadAndApplyColorsWallpaper()
                }
            })
    }

    private fun hookThemeSchemes() {
        val selectedScheme = runCatching {
            Unobfuscator.loadSelectedThemeSchemeMethod(classLoader)
        }.onFailure { logDebug("Theme schemes not found: ${it.message}") }
            .getOrNull() ?: return
        val defaultScheme = runCatching {
            Unobfuscator.loadDefaultThemeSchemeField(classLoader).apply { isAccessible = true }
        }.onFailure { logDebug("Default theme scheme not found: ${it.message}") }
            .getOrNull() ?: return

        XposedBridge.hookMethod(selectedScheme, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!isCustomColorsEnabled()) return
                val fieldValue = defaultScheme.get(param.args[0]) ?: return
                val default = if (selectedScheme.returnType.isInstance(fieldValue)) fieldValue else {
                    runCatching { XposedHelpers.callMethod(fieldValue, "getValue") }.getOrNull()
                } ?: return
                if (selectedScheme.returnType.isInstance(default)) param.result = default
            }
        })
    }

    private fun isCustomColorsEnabled(): Boolean =
        prefs.getBoolean("changecolor", false) ||
                properties?.getProperty("change_colors") == "true"

    private fun loadAndApplyColorsWallpaper() {
        val customWallpaper = prefs.getBoolean("wallpaper", false)

        if (customWallpaper || properties?.containsKey("wallpaper") == true) {
            wallAlpha = HashMap(IColors.colors)
            val wallpaperAlpha = if (customWallpaper) prefs.getInt("wallpaper_alpha", 30)
            else Utils.tryParseInt(properties?.getProperty("wallpaper_alpha"), 30)
            wallAlpha?.let { replaceTransparency(it, (100 - wallpaperAlpha) / 100.0f) }

            navAlpha = HashMap(IColors.colors)
            val wallpaperAlphaNav = if (customWallpaper) prefs.getInt("wallpaper_alpha_navigation", 30)
            else Utils.tryParseInt(properties?.getProperty("wallpaper_alpha_navigation"), 30)
            navAlpha?.let { replaceTransparency(it, (100 - wallpaperAlphaNav) / 100.0f) }

            toolbarAlpha = HashMap(IColors.colors)
            val wallpaperToolbarAlpha = if (customWallpaper) prefs.getInt("wallpaper_alpha_toolbar", 30)
            else Utils.tryParseInt(properties?.getProperty("wallpaper_alpha_toolbar"), 30)
            toolbarAlpha?.let { replaceTransparency(it, (100 - wallpaperToolbarAlpha) / 100.0f) }
        }
    }

    @Throws(Exception::class)
    private fun hookWallpaper() {
        if (!prefs.getBoolean("wallpaper", false)) return

        loadAndApplyColorsWallpaper()
        properties?.let { WallpaperView.prefetch(Utils.application, prefs, it) }
        val homeActivityClass = WppCore.homeActivityClass

        XposedHelpers.findAndHookMethod(
            homeActivityClass, "onCreate", Bundle::class.java,
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as Activity
                    if (ContextCompat.checkSelfPermission(
                            activity,
                            Manifest.permission.READ_MEDIA_IMAGES
                        ) == PackageManager.PERMISSION_GRANTED
                        || ContextCompat.checkSelfPermission(
                            activity,
                            Manifest.permission.READ_EXTERNAL_STORAGE
                        ) == PackageManager.PERMISSION_GRANTED
                    ) {
                        val rootView = activity.findViewById<View>(Utils.getID("root_view", "id"))
                        injectWallpaper(rootView)
                        keepSystemBarsRedrawn(activity.window, rootView)
                    }
                }
            })

        val actionModeBarId = Utils.getID("action_mode_bar", "id")
        ViewHookDispatcher.onAttachedToWindow { view ->
            if (actionModeBarId > 0 && view.id == actionModeBarId)
                view.background = DesignUtils.getPrimarySurfaceColor().toDrawable()
        }

        val hookFragmentView = Unobfuscator.loadFragmentViewMethod(classLoader)

        XposedBridge.hookMethod(
            hookFragmentView,
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (checkNotHomeActivity()) return
                    val viewGroup = param.result as ViewGroup
                    replaceColors(viewGroup, wallAlpha)
                }
            })

        val loadTabFrameClass = Unobfuscator.loadTabFrameClass(classLoader)
        ViewHookDispatcher.onFrameLayoutMeasured { viewGroup ->
            if (!loadTabFrameClass.isInstance(viewGroup)) return@onFrameLayoutMeasured
            if (!colorsReady || checkNotHomeActivity()) return@onFrameLayoutMeasured
            val background = viewGroup.background
            replaceColor(background, navAlpha)
        }
    }

    @Throws(Throwable::class)
    fun hookTheme() {
        loadAndApplyColors()

        XposedBridge.hookAllMethods(
            AssetManager::class.java, "getResourceValue",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val typedValue = param.args[2] as TypedValue
                    if (typedValue.type >= TypedValue.TYPE_FIRST_INT
                        && typedValue.type <= TypedValue.TYPE_LAST_INT
                    ) {
                        if (typedValue.data == 0) return
                        if (checkNotApplyColor(typedValue.data)) return
                        typedValue.data = mapColor(typedValue.data)
                    }
                }
            })

        val resourceImpl = XposedHelpers.findClass("android.content.res.ResourcesImpl", classLoader)

        XposedBridge.hookAllMethods(
            resourceImpl, "loadDrawable",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val drawable = param.result as Drawable
                    replaceColor(drawable, IColors.colors)
                }
            })

        XposedBridge.hookAllMethods(
            resourceImpl, "loadColorStateList",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val colorStateList = param.result as ColorStateList
                    val mColors =
                        XposedHelpers.getObjectField(colorStateList, "mColors") as IntArray
                    for (i in mColors.indices) {
                        mColors[i] = mapColor(mColors[i])
                    }
                }
            })
        val intBgHook = IntBgColorHook()
        XposedHelpers.findAndHookMethod(Paint::class.java, "setColor", Int::class.javaPrimitiveType, intBgHook)

        val filterItemClass = Unobfuscator.loadFilterItemClass(classLoader)

        XposedBridge.hookAllConstructors(
            filterItemClass,
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val arg = param.args[0]
                    if (arg !is View) return
                    val textView = arg.findViewById<TextView>(Utils.getID("text_view", "id"))
                    if (textView != null) {
                        textView.setTextColor(DesignUtils.getPrimaryTextColor())
                    }
                }
            })
    }

    private fun hookDefaultChatWallpaper() {
        // This factory is used for DEFAULT wallpapers. Custom images and
        // COLOR_WITH_WA_OVERLAY palettes create their drawables separately.
        val factory = Unobfuscator.loadDefaultDoodleWallpaperMethod(classLoader)
        require(Drawable::class.java.isAssignableFrom(factory.returnType))
        val backdropFields = WallpaperDrawableFields.ofType(
            factory.returnType, Int::class.javaPrimitiveType!!
        )
        val paintFields = WallpaperDrawableFields.ofType(factory.returnType, Paint::class.java)
        var reportedFailure = false

        XposedBridge.hookMethod(factory, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val drawable = param.result as? Drawable ?: return
                runCatching {
                    val nightMode = DesignUtils.isNightMode()
                    val surface = resolveMonetColor(
                        if (nightMode) "system_neutral1_900" else "system_neutral1_10"
                    )
                    val accent = resolveMonetColor(
                        if (nightMode) "system_accent1_300" else "system_accent1_600"
                    )
                    if (surface == 0 || accent == 0) return
                    // Tint the alpha texture itself. A matrix over the composed
                    // wallpaper can turn the doodles gray when resource hooks
                    // have already replaced the drawable's backdrop with Monet.
                    val patternPaint = paintFields.mapNotNull { it.get(drawable) as? Paint }
                        .single { it.shader is BitmapShader }
                    // Ignore non-color integers (counters, dimensions, etc.).
                    WallpaperDrawableFields.backdrop(drawable, backdropFields)
                        ?.setInt(drawable, surface)
                    patternPaint.colorFilter = PorterDuffColorFilter(
                        MonetWallpaperColors.doodleColor(surface, accent),
                        PorterDuff.Mode.SRC_IN
                    )
                    drawable.invalidateSelf()
                }.onFailure {
                    if (!reportedFailure) {
                        reportedFailure = true
                        log("Default Monet wallpaper tint failed: $it")
                    }
                }
            }
        })
    }

    private fun hookChatInfoTheme() {
        // InfoCard draws its own content rectangle over View.background. Its
        // XML color bypasses drawable/resource tinting and setContentColor.
        // Set that semantic surface immediately before drawing, including after
        // WhatsApp rebinds a card. Subclasses inherit this drawing method.
        val infoCard = XposedHelpers.findClass("com.whatsapp.ui.coreui.InfoCard", classLoader)
        val setContentColor =
            runCatching { infoCard.getMethod("setContentColor", Int::class.javaPrimitiveType) }
                .getOrNull() ?: return
        XposedBridge.hookAllMethods(infoCard, "onDraw", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (param.args.firstOrNull() !is Canvas) return
                val view = param.thisObject as? View ?: return
                ChatInfoTheme.safelyApply {
                    ChatInfoTheme.cardContentColor(view)?.let { setContentColor.invoke(view, it) }
                }
            }
        })
        WppCore.addListenerActivity { activity, type ->
            if (type != WppCore.ActivityChangeState.ChangeType.RESUMED ||
                !ChatInfoTheme.isChatInfo(activity)
            ) return@addListenerActivity
            val root = activity.window.decorView
            root.post { ChatInfoTheme.safelyApply { ChatInfoTheme.applyTree(root) } }
        }
        ViewHookDispatcher.onAttachedToWindow { view ->
            val activity = WppCore.getCurrentActivity() ?: return@onAttachedToWindow
            if (!ChatInfoTheme.isChatInfo(activity)) return@onAttachedToWindow
            view.post { ChatInfoTheme.safelyApply { ChatInfoTheme.apply(view) } }
        }
    }

    fun loadAndApplyColors() {
        colorsReady = false
        resolvedColors.clear()
        conversationBackgroundColors = emptyMap()
        IColors.initColors()

        var primaryColorInt = prefs.getInt("primary_color", 0)
        var textColorInt = prefs.getInt("text_color", 0)
        var backgroundColorInt = prefs.getInt("background_color", 0)
        val changeColorEnabled = prefs.getBoolean("changecolor", false)
        val useMonetColors = DesignUtils.shouldUseMonetColors(prefs)

        if (useMonetColors) {
            val primaryMonetColor = resolveMonetColor(
                if (DesignUtils.isNightMode()) "system_accent1_300" else "system_accent1_600"
            )
            val textMonetColor = resolveMonetColor(
                if (DesignUtils.isNightMode()) "system_neutral1_100" else "system_neutral1_900"
            )
            val backgroundMonetColor = resolveMonetColor(
                if (DesignUtils.isNightMode()) "system_neutral1_900" else "system_neutral1_10"
            )

            if (primaryMonetColor != 0) primaryColorInt = primaryMonetColor
            if (textMonetColor != 0) textColorInt = textMonetColor
            if (backgroundMonetColor != 0) backgroundColorInt = backgroundMonetColor
        }

        var primaryColor =
            DesignUtils.checkSystemColor(properties?.getProperty("primary_color", "0"))
        var textColor =
            DesignUtils.checkSystemColor(properties?.getProperty("text_color", "0"))
        var backgroundColor =
            DesignUtils.checkSystemColor(properties?.getProperty("background_color", "0"))

        if (changeColorEnabled) {
            primaryColor = if (primaryColorInt == 0) "0" else IColors.toString(primaryColorInt)
            textColor = if (textColorInt == 0) "0" else IColors.toString(textColorInt)
            backgroundColor = if (backgroundColorInt == 0) "0" else IColors.toString(backgroundColorInt)
        }

        if (!DesignUtils.isNightMode()) {
            IColors.textColors.clear()
            IColors.textColors.putAll(IColors.backgroundColors)
            IColors.backgroundColors.clear()
        }

        if (changeColorEnabled || properties?.getProperty("change_colors") == "true") {
            if (primaryColor != "0" && DesignUtils.isValidColor(primaryColor)) {
                processColors(primaryColor, IColors.primaryColors)
                processColors(primaryColor, IColors.alphacolors)
            }

            if (textColor != "0" && DesignUtils.isValidColor(textColor)) {
                processColors(textColor, IColors.textColors)
            }

            if (backgroundColor != "0" && DesignUtils.isValidColor(backgroundColor)) {
                processColors(backgroundColor, IColors.backgroundColors)
            }

            val entries = IColors.alphacolors.entries
            val newAlphaColors = HashMap<String, String>()
            for (entry in entries) {
                val color = IColors.primaryColors[entry.key]
                if (color == null) {
                    newAlphaColors[entry.key] = entry.value
                    continue
                }
                val realColor = entry.value
                newAlphaColors[color] = realColor
            }
            IColors.alphacolors = newAlphaColors
        }

        IColors.colors.putAll(IColors.primaryColors)
        IColors.colors.putAll(IColors.textColors)
        IColors.colors.putAll(IColors.backgroundColors)
        if (useMonetColors) {
            conversationBackgroundColors = ConversationBackgroundColors.palette(
                DesignUtils.isNightMode(), backgroundColorInt
            )
            for ((original, replacement) in conversationBackgroundColors) {
                IColors.colors[IColors.toString(original)] = IColors.toString(replacement)
            }
        }
        IColors.primaryColors.clear()
        IColors.textColors.clear()

        if (!DesignUtils.isNightMode()) {
            IColors.backgroundColors.clear()
            IColors.backgroundColors["#ff1b8755"] = "#ffffffff"
            IColors.backgroundColors["#ffffffff"] = "#ffffffff"
            IColors.backgroundColors["ffffff"] = "ffffff"
        }
        colorsReady = true
    }

    @SuppressLint("DiscouragedApi")
    private fun resolveMonetColor(resourceName: String): Int {
        var colorRes = Resources.getSystem().getIdentifier(resourceName, "color", "android")
        if (colorRes == 0) {
            try {
                colorRes = android.R.color::class.java.getField(resourceName).getInt(null)
            } catch (_: Throwable) {
                return 0
            }
        }
        if (colorRes == 0) return 0
        return try {
            ContextCompat.getColor(Utils.application, colorRes)
        } catch (_: Throwable) {
            0
        }
    }

    private fun replaceTransparency(wallpaperColors: HashMap<String, String>?, mAlpha: Float) {
        if (wallpaperColors == null) return
        val clampedAlpha = mAlpha.coerceIn(0f, 1f)
        val alphaInt = (clampedAlpha * 255).roundToInt()
        var hexAlpha = Integer.toHexString(alphaInt)
        if (hexAlpha.length == 1) hexAlpha = "0$hexAlpha"
        val keysToIterate = HashSet(IColors.backgroundColors.keys)

        for (c in keysToIterate) {
            val oldColor = wallpaperColors.getOrDefault(c, IColors.backgroundColors[c])
            if (oldColor == null || oldColor.length < 9 || !oldColor.startsWith("#")) continue
            val newColor = "#$hexAlpha${oldColor.substring(3)}"
            wallpaperColors[c] = newColor
            wallpaperColors[oldColor] = newColor
        }
    }

    private fun injectWallpaper(view: View?) {
        val content = view as ViewGroup
        val rootView = content.getChildAt(0) as ViewGroup

        val header = content.findViewById<ViewGroup>(Utils.getID("header", "id"))
        header.background = null
        header.backgroundTintList = null
        val toolbarContainer =
            content.findViewById<ViewGroup>(Utils.getID("toolbar_container", "id"))
        if (toolbarContainer != null) {
            toolbarContainer.background = null
            toolbarContainer.backgroundTintList = null
        }
        val toolbar = content.findViewById<View>(Utils.getID("toolbar", "id"))
        val firstChild = header.getChildAt(0)
        if (firstChild != null && toolbar != firstChild) {
            firstChild.background = null
            firstChild.backgroundTintList = null
        }
        toolbar.background = null
        toolbar.backgroundTintList = null
        replaceColors(toolbar, toolbarAlpha)
        XposedHelpers.findAndHookMethod(
            View::class.java, "setBackgroundColor", Int::class.javaPrimitiveType,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val target = param.thisObject as? View ?: return
                    if (target.id !in toolbarIds) return
                    if (target == toolbarContainer || target == toolbar) {
                        val color =
                            toolbarAlpha?.get(IColors.toString(param.args[0] as Int))
                        if (color != null) {
                            param.args[0] = IColors.parseColor(color)
                        }
                    }
                }
            })
        val frameLayout = WallpaperView(rootView.context, prefs, properties)
        rootView.addView(frameLayout, 0)
    }

    private fun mapColor(color: Int): Int =
        resolvedColors[color] ?: IColors.getFromIntColor(color, IColors.colors).also {
            resolvedColors[color] = it
        }

    /**
     * WhatsApp menaruh background system bar di decor view. Di beberapa perangkat bar itu
     * digambar ulang tanpa warna kita, jadi tiap frame sebelum draw kita minta invalidate
     * supaya warna hasil recolor dipakai lagi.
     */
    private fun keepSystemBarsRedrawn(window: Window, rootView: View?) {
        val decor = window.decorView
        decor.viewTreeObserver.addOnPreDrawListener {
            var clearBar = false
            for (id in SYSTEM_BAR_BACKGROUNDS) {
                val bar = decor.findViewById<View>(id)
                if (bar != null && bar.isShown) bar.invalidate() else clearBar = true
            }
            if (clearBar && rootView?.isAttachedToWindow == true) rootView.invalidate()
            true
        }
    }

    private class ConversationCheck(activity: Activity, val isConversation: Boolean) {
        val activity = WeakReference(activity)
    }

    private fun isConversation(activity: Activity): Boolean {
        val cached = conversationCheck
        if (cached != null && cached.activity.get() === activity) return cached.isConversation
        val result = activity.javaClass.simpleName == "Conversation"
        conversationCheck = ConversationCheck(activity, result)
        return result
    }

    private fun checkNotHomeActivity(): Boolean {
        val homeClass = WppCore.homeActivityClass
        val currentActivity = WppCore.getCurrentActivity()
        return (currentActivity == null || !homeClass.isInstance(currentActivity))
    }

    private fun checkNotApplyColor(color: Int): Boolean {
        if (color == 0xff12181c.toInt() || conversationBackgroundColors.containsKey(color)) {
            return false
        }
        val activity = WppCore.getCurrentActivity()
        if (activity != null && isConversation(activity)
            && ReflectionUtils.isCalledFromStrings("getValue")
            && !ReflectionUtils.isCalledFromStrings("android.view")
        ) {
            return true
        }
        return false
    }

    override fun getPluginName(): String {
        return "Custom Theme V2"
    }

    inner class IntBgColorHook : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            val color = param.args[0] as Int
            when (val obj = param.thisObject) {
                is TextView -> {
                    val id = Utils.getID("conversations_row_message_count", "id")
                    if (obj.id == id) return
                }
                is Paint -> {
                    val currentActivity = WppCore.getCurrentActivity() ?: return
                    // Chat bubbles have their own hooks. Only replace stock
                    // backdrop colors here, keeping text and bubbles untouched.
                    if (isConversation(currentActivity)) {
                        conversationBackgroundColors[color]?.let { param.args[0] = it }
                        return
                    }
                    val mappedColor = mapColor(color)
                    // Collapsing info headers update their scrim after resume.
                    param.args[0] = if (DesignUtils.shouldUseMonetColors(prefs)
                        && ChatInfoTheme.isChatInfo(currentActivity)
                    ) ChatInfoTheme.replaceSurfaceColor(mappedColor) else mappedColor
                    return
                }
            }
            param.args[0] = mapColor(color)
        }
    }
}
