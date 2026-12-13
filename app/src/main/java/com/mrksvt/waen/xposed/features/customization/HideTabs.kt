package com.mrksvt.waen.xposed.features.customization

import android.os.Bundle
import android.view.MenuItem
import android.view.View
import com.mrksvt.waen.xposed.core.Feature
import com.mrksvt.waen.xposed.core.ViewHookDispatcher
import com.mrksvt.waen.xposed.core.WppCore
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator
import com.mrksvt.waen.xposed.utils.ReflectionUtils
import de.robv.android.xposed.XC_MethodHook
import android.content.SharedPreferences 
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

class HideTabs(loader: ClassLoader, preferences:SharedPreferences) : Feature(loader, preferences) {

    private var mTabPagerInstance: Any? = null

    @Throws(Throwable::class)
    override fun doHook() {
        prefs.getString("bottom_bar_mode", null)?.toIntOrNull()?.let { applyBottomBarMode(it) }

        val hidetabs = prefs.getStringSet("hidetabs", null)
        val igstatus = prefs.getBoolean("igstatus", false)
        if (hidetabs.isNullOrEmpty()) return

        val hideTabsList = hidetabs.map { it.toInt() }

        val onCreateTabList = Unobfuscator.loadTabListMethod(classLoader)
        logDebug(Unobfuscator.getMethodDescriptor(onCreateTabList))

        XposedBridge.hookMethod(onCreateTabList, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                @Suppress("UNCHECKED_CAST")
            val tabs = param.result as ArrayList<Int>
                for (item in hideTabsList) {
                    if (item != SeparateGroup.STATUS || !igstatus) {
                        tabs.remove(item)
                    }
                }
            }
        })

        val onTabItemAddMethod = Unobfuscator.loadOnTabItemAddMethod(classLoader)
        XposedBridge.hookMethod(onTabItemAddMethod, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val menuItem = param.result as MenuItem
                val menuItemId = menuItem.itemId
                if (hideTabsList.contains(menuItemId)) {
                    menuItem.isVisible = false
                }
            }
        })

        val loadTabFrameClass = Unobfuscator.loadTabFrameClass(classLoader)
        logDebug(loadTabFrameClass)

        ViewHookDispatcher.onFrameLayoutMeasured { rootView ->
            if (!loadTabFrameClass.isInstance(rootView)) return@onFrameLayoutMeasured
            if (SeparateGroup.tabs.isNotEmpty()) {
                val arr = ArrayList(SeparateGroup.tabs)
                arr.removeAll(hideTabsList.toSet())
                if (arr.size == 1) {
                    rootView.visibility = View.GONE
                }
            }
            for (item in hideTabsList) {
                val view = rootView.findViewById<View>(item)
                if (view != null) {
                    view.visibility = View.GONE
                }
            }
        }

        XposedHelpers.findAndHookMethod(WppCore.homeActivityClass, "onCreate", Bundle::class.java, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val tabsPagerClass = WppCore.tabsPagerClass
                val tabsField = ReflectionUtils.getFieldByType(param.thisObject.javaClass, tabsPagerClass)
                mTabPagerInstance = tabsField!!.get(param.thisObject)
            }
        })

        val onMenuItemSelected = Unobfuscator.loadOnMenuItemSelected(classLoader)

        XposedBridge.hookMethod(onMenuItemSelected, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (param.thisObject == mTabPagerInstance) {
                    val index = param.args[0] as Int
                    val idxAtual = XposedHelpers.callMethod(param.thisObject, "getCurrentItem") as Int
                    param.args[0] = getNewTabIndex(hideTabsList, idxAtual, index)
                }
            }
        })

        XposedHelpers.findAndHookMethod(
            "androidx.viewpager.widget.ViewPager", classLoader, "addView",
            classLoader.loadClass("android.view.View"),
            Int::class.javaPrimitiveType,
            classLoader.loadClass($$"android.view.ViewGroup$LayoutParams"),
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.thisObject != mTabPagerInstance) return
                    for (item in hideTabsList) {
                        val index = SeparateGroup.tabs.indexOf(item)
                        if (index == -1) continue
                        if (param.args[1] as Int == index) {
                            (param.args[0] as View).visibility = View.GONE
                        }
                    }
                }
            })
    }

    override fun getPluginName(): String {
        return "Hide Tabs"
    }

    private fun applyBottomBarMode(mode: Int) {
        val bottomNavigationViewClass = Unobfuscator.loadBottomNavigationViewClass(classLoader)

        // XposedHelpers.findMethodExact only looks at declared methods, while
        // setLabelVisibilityMode lives on a superclass in 2.26.49.x.
        runCatching {
            var current: Class<*>? = bottomNavigationViewClass
            while (current != null) {
                val method = current.declaredMethods.firstOrNull {
                    it.name == "setLabelVisibilityMode" && it.parameterTypes.size == 1 &&
                        (it.parameterTypes[0] == Int::class.javaPrimitiveType ||
                            it.parameterTypes[0] == Int::class.javaObjectType)
                }
                if (method != null) {
                    XposedBridge.hookMethod(method, object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            param.args[0] = mode
                        }
                    })
                    return@runCatching
                }
                current = current.superclass
            }
            logDebug("Bottom bar label mode method not found")
        }.onFailure { logDebug("Bottom bar label mode unavailable: ${it.message}") }

        runCatching {
            XposedBridge.hookAllConstructors(bottomNavigationViewClass, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    XposedHelpers.callMethod(param.thisObject, "setLabelVisibilityMode", mode)
                }
            })
        }.onFailure { logDebug("Bottom bar label mode constructor hook unavailable: ${it.message}") }
    }

    private fun getNewTabIndex(hidetabs: List<Int>, indexAtual: Int, index: Int): Int {
        if (SeparateGroup.tabs.size <= index) return index
        val tabIsHidden = hidetabs.contains(SeparateGroup.tabs[index])
        if (!tabIsHidden) return index
        val newIndex = if (index > indexAtual) index + 1 else index - 1
        if (newIndex < 0) return 0
        if (newIndex >= SeparateGroup.tabs.size) return indexAtual
        return getNewTabIndex(hidetabs, indexAtual, newIndex)
    }
}
