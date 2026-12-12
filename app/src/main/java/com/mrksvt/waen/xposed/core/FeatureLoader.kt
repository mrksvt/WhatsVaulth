package com.mrksvt.waen.xposed.core

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.mrksvt.waen.BuildConfig
import com.mrksvt.waen.R
import com.mrksvt.waen.WppXposed
import com.mrksvt.waen.activities.CrashReportActivity
import com.mrksvt.waen.xposed.core.components.AlertDialogWpp
import com.mrksvt.waen.xposed.core.components.FMessageWpp
import com.mrksvt.waen.xposed.core.components.FStatusWpp
import com.mrksvt.waen.xposed.core.components.ProtocolTreeNodeWpp
import com.mrksvt.waen.xposed.core.components.SharedPreferencesWrapper
import com.mrksvt.waen.xposed.core.components.WaContactWpp
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator
import com.mrksvt.waen.xposed.core.devkit.UnobfuscatorCache
import com.mrksvt.waen.xposed.features.customization.BubbleColors
import com.mrksvt.waen.xposed.features.customization.ContactVerify
import com.mrksvt.waen.xposed.features.customization.CustomThemeV2
import com.mrksvt.waen.xposed.features.customization.CustomTime
import com.mrksvt.waen.xposed.features.customization.CustomToolbar
import com.mrksvt.waen.xposed.features.customization.CustomTick
import com.mrksvt.waen.xposed.features.customization.CustomView
import com.mrksvt.waen.xposed.features.customization.DefaultEmoji
import com.mrksvt.waen.xposed.features.customization.FilterGroups
import com.mrksvt.waen.xposed.features.customization.FloatingBottomBar
import com.mrksvt.waen.xposed.features.customization.HideSeenView
import com.mrksvt.waen.xposed.features.customization.HideTabs
import com.mrksvt.waen.xposed.features.customization.IGStatus
import com.mrksvt.waen.xposed.features.customization.SeparateGroup
import com.mrksvt.waen.xposed.features.customization.ShowOnline
import com.mrksvt.waen.xposed.features.general.AboutContactPicker
import com.mrksvt.waen.xposed.features.general.AntiRevoke
import com.mrksvt.waen.xposed.features.general.DeletedBackupViewer
import com.mrksvt.waen.xposed.features.general.DeletedMessageCapture
import com.mrksvt.waen.xposed.features.general.TrashRecovery
import com.mrksvt.waen.xposed.features.voice_tts.hooks.VoiceTTSFeature
import com.mrksvt.waen.xposed.features.general.CallType
import com.mrksvt.waen.xposed.features.general.CaptureDevice
import com.mrksvt.waen.xposed.features.general.ChatLimit
import com.mrksvt.waen.xposed.features.general.DeleteStatus
import com.mrksvt.waen.xposed.features.general.NewChat
import com.mrksvt.waen.xposed.features.general.MinorFixes
import com.mrksvt.waen.xposed.features.general.Others
import com.mrksvt.waen.xposed.features.general.PinnedLimit
import com.mrksvt.waen.xposed.features.general.SeenTick
import com.mrksvt.waen.xposed.features.general.ShareLimit
import com.mrksvt.waen.xposed.features.general.ShowEditMessage
import com.mrksvt.waen.xposed.features.general.Tasker
import com.mrksvt.waen.xposed.features.general.TickReceiptInfo
import com.mrksvt.waen.xposed.features.general.StatusExpirationTime
import com.mrksvt.waen.xposed.features.listeners.ContactItemListener
import com.mrksvt.waen.xposed.features.listeners.ConversationItemListener
import com.mrksvt.waen.xposed.features.listeners.MenuStatusListener
import com.mrksvt.waen.xposed.features.media.CallRecording
import com.mrksvt.waen.xposed.features.media.DownloadProfile
import com.mrksvt.waen.xposed.features.media.DownloadCoverPhoto
import com.mrksvt.waen.xposed.features.media.DownloadViewOnce
import com.mrksvt.waen.xposed.features.media.MediaPreview
import com.mrksvt.waen.xposed.features.media.MediaQuality
import com.mrksvt.waen.xposed.features.media.StatusDownload
import com.mrksvt.waen.xposed.features.media.AudioSpeedControl
import com.mrksvt.waen.xposed.features.media.UnsupportedAudioTranscode
import com.mrksvt.waen.xposed.features.media.VideoNoteDownloader
import com.mrksvt.waen.xposed.features.media.VoiceNoteQuality
import com.mrksvt.waen.xposed.features.others.ActivityController
import com.mrksvt.waen.xposed.features.others.AudioTranscript
import com.mrksvt.waen.xposed.features.others.BackupRestore
import com.mrksvt.waen.xposed.features.others.ComposerTranslator
import com.mrksvt.waen.xposed.features.others.Channels
import com.mrksvt.waen.xposed.features.others.ChatFilters
import com.mrksvt.waen.xposed.features.others.CopySelectionMessage
import com.mrksvt.waen.xposed.features.others.CopyStatus
import com.mrksvt.waen.xposed.features.others.DebugFeature
import com.mrksvt.waen.xposed.features.others.MarketingMessagesDebug
import com.mrksvt.waen.xposed.features.others.MarketingMessagesFix
import com.mrksvt.waen.xposed.features.others.PremiumMessageFix
import com.mrksvt.waen.xposed.features.others.DevEngineering
import com.mrksvt.waen.xposed.features.others.GroqTranslator
import com.mrksvt.waen.xposed.features.others.GoogleTranslate
import com.mrksvt.waen.xposed.features.others.GroupAdmin
import com.mrksvt.waen.xposed.features.others.JumpFirstMessage
import com.mrksvt.waen.xposed.features.others.MenuHome
import com.mrksvt.waen.xposed.features.others.Stickers
import com.mrksvt.waen.xposed.features.others.TextStatusComposer
import com.mrksvt.waen.xposed.features.others.ToastViewer
import com.mrksvt.waen.xposed.features.privacy.AntiWa
import com.mrksvt.waen.xposed.features.privacy.CallPrivacy
import com.mrksvt.waen.xposed.features.privacy.CustomPrivacy
import com.mrksvt.waen.xposed.features.privacy.DndMode
import com.mrksvt.waen.xposed.features.privacy.FreezeLastSeen
import com.mrksvt.waen.xposed.features.privacy.HideChat
import com.mrksvt.waen.xposed.features.privacy.HideSeen
import com.mrksvt.waen.xposed.features.privacy.LockedChatsEnhancer
import com.mrksvt.waen.xposed.features.privacy.TagMessage
import com.mrksvt.waen.xposed.features.privacy.TypingPrivacy
import com.mrksvt.waen.xposed.features.privacy.ViewOnce
import com.mrksvt.waen.xposed.spoofer.HookBL
import com.mrksvt.waen.xposed.utils.DesignUtils
import com.mrksvt.waen.xposed.utils.ReflectionUtils
import com.mrksvt.waen.xposed.utils.Utils
import de.robv.android.xposed.SELinuxHelper
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.util.Calendar
import java.util.Collections
import java.util.Date
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FeatureLoader {

    companion object {
        @JvmField
        var mApp: Application? = null

        lateinit var moduleContext: Context

        const val PACKAGE_WPP = "com.whatsapp"
        const val PACKAGE_BUSINESS = "com.whatsapp.w4b"

        private val list = ArrayList<ErrorItem>()
        private var supportedVersions: List<String>? = null
        private var currentVersion: String? = null
        private var crashHandlerInstalled = false

        private fun pluginIfPresent(className: String): Class<*>? {
            return try {
                Class.forName(className)
            } catch (_: Throwable) {
                null
            }
        }

        @JvmStatic
        fun start(loader: ClassLoader, sourceDir: String) {
            if (!Unobfuscator.initWithPath(sourceDir, loader)) {
                XposedBridge.log("Can't init dexkit")
                return
            }

            Utils.appClassLoader = loader

            XposedHelpers.findAndHookMethod(
                Instrumentation::class.java, "callApplicationOnCreate", Application::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        mApp = param.args[0] as Application
                        val application = mApp!!
                        val pref = getPreferences(application)
                        Feature.DEBUG = pref.getBoolean("enablelogs", true)
                        Utils.xprefs = pref
                        // Log file runtime punya toggle terpisah dari log verbose Xposed.
                        // Hanya tersedia dan aktif di build debug.
                        RuntimeLog.start(
                            application,
                            pref.getBoolean(RuntimeLogPolicy.PREF_KEY, true)
                        )

                        if (pref.getBoolean("bootloader_spoofer_custom", false)) {
                            HookBL.hook(loader, pref)
                            XposedBridge.log("Custom KeyBox is Injected")
                        }

                        val packageManager = application.packageManager
                        val packageInfo = packageManager.getPackageInfo(application.packageName, 0)
                        XposedBridge.log(packageInfo.versionName)
                        currentVersion = packageInfo.versionName
                        installCrashHandler(application, packageInfo.versionName.orEmpty())

                        val resIdArray = if (application.packageName == PACKAGE_WPP)
                            R.array.supported_versions_wpp
                        else
                            R.array.supported_versions_business

                        supportedVersions =
                            application.resources.getStringArray(resIdArray).toList()
                        application.registerActivityLifecycleCallbacks(WaCallback())
                        registerReceivers()

                        try {
                            initializeModuleContext()
                            val timeMillis = System.currentTimeMillis()
                            UnobfuscatorCache.init(application)
                            SharedPreferencesWrapper.hookInit(application.classLoader)
                            ReflectionUtils.initCache(application)

                            val isSupported = supportedVersions?.any { s ->
                                packageInfo.versionName?.startsWith(s.replace(".xx", "")) ?: false
                            } ?: false

                            if (!isSupported) {
                                disableExpirationVersion(application.classLoader)
                                if (!pref.getBoolean("bypass_version_check", false)) {
                                    val errorMsg = """
                                        Unsupported version: ${packageInfo.versionName}
                                        Only the function of ignoring the expiration of the WhatsApp version has been applied!
                                    """.trimIndent()
                                    throw Exception(errorMsg)
                                }
                            }

                            initComponents(loader, pref)
                            plugins(loader, pref, packageInfo.versionName!!)
                            sendEnabledBroadcast(application)

                            val totalTime = System.currentTimeMillis() - timeMillis
                            XposedBridge.log("Loaded Hooks in ${totalTime}ms")

                        } catch (e: Throwable) {
                            XposedBridge.log(e)
                            val error = ErrorItem().apply {
                                pluginName = "MainFeatures[Critical]"
                                whatsAppVersion = packageInfo.versionName
                                moduleVersion = BuildConfig.VERSION_NAME
                                message = e.message
                                errorDetail = e.stackTrace
                                    .filter { s ->
                                        !s.className.startsWith("android") && !s.className.startsWith(
                                            "com.android"
                                        )
                                    }
                                    .joinToString(prefix = "[", postfix = "]")
                            }
                            list.add(error)
                        } finally {
                            Unobfuscator.releaseDexKitResources()
                        }
                    }
                })

            XposedHelpers.findAndHookMethod(
                Activity::class.java, "onCreate", Bundle::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (param.thisObject.javaClass.simpleName != "HomeActivity") return
                        if (list.isNotEmpty()) {
                            val activity = param.thisObject as Activity
                            val msg = if (BuildConfig.DONATUR) {
                                list.joinToString("\n\n") { it.toHumanString(activity) }
                            } else {
                                list.joinToString("\n") { "${it.pluginName} - ${it.message}" }
                            }

                            AlertDialogWpp(activity)
                                .setTitle(activity.getString(R.string.error_detected))
                                .setMessage(
                                    "${activity.getString(R.string.version_error)}$msg\n\nCurrent Version: $currentVersion\nSupported Versions:\n${
                                        supportedVersions?.joinToString(
                                            "\n"
                                        )
                                    }"
                                )
                                .setPositiveButton(activity.getString(R.string.copy_to_clipboard)) { dialog, _ ->
                                    val clipboard =
                                        mApp?.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val clip = ClipData.newPlainText(
                                        "text",
                                        list.joinToString("\n") { it.toString() })
                                    clipboard.setPrimaryClip(clip)
                                    Toast.makeText(
                                        mApp,
                                        R.string.copied_to_clipboard,
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    dialog.dismiss()
                                }
                                .show()
                        }
                    }
                })
        }

        private fun getPreferences(context: Context): SharedPreferences {
            val pref = WppXposed.getPref()
            pref.reload()
            try {
                val fileCanRead =
                    SELinuxHelper.getAppDataFileService().checkFileAccess(pref.file.absolutePath, 4)
                if (fileCanRead) {
                    return pref
                }
            } catch (e: Exception) {
                XposedBridge.log(e)
            }
            XposedBridge.log("XSharedPreferences not accessible, using RemotePrefs fallback")
            return RemotePrefs(context).also { RemotePrefs.instance = it }
        }

        private fun initializeModuleContext() {
            try {
                val context = mApp!!.createPackageContext(
                    BuildConfig.APPLICATION_ID,
                    Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY
                )
                moduleContext = android.view.ContextThemeWrapper(context, R.style.AppTheme)
            } catch (_: PackageManager.NameNotFoundException) {
                throw PackageManager.NameNotFoundException(Utils.application.getString(R.string.alert_module_notfound))
            }
        }

        private fun installCrashHandler(application: Application, whatsAppVersion: String) {
            if (crashHandlerInstalled) return
            crashHandlerInstalled = true

            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    val crashInfo = buildCrashInfo(application, whatsAppVersion)
                    val intent = Intent().apply {
                        component = ComponentName(
                            BuildConfig.APPLICATION_ID,
                            CrashReportActivity::class.java.name
                        )
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        putExtra(CrashReportActivity.EXTRA_CRASH_INFO, crashInfo)
                        putExtra(
                            CrashReportActivity.EXTRA_CRASH_TRACE,
                            Log.getStackTraceString(throwable)
                        )
                    }
                    application.startActivity(intent)
                } catch (e: Throwable) {
                    XposedBridge.log(e)
                } finally {
                    if (previousHandler != null) {
                        previousHandler.uncaughtException(thread, throwable)
                    } else {
                        Runtime.getRuntime().exit(2)
                    }
                }
            }
        }

        private fun buildCrashInfo(application: Application, whatsAppVersion: String): String {
            val androidVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
            val deviceModel = listOf(Build.MANUFACTURER, Build.MODEL)
                .filter { it.isNotBlank() }
                .joinToString(" ")

            return listOf(
                "${application.getString(R.string.whatsapp_version)}: $whatsAppVersion",
                "${application.getString(R.string.whatsapp_package)}: ${application.packageName}",
                "${application.getString(R.string.wae_version)}: ${BuildConfig.VERSION_NAME}",
                "${application.getString(R.string.crash_android_version)}: $androidVersion",
                "${application.getString(R.string.device_model)}: $deviceModel"
            ).joinToString("\n")
        }


        @JvmStatic
        @Throws(Exception::class)
        fun disableExpirationVersion(classLoader: ClassLoader) {
            val expirationClass = Unobfuscator.loadExpirationClass(classLoader)
            val method =
                ReflectionUtils.findMethodUsingFilter(expirationClass) { m -> m.returnType == Date::class.java }
            XposedBridge.hookMethod(method, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val calendar = Calendar.getInstance().apply {
                        set(2099, 11, 31)
                    }
                    param.result = calendar.time
                }
            })
        }

        @Throws(Exception::class)
        private fun initComponents(loader: ClassLoader, pref: SharedPreferences) {
            FMessageWpp.initialize(loader)
            FStatusWpp.initialize(loader)
            ProtocolTreeNodeWpp.initialize(loader)
            AlertDialogWpp.initDialog(loader)
            WaContactWpp.initialize(loader)
            WppCore.initialize(loader, pref)
            DesignUtils.setPrefs(pref)
            Utils.init()

            WppCore.addListenerActivity { activity, type ->
                if (type == WppCore.ActivityChangeState.ChangeType.RESUMED) {
                    checkUpdate(activity)
                }
            }

        }

        private fun checkUpdate(activity: Activity) {
            if (WppCore.getPrivBoolean("need_restart", false)) {
                WppCore.setPrivBoolean("need_restart", false)
                try {
                    AlertDialogWpp(activity)
                        .setMessage(activity.getString(R.string.restart_wpp))
                        .setPositiveButton(activity.getString(R.string.yes)) { _, _ ->
                            if (!Utils.doRestart(activity)) {
                                Toast.makeText(
                                    activity,
                                    "Unable to rebooting activity",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                        .setNegativeButton(activity.getString(R.string.no), null)
                        .show()
                } catch (_: Throwable) {
                }
            }
        }

        @SuppressLint("WrongConstant")
        private fun registerReceivers() {
            val app = mApp ?: return

            // Reboot receiver
            val restartReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (context.packageName == intent.getStringExtra("PKG")) {
                        val appName =
                            context.packageManager.getApplicationLabel(context.applicationInfo)
                        Toast.makeText(
                            context,
                            "${context.getString(R.string.rebooting)} $appName...",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (!Utils.doRestart(context)) {
                            Toast.makeText(
                                context,
                                "Unable to rebooting $appName",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
            ContextCompat.registerReceiver(
                app, restartReceiver,
                IntentFilter("${BuildConfig.APPLICATION_ID}.WHATSAPP.RESTART"),
                ContextCompat.RECEIVER_EXPORTED
            )

            // Wpp receiver
            val wppReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    sendEnabledBroadcast(context)
                }
            }
            ContextCompat.registerReceiver(
                app, wppReceiver,
                IntentFilter("${BuildConfig.APPLICATION_ID}.CHECK_WPP"),
                ContextCompat.RECEIVER_EXPORTED
            )

            // Dialog receiver restart
            val restartManualReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    WppCore.setPrivBoolean("need_restart", true)
                }
            }
            ContextCompat.registerReceiver(
                app, restartManualReceiver,
                IntentFilter("${BuildConfig.APPLICATION_ID}.MANUAL_RESTART"),
                ContextCompat.RECEIVER_EXPORTED
            )

            // Module prefs changed: drop the cached RemotePrefs snapshot so the next
            // read inside WhatsApp sees the values the user just saved.
            val prefsChangedReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    RemotePrefs.instance?.invalidate()
                }
            }
            ContextCompat.registerReceiver(
                app, prefsChangedReceiver,
                IntentFilter("${BuildConfig.APPLICATION_ID}.PREFS_CHANGED"),
                ContextCompat.RECEIVER_EXPORTED
            )
        }

        private fun sendEnabledBroadcast(context: Context) {
            try {
                val wppIntent = Intent("${BuildConfig.APPLICATION_ID}.RECEIVER_WPP").apply {
                    putExtra(
                        "VERSION",
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName
                    )
                    putExtra("PKG", context.packageName)
                    setPackage(BuildConfig.APPLICATION_ID)
                }
                context.sendBroadcast(wppIntent)
            } catch (_: Exception) {
            }
        }

        @Throws(Exception::class)
        private fun plugins(loader: ClassLoader, pref: SharedPreferences, versionWpp: String) {
            val classes = listOfNotNull(
                DebugFeature::class.java,
                MarketingMessagesFix::class.java,
                PremiumMessageFix::class.java,
                MarketingMessagesDebug::class.java,
                ContactItemListener::class.java,
                ConversationItemListener::class.java,
                MenuStatusListener::class.java,
                ShowEditMessage::class.java,
                AntiRevoke::class.java,
                TrashRecovery::class.java,
                CustomToolbar::class.java,
                CustomView::class.java,
                SeenTick::class.java,
                BubbleColors::class.java,
                CallPrivacy::class.java,
                ActivityController::class.java,
                CustomThemeV2::class.java,
                FloatingBottomBar::class.java,
                ChatLimit::class.java,
                SeparateGroup::class.java,
                ShowOnline::class.java,
                DndMode::class.java,
                FreezeLastSeen::class.java,
                TypingPrivacy::class.java,
                HideChat::class.java,
                HideSeen::class.java,
                HideSeenView::class.java,
                TagMessage::class.java,
                HideTabs::class.java,
                IGStatus::class.java,
                MediaQuality::class.java,
                NewChat::class.java,
                Others::class.java,
                MinorFixes::class.java,
                PinnedLimit::class.java,
                CustomTime::class.java,
                ShareLimit::class.java,
                StatusDownload::class.java,
                ViewOnce::class.java,
                CallType::class.java,
                CaptureDevice::class.java,
                MediaPreview::class.java,
                FilterGroups::class.java,
                Tasker::class.java,
                DeleteStatus::class.java,
                DownloadViewOnce::class.java,
                Channels::class.java,
                DownloadProfile::class.java,
                DownloadCoverPhoto::class.java,
                TickReceiptInfo::class.java,
                ChatFilters::class.java,
                GroupAdmin::class.java,
                Stickers::class.java,
                CopyStatus::class.java,
                CopySelectionMessage::class.java,
                TextStatusComposer::class.java,
                ToastViewer::class.java,
                MenuHome::class.java,
                AntiWa::class.java,
                CustomPrivacy::class.java,
                AudioTranscript::class.java,
                DevEngineering::class.java,
                GoogleTranslate::class.java,
                GroqTranslator::class.java,
                ComposerTranslator::class.java,
                ContactVerify::class.java,
                LockedChatsEnhancer::class.java,
                CallRecording::class.java,
                BackupRestore::class.java,
                JumpFirstMessage::class.java,
                AboutContactPicker::class.java,
                DefaultEmoji::class.java,
                pluginIfPresent("com.mrksvt.waen.xposed.features.others.ViewInspector"),
                CustomTick::class.java,
                VoiceTTSFeature::class.java,
                pluginIfPresent("com.mrksvt.waen.xposed.features.customization.CustomFont"),
                DeletedMessageCapture::class.java,
                DeletedBackupViewer::class.java,
                AudioSpeedControl::class.java,
                VoiceNoteQuality::class.java,
                UnsupportedAudioTranscode::class.java,
                VideoNoteDownloader::class.java,
                StatusExpirationTime::class.java
            )

            XposedBridge.log("Loading Plugins")
            val executorService = Executors.newWorkStealingPool(
                Runtime.getRuntime().availableProcessors().coerceAtMost(4)
            )
            val times = Collections.synchronizedList(ArrayList<String>())

            for (clazz in classes) {
                CompletableFuture.runAsync({
                    val startTime = System.currentTimeMillis()
                    try {
                        val constructor = clazz.getConstructor(
                            ClassLoader::class.java,
                            SharedPreferences::class.java
                        )
                        val plugin = constructor.newInstance(loader, pref) as Feature
                        plugin.doHook()
                    } catch (e: Throwable) {
                        XposedBridge.log(e)
                        RuntimeLog.log(clazz.simpleName, "PLUGIN ERROR: ${e.message}")
                        RuntimeLog.log(clazz.simpleName, e)
                        val error = ErrorItem().apply {
                            pluginName = clazz.simpleName
                            whatsAppVersion = versionWpp
                            moduleVersion = BuildConfig.VERSION_NAME
                            message = e.message
                            errorDetail = e.stackTrace
                                .filter { s ->
                                    !s.className.startsWith("android") && !s.className.startsWith(
                                        "com.android"
                                    )
                                }
                                .joinToString(prefix = "[", postfix = "]")
                        }
                        list.add(error)
                    }
                    val duration = System.currentTimeMillis() - startTime
                    times.add("* Loaded Plugin ${clazz.simpleName} in ${duration}ms")
                    RuntimeLog.log("FeatureLoader", "loaded ${clazz.simpleName} in ${duration}ms")
                }, executorService)
            }

            executorService.shutdown()
            executorService.awaitTermination(15, TimeUnit.SECONDS)

            if (Feature.DEBUG) {
                times.forEach { XposedBridge.log(it) }
            }
            RuntimeLog.log(
                "FeatureLoader",
                "done: ${times.size}/${classes.size} plugin, log=${RuntimeLog.path ?: "tidak tersedia"}"
            )
        }
    }

    private class ErrorItem {
        var pluginName: String? = null
        var whatsAppVersion: String? = null
        var errorDetail: String? = null
        var moduleVersion: String? = null
        var message: String? = null

        override fun toString(): String {
            return """
                pluginName='$pluginName'
                moduleVersion='$moduleVersion'
                whatsAppVersion='$whatsAppVersion'
                Message=$message
                error='$errorDetail'
            """.trimIndent()
        }

        fun toHumanString(context: Context): String {
            return if (BuildConfig.DONATUR) {
                ErrorMessageTranslator.translate(context, pluginName, message, errorDetail)
            } else {
                toString()
            }
        }
    }
}
