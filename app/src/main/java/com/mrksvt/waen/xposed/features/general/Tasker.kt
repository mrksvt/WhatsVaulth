package com.mrksvt.waen.xposed.features.general

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Handler
import android.text.TextUtils
import androidx.core.content.ContextCompat
import com.mrksvt.waen.xposed.core.Feature
import com.mrksvt.waen.xposed.core.WppCore
import com.mrksvt.waen.xposed.core.components.FMessageWpp
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator
import com.mrksvt.waen.xposed.utils.Utils
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import org.luckypray.dexkit.query.enums.StringMatchType

class Tasker(loader: ClassLoader, preferences:SharedPreferences) : Feature(loader, preferences) {

    override fun getPluginName(): String {
        return "Tasker"
    }

    @Throws(Throwable::class)
    override fun doHook() {
        taskerEnabled = prefs.getBoolean("tasker", false)
        if (!taskerEnabled) return

        hookReceiveMessage()
        hookOwnSentMessage()
        registerSenderMessage()
    }

    private fun hookOwnSentMessage() {
        val messageJobMethod = Unobfuscator.loadBlueOnReplayMessageJobMethod(classLoader)
        val messageSendClass = Unobfuscator.findFirstClassUsingName(
            classLoader,
            StringMatchType.EndsWith,
            "SendE2EMessageJob"
        )
        XposedBridge.hookMethod(messageJobMethod, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val job = param.thisObject ?: return
                if (!messageSendClass.isInstance(job)) return
                val retryCount = runCatching {
                    XposedHelpers.getIntField(job, "retryCount")
                }.getOrDefault(0)
                if (retryCount != 0) return
                val rawJid = runCatching {
                    XposedHelpers.getObjectField(job, "jid") as? String
                }.getOrNull() ?: return
                val messageId = runCatching {
                    XposedHelpers.getObjectField(job, "id") as? String
                }.getOrNull() ?: return
                val userJid = FMessageWpp.UserJid(rawJid)
                if (userJid.isNull || userJid.isStatus || userJid.isNewsletter) return
                Utils.databaseExecutor.execute {
                    val fMsg = FMessageWpp.Key(messageId, userJid, true).fMessage
                        ?: return@execute
                    val msg = fMsg.messageStr
                    if (msg.isNullOrEmpty()) return@execute
                    val name = WppCore.getContactName(userJid)
                    val intent = Intent("com.mrksvt.waen.OWN_MESSAGE_SENT")
                    intent.putExtra("number", userJid.phoneNumber)
                    intent.putExtra("name", name)
                    intent.putExtra("message", msg)
                    intent.putExtra("group", userJid.isGroup)
                    Utils.application.sendBroadcast(intent)
                }
            }
        })
    }

    private fun registerSenderMessage() {
        val filter = IntentFilter("com.mrksvt.waen.MESSAGE_SENT")
        ContextCompat.registerReceiver(
            Utils.application, SenderMessageBroadcastReceiver(), filter,
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    @Throws(Throwable::class)
    private fun hookReceiveMessage() {
        val method = Unobfuscator.loadReceiptMethod(classLoader)

        XposedBridge.hookMethod(method, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (param.args[4] == "sender" || param.args[1] == null || param.args[3] == null) return
                val fMsg = FMessageWpp.Key(param.args[3]).fMessage ?: return
                val userJid = fMsg.key.remoteJid
                val name = WppCore.getContactName(userJid)
                val number = userJid.phoneNumber ?: return
                val msg = fMsg.messageStr ?: return
                if (TextUtils.isEmpty(msg) || userJid.isStatus) return
                Handler(Utils.application.mainLooper).post {
                    val intent = Intent("com.mrksvt.waen.MESSAGE_RECEIVED")
                    intent.putExtra("number", number)
                    intent.putExtra("name", name)
                    intent.putExtra("message", msg)
                    Utils.application.sendBroadcast(intent)
                }
            }
        })
    }

    companion object {
        @Volatile
        private var taskerEnabled = false

        @JvmStatic
        fun sendTaskerEvent(name: String?, number: String?, event: String) {
            if (!taskerEnabled) return

            val intent = Intent("com.mrksvt.waen.EVENT")
            intent.putExtra("name", name)
            intent.putExtra("number", number)
            intent.putExtra("event", event)
            Utils.application.sendBroadcast(intent)
        }
    }

    class SenderMessageBroadcastReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            XposedBridge.log("Message sent")
            var number = intent.getStringExtra("number")
            if (number == null) {
                number = intent.getLongExtra("number", 0).toString()
                number = if (number == "0") null else number
            }
            val message = intent.getStringExtra("message")
            if (number == null || message == null) return
            number = number.replace("\\D".toRegex(), "")
            WppCore.sendMessage(number, message)
        }
    }
}
