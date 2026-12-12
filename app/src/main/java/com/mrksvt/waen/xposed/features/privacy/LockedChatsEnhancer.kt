package com.mrksvt.waen.xposed.features.privacy

import com.mrksvt.waen.xposed.core.Feature
import com.mrksvt.waen.xposed.core.components.FMessageWpp.UserJid
import com.mrksvt.waen.xposed.core.components.WaContactWpp
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator.loadChatCacheClass
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator.loadLoadedContactsMethod
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator.loadLockedChatsMethod
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator.loadNotificationMethod
import com.mrksvt.waen.xposed.utils.ReflectionUtils
import de.robv.android.xposed.XC_MethodHook
import android.content.SharedPreferences 
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

class LockedChatsEnhancer(classLoader: ClassLoader, preferences:SharedPreferences) :
    Feature(classLoader, preferences) {
    private var chatCache: Any? = null

    override fun doHook() {
        if (!prefs.getBoolean("lockedchats_enhancer", false)) return

        // Best-effort: WhatsApp moved the locked-chats source out of the notification
        // path on some versions (2.26.41.xx), so discovery can legitimately fail here.
        try {
            val jidNotifications = loadNotificationMethod(classLoader)
            val lockedChatsMethod = loadLockedChatsMethod(classLoader)

            XposedBridge.hookMethod(jidNotifications, object : XC_MethodHook() {

                override fun beforeHookedMethod(param: MethodHookParam) {
                    val unhook = XposedBridge.hookMethod(lockedChatsMethod, object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            param.setResult(ArrayList<Any?>())
                        }
                    })
                    param.setObjectExtra("hook", unhook)
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val unhook = param.getObjectExtra("hook") as Unhook?
                    unhook?.unhook()
                }
            })
        } catch (e: Throwable) {
            log("LockedChatsEnhancer: notification suppression unavailable on this version: ${e.message}")
        }

        val chatCacheClass = loadChatCacheClass(classLoader)
        val lockedChatsFields = ReflectionUtils.findAllFieldsUsingFilter(chatCacheClass) {
            f -> f.type == HashSet::class.java
        }
        val lockedChatsField = lockedChatsFields.getOrNull(1) ?: lockedChatsFields.firstOrNull()
            ?: ReflectionUtils.findAllFieldsUsingFilter(chatCacheClass) { f ->
                f.type == Set::class.java &&
                        !java.lang.reflect.Modifier.isStatic(f.modifiers)
            }.singleOrNull() ?: return

        XposedBridge.hookAllConstructors(chatCacheClass, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                chatCache = param.thisObject
            }
        })

        hookMissedCallNotification(lockedChatsField)

        val loadedContacts = try {
            loadLoadedContactsMethod(classLoader)
        } catch (e: Throwable) {
            log("LockedChatsEnhancer: onContactsLoaded tidak ditemukan di versi ini: ${e.message}")
            null
        }
        if (loadedContacts == null) {
            log("LockedChatsEnhancer: hook daftar kontak dilewati (metode tidak tersedia)")
            return
        }

        XposedBridge.hookMethod(loadedContacts, object : XC_MethodHook() {

            override fun beforeHookedMethod(param: MethodHookParam) {
                // payload.A01 adalah wrapper (LX/7PA di 2.26.44), daftar kontak ada di
                // wrapper.A01. Sebagian versi lama menaruh list langsung di payload.A01.
                val payload = param.args.getOrNull(0) ?: return
                val holder = XposedHelpers.getObjectField(payload, "A01") ?: return
                val list = (holder as? MutableList<*>)
                    ?: (XposedHelpers.getObjectField(holder, "A01") as? MutableList<*>)
                    ?: return
                val cache = chatCache ?: return
                val lockedChats = lockedChatsField.get(cache) as? Set<*> ?: return
                if (lockedChats.isEmpty()) return
                val lockedIds = HashSet<String>()
                for (jid in lockedChats) {
                    if (jid == null) continue
                    val userJid = UserJid(jid)
                    userJid.phoneRawString?.let { lockedIds.add(it) }
                    userJid.userRawString?.let { lockedIds.add(it) }
                    userJid.phoneNumber?.let { lockedIds.add(it) }
                }
                if (lockedIds.isEmpty()) return
                list.removeIf { item: Any? ->
                    if (!WaContactWpp.TYPE.isInstance(item)) return@removeIf false
                    val userJid = WaContactWpp(item).userJid
                    listOf(userJid.phoneRawString, userJid.userRawString, userJid.phoneNumber)
                        .any { it != null && it in lockedIds }
                }
            }
        })
    }

    private fun hookMissedCallNotification(lockedChatsField: java.lang.reflect.Field) {
        val method = com.mrksvt.waen.xposed.core.devkit.Unobfuscator
            .loadUpdateMissedCallNotificationMethod(classLoader) ?: run {
            log("LockedChatsEnhancer: missed call notification update not found")
            return
        }
        XposedBridge.hookMethod(method, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val manager = (if (java.lang.reflect.Modifier.isStatic(method.modifiers))
                    param.args.getOrNull(0) else param.thisObject) ?: return
                val lockedIdentifiers = getLockedIdentifiers(lockedChatsField)
                if (lockedIdentifiers.isEmpty()) return
                val listField = ReflectionUtils.findFieldUsingFilterIfExists(manager.javaClass) {
                    !java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                            List::class.java.isAssignableFrom(it.type)
                }?.apply { isAccessible = true } ?: return
                val lock = ReflectionUtils.findFieldUsingFilterIfExists(manager.javaClass) {
                    !java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                            it.type == java.util.concurrent.locks.ReentrantReadWriteLock::class.java
                }?.apply { isAccessible = true }?.get(manager) as? java.util.concurrent.locks.ReentrantReadWriteLock
                lock?.writeLock()?.lock()
                try {
                    val calls = listField.get(manager) as? List<*> ?: return
                    val visibleCalls = calls.filterNot { isCallLogLocked(it, lockedIdentifiers) }
                    if (visibleCalls.size != calls.size) {
                        listField.set(manager, ArrayList(visibleCalls))
                    }
                } finally {
                    lock?.writeLock()?.unlock()
                }
            }
        })
    }

    private fun isCallLogLocked(callLog: Any?, lockedIdentifiers: Set<String>): Boolean {
        if (callLog == null) return false
        val groupJid = ReflectionUtils.findFieldUsingFilterIfExists(callLog.javaClass) {
            it.type.name.endsWith(".GroupJid")
        }?.apply { isAccessible = true }?.get(callLog)
        if (groupJid != null) return isUserLocked(UserJid(groupJid), lockedIdentifiers)
        val userJidType = UserJid.TYPE_USERJID
        val keyField = ReflectionUtils.findFieldUsingFilterIfExists(callLog.javaClass) { field ->
            field.type.declaredFields.any { userJidType.isAssignableFrom(it.type) } &&
                    field.type.declaredFields.any { it.type == String::class.java }
        }?.apply { isAccessible = true } ?: return false
        val key = keyField.get(callLog) ?: return false
        val peerJid = ReflectionUtils.findFieldUsingFilterIfExists(key.javaClass) {
            userJidType.isAssignableFrom(it.type)
        }?.apply { isAccessible = true }?.get(key) ?: return false
        return isUserLocked(UserJid(peerJid), lockedIdentifiers)
    }

    private fun getLockedIdentifiers(lockedChatsField: java.lang.reflect.Field): Set<String> {
        val cache = chatCache ?: return emptySet()
        val lockedChats = try {
            lockedChatsField.get(cache) as? Set<*> ?: return emptySet()
        } catch (_: Throwable) {
            return emptySet()
        }
        if (lockedChats.isEmpty()) return emptySet()
        val identifiers = HashSet<String>()
        for (item in lockedChats) {
            if (item == null) continue
            val userJid = UserJid(item)
            userJid.phoneRawString?.let { identifiers.add(it) }
            userJid.userRawString?.let { identifiers.add(it) }
            userJid.phoneNumber?.let { identifiers.add(it) }
        }
        return identifiers
    }

    private fun isUserLocked(userJid: UserJid, lockedIdentifiers: Set<String>): Boolean {
        val phoneRaw = userJid.phoneRawString
        if (phoneRaw != null && lockedIdentifiers.contains(phoneRaw)) return true
        val userRaw = userJid.userRawString
        if (userRaw != null && lockedIdentifiers.contains(userRaw)) return true
        val phoneNum = userJid.phoneNumber
        return phoneNum != null && lockedIdentifiers.contains(phoneNum)
    }

    public override fun getPluginName(): String {
        return "Locked Chats Enhancer"
    }
}
