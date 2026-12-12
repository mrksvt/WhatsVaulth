package com.mrksvt.waen

import android.annotation.SuppressLint
import android.content.ContextWrapper
import android.content.res.XModuleResources
import android.view.Window
import android.view.WindowManager
import androidx.preference.PreferenceManager
import com.mrksvt.waen.activities.MainActivity

import com.mrksvt.waen.xposed.bridge.ScopeHook
import com.mrksvt.waen.xposed.core.FeatureLoader
import com.mrksvt.waen.xposed.downgrade.Patch
import de.robv.android.xposed.IXposedHookInitPackageResources
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_InitPackageResources.InitPackageResourcesParam
import de.robv.android.xposed.callbacks.XC_LoadPackage

class WppXposed : IXposedHookLoadPackage, IXposedHookInitPackageResources, IXposedHookZygoteInit {

    private var MODULE_PATH: String? = null

    companion object {
        private var pref: XSharedPreferences? = null

        @JvmStatic
        var ResParam: InitPackageResourcesParam? = null

        @JvmStatic
        fun getPref(): XSharedPreferences {
            return pref ?: XSharedPreferences(
                BuildConfig.APPLICATION_ID,
                BuildConfig.APPLICATION_ID + "_preferences"
            ).apply {
                makeWorldReadable()
                reload()
                pref = this
            }
        }
    }

    @Throws(Throwable::class)
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val packageName = lpparam.packageName
        val classLoader = lpparam.classLoader

        if (packageName == BuildConfig.APPLICATION_ID) {
            XposedHelpers.findAndHookMethod(
                MainActivity::class.java.name,
                classLoader,
                "isXposedEnabled",
                XC_MethodReplacement.returnConstant(true)
            )

            @Suppress("DEPRECATION")
            @SuppressLint("WorldReadableFiles")
            XposedHelpers.findAndHookMethod(
                PreferenceManager::class.java.name,
                classLoader,
                "getDefaultSharedPreferencesMode",
                XC_MethodReplacement.returnConstant(ContextWrapper.MODE_WORLD_READABLE)
            )

            XposedHelpers.findAndHookMethod(
                "android.app.ContextImpl", classLoader, "checkMode", Int::class.javaPrimitiveType!!, XC_MethodReplacement.DO_NOTHING)
            return
        }

        Patch.handleLoadPackage(lpparam)

        ScopeHook.hook(lpparam)

        if ((packageName == FeatureLoader.PACKAGE_WPP && App.isOriginalPackage) || packageName == FeatureLoader.PACKAGE_BUSINESS) {
            if (lpparam.isFirstApplication) { // I believe this may fix the problem when using multiple accounts, not yet tested
                XposedBridge.log("[•] This package: ${lpparam.packageName}")
                FeatureLoader.start(classLoader, lpparam.appInfo.sourceDir)
                disableSecureFlag()
            }
        }
    }

    @Throws(Throwable::class)
    override fun handleInitPackageResources(resparam: InitPackageResourcesParam) {
        val packageName = resparam.packageName

        if (packageName != FeatureLoader.PACKAGE_WPP && packageName != FeatureLoader.PACKAGE_BUSINESS) {
            return
        }

        val modRes = XModuleResources.createInstance(currentModulePath(), resparam.res)
        ResParam = resparam
        val resourceClasses = listOf(
            R.array::class.java,
            R.string::class.java,
            R.drawable::class.java
        )
        resourceClasses.forEach {
            injectResources(it, modRes, resparam)
        }

    }

    private fun injectResources(
        clazz: Class<*>,
        modRes: XModuleResources?,
        resparam: InitPackageResourcesParam
    ) {
        var count = 0
        for (field in clazz.declaredFields) {
            try {
                field.isAccessible = true

                if (field.type === Int::class.javaPrimitiveType) {
                    val resId = field.getInt(null)
                    if (resId > 0x7f000000) {
                        count++
                        val replacementId = resparam.res.addResource(modRes, resId)
                        field.set(null, replacementId)
                    }
                } else if (field.type === IntArray::class.java) {
                    val resIds = field.get(null) as IntArray?
                    if (resIds != null) {
                        for (i in resIds.indices) {
                            if (resIds[i] > 0x7f000000) {
                                count++
                                resIds[i] = resparam.res.addResource(modRes, resIds[i])
                            }
                        }
                    }
                }
            } catch (_: Exception) {

            }
        }
        XposedBridge.log("Injected " + count + " resources for " + clazz.getSimpleName())
    }


    @Throws(Throwable::class)
    override fun initZygote(startupParam: IXposedHookZygoteInit.StartupParam) {
        MODULE_PATH = startupParam.modulePath
    }

    private fun currentModulePath(): String? {
        val knownPath = MODULE_PATH
        if (!knownPath.isNullOrBlank() && java.io.File(knownPath).isFile) return knownPath
        val context = runCatching { com.mrksvt.waen.xposed.utils.Utils.application }.getOrNull()
        return runCatching {
            context?.packageManager
                ?.getApplicationInfo(BuildConfig.APPLICATION_ID, 0)
                ?.sourceDir
                ?.takeIf { java.io.File(it).isFile }
        }.getOrNull() ?: knownPath
    }

    fun disableSecureFlag() {
        XposedHelpers.findAndHookMethod(
            Window::class.java,
            "setFlags",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            object : XC_MethodHook() {
                @Throws(Throwable::class)
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val flags = param.args[0] as Int
                    val mask = param.args[1] as Int
                    param.args[0] = flags and WindowManager.LayoutParams.FLAG_SECURE.inv()
                    param.args[1] = mask and WindowManager.LayoutParams.FLAG_SECURE.inv()
                }
            }
        )

        XposedHelpers.findAndHookMethod(
            Window::class.java,
            "addFlags",
            Int::class.javaPrimitiveType,
            object : XC_MethodHook() {
                @Throws(Throwable::class)
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val flags = param.args[0] as Int
                    val newFlags = flags and WindowManager.LayoutParams.FLAG_SECURE.inv()
                    param.args[0] = newFlags
                    if (newFlags == 0) {
                        param.result = null
                    }
                }
            }
        )
    }
}