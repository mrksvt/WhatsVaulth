package com.mrksvt.waen.xposed.core.components

import com.mrksvt.waen.xposed.core.WppCore
import com.mrksvt.waen.xposed.core.db.MessageStore
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator
import com.mrksvt.waen.xposed.utils.ReflectionUtils
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import org.luckypray.dexkit.query.enums.StringMatchType
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Date
import java.util.Objects

/**
 * @noinspection unused
 */
class FMessageWpp(fMessage: Any?) {

    companion object {
        lateinit var TYPE: Class<*>
        private var userJidMethod: Method? = null
        private var keyMessage: Field? = null
        private var getFieldIdMessage: Field? = null
        private var deviceJidField: Field? = null
        private var messageMethod: Method? = null
        private var messageWithMediaMethod: Method? = null
        private var mediaTypeField: Field? = null
        private var getOriginalMessageKey: Method? = null
        private var abstractMediaMessageClass: Class<*>? = null
        private var broadcastField: Field? = null
        private var timestampField: Field? = null

        private val VALID_DOMAINS: Set<String> = setOf(
            "s.whatsapp.net", "newsletter", "lid", "g.us", "broadcast", "status"
        )

        @JvmStatic
        fun initialize(classLoader: ClassLoader) {
            try {
                TYPE = Unobfuscator.loadFMessageClass(classLoader)
                UserJid.initialize(classLoader)
                userJidMethod =
                    ReflectionUtils.findMethodUsingFilter(TYPE) { method -> method.parameterCount == 0 && method.returnType == UserJid.TYPE_USERJID }
                keyMessage = Unobfuscator.loadMessageKeyField(classLoader)
                Key.TYPE = keyMessage!!.type
                messageMethod = Unobfuscator.loadNewMessageMethod(classLoader)
                messageWithMediaMethod = Unobfuscator.loadNewMessageWithMediaMethod(classLoader)
                getFieldIdMessage = Unobfuscator.loadSetEditMessageField(classLoader)
                val deviceJidClass = Unobfuscator.findFirstClassUsingName(
                    classLoader,
                    StringMatchType.EndsWith,
                    "jid.DeviceJid"
                )
                deviceJidField =
                    ReflectionUtils.findFieldUsingFilter(TYPE) { field -> field.type == deviceJidClass }
                mediaTypeField = Unobfuscator.loadMediaTypeField(classLoader)
                getOriginalMessageKey = Unobfuscator.loadOriginalMessageKey(classLoader)
                abstractMediaMessageClass = Unobfuscator.loadAbstractMediaMessageClass(classLoader)
                broadcastField = Unobfuscator.loadBroadcastTagField(classLoader)
                timestampField = Unobfuscator.loadFmessageTimestampField(classLoader)
            } catch (e: Exception) {
                XposedBridge.log(e)
            }
        }

        @JvmStatic
        @Throws(Exception::class)
        fun checkUnsafeIsFMessage(classLoader: ClassLoader, clazz: Class<*>): Boolean {
            val fmessageClass = Unobfuscator.loadFMessageClass(classLoader)
            if (fmessageClass.isAssignableFrom(clazz)) return true
            val interfaces = fmessageClass.interfaces
            for (anInterface in interfaces) {
                if (anInterface == clazz) return true
            }
            return false
        }
    }

    private val fmessage: Any

    init {
        if (fMessage == null) throw RuntimeException("Object fMessage is null")
        if (!TYPE.isInstance(fMessage))
            throw RuntimeException("Object fMessage is not a FMessage Instance")
        this.fmessage = fMessage
    }

    val userJid: UserJid
        get() {
            return try {
                UserJid(userJidMethod?.invoke(fmessage))
            } catch (e: Exception) {
                XposedBridge.log(e)
                UserJid()
            }
        }

    val deviceJid: Any?
        get() {
            return try {
                deviceJidField?.get(fmessage)
            } catch (e: Exception) {
                XposedBridge.log(e)
                null
            }
        }

    val rowId: Long
        get() {
            return try {
                getFieldIdMessage?.getLong(fmessage) ?: 0L
            } catch (e: Exception) {
                XposedBridge.log(e)
                0L
            }
        }


    val key: Key by lazy {
        Key(keyMessage?.get(fmessage), this)
    }

    val originalKey: Key by lazy {
        val method = getOriginalMessageKey
        val value = when {
            method == null -> null
            Modifier.isStatic(method.modifiers) -> method.invoke(null, fmessage)
            else -> method.invoke(fmessage)
        }
        Key(value, this)
    }

    val isBroadcast: Boolean
        get() {
            return try {
                broadcastField?.getBoolean(fmessage) ?: false
            } catch (e: Exception) {
                XposedBridge.log(e)
                false
            }
        }

    fun getObject(): Any {
        return fmessage
    }

    val messageStr: String?
        get() {
            return try {
                val message = messageMethod?.invoke(fmessage) as? String
                if (message != null) return message
                val mediaMsg = messageWithMediaMethod?.invoke(fmessage) as? String
                if (mediaMsg != null) return mediaMsg
                var clazz: Class<*>? = fmessage.javaClass
                while (clazz != null && clazz != Any::class.java) {
                    val found = clazz.declaredFields
                        .filter { it.type == String::class.java }
                        .mapNotNull { f ->
                            f.isAccessible = true
                            f.get(fmessage) as? String
                        }
                        .firstOrNull { it.isNotBlank() && it.length > 1 }
                    if (found != null) return found
                    clazz = clazz.superclass
                }
                null
            } catch (e: Exception) {
                XposedBridge.log(e)
                null
            }
        }

    val timeStamp: Long
        get() {
            return try {
                timestampField?.getLong(fmessage) ?: -1L
            } catch (e: Exception) {
                XposedBridge.log(e)
                -1
            }
        }

    val time: Date?
        get() {
            return try {
                val timestamp = timestampField?.getLong(fmessage)
                if (timestamp != null) {
                    Date(timestamp)
                }
                null
            } catch (e: Exception) {
                XposedBridge.log(e)
                null
            }
        }

    /**
     * @noinspection BooleanMethodIsAlwaysInverted
     */
    val isMediaFile: Boolean
        get() {
            return try {
                abstractMediaMessageClass?.isInstance(fmessage) ?: false
            } catch (e: Exception) {
                false
            }
        }

    val mediaFile: File?
        get() {
            try {
                if (!isMediaFile) return null
                val mediaClass = abstractMediaMessageClass ?: return null
                for (field in mediaClass.declaredFields) {
                    if (field.type.isPrimitive) continue
                    val fileField = ReflectionUtils.getFieldByType(field.type, File::class.java)
                    if (fileField != null) {
                        val mediaObject = ReflectionUtils.getObjectField(field, fmessage)
                        val mediaFile = fileField.get(mediaObject) as? File
                        if (mediaFile != null) return mediaFile
                    }
                    val mediaObject = ReflectionUtils.getObjectField(field, fmessage) ?: continue
                    val fileGetter = mediaObject.javaClass.declaredMethods.firstOrNull {
                        it.returnType == File::class.java && it.parameterCount == 0
                    }
                    if (fileGetter != null) {
                        fileGetter.isAccessible = true
                        val f = fileGetter.invoke(mediaObject) as? File
                        if (f != null) return f
                    }
                    for (sf in mediaObject.javaClass.declaredFields) {
                        if (sf.type != String::class.java) continue
                        sf.isAccessible = true
                        val v = sf.get(mediaObject) as? String ?: continue
                        if (v.isBlank()) continue
                        val path = if (v.startsWith("file://")) android.net.Uri.parse(v).path else v
                        if (path != null && (path.startsWith("/") || File(path).exists())) {
                            return File(path)
                        }
                    }
                }
                val filePath = MessageStore.getInstance().getMediaFromID(rowId) ?: return null
                if (!filePath.startsWith("file://") && !filePath.startsWith("/")) {
                    return File(WppCore.getRootWhatsAppDir(), filePath)
                }
                return File(filePath)
            } catch (e: Exception) {
                XposedBridge.log(e)
            }
            return null
        }

    /**
     * Gets the media type of the message.
     * Media type values:
     * 2 = Voice note
     * 82 = View once voice note
     * 42 = View once image
     * 43 = View once video
     *
     * @return The media type as an integer, or -1 if an error occurs
     */
    val mediaType: Int by lazy {
        try {
            mediaTypeField?.getInt(fmessage) ?: -1
        } catch (e: Exception) {
            XposedBridge.log(e)
            -1
        }
    }

    val isViewOnce: Boolean
        get() = (mediaType == 82 || mediaType == 42 || mediaType == 43)

    /*
     * Represents the key of a WhatsApp message, containing identifiers for the message.
     */
    class Key {
        companion object {
            /**
             * The class type of the key object.
             */
            lateinit var TYPE: Class<*>
        }

        /**
         * The wrapped FMessageWpp instance associated with this key.
         */
        var fMessage: FMessageWpp? = null
            private set

        /**
         * The underlying key object from WhatsApp's code.
         */
        @JvmField
        var thisObject: Any? = null

        /**
         * The unique identifier for the message.
         */
        @JvmField
        var messageID: String

        /**
         * A boolean indicating if the message was sent by the current user.
         */
        @JvmField
        var isFromMe: Boolean = false

        /**
         * The JID of whatsapp
         */
        @JvmField
        var remoteJid: UserJid

        /**
         * Constructs a new Key instance by wrapping the original WhatsApp message key object.
         *
         * @param key The original message key object.
         */
        constructor(key: Any?) {
            this.thisObject = key
            this.messageID = XposedHelpers.getObjectField(key, "A01") as String
            this.isFromMe = XposedHelpers.getBooleanField(key, "A02")
            this.remoteJid = UserJid(XposedHelpers.getObjectField(key, "A00"))
            val fmessageObj = WppCore.getFMessageFromKey(key)
            if (fmessageObj != null) {
                this.fMessage = FMessageWpp(fmessageObj)
            }
        }

        constructor(key: Any?, fmessage: FMessageWpp) {
            this.thisObject = key
            this.messageID = XposedHelpers.getObjectField(key, "A01") as String
            this.isFromMe = XposedHelpers.getBooleanField(key, "A02")
            this.remoteJid = UserJid(XposedHelpers.getObjectField(key, "A00"))
            this.fMessage = fmessage
        }

        constructor(messageID: String, remoteJid: UserJid, isFromMe: Boolean) {
            this.messageID = messageID
            this.isFromMe = isFromMe
            this.remoteJid = remoteJid
            var keyObj = XposedHelpers.newInstance(TYPE, remoteJid.userJid, messageID, isFromMe)
            var fmessageObj = WppCore.getFMessageFromKey(keyObj)
            if (fmessageObj != null) {
                this.thisObject = keyObj
                this.fMessage = FMessageWpp(fmessageObj)
            } else {
                keyObj = XposedHelpers.newInstance(TYPE, remoteJid.phoneJid, messageID, isFromMe)
                fmessageObj = WppCore.getFMessageFromKey(keyObj)
                if (fmessageObj != null) {
                    this.thisObject = keyObj
                    this.fMessage = FMessageWpp(fmessageObj)
                }
            }
        }

        override fun toString(): String {
            return "Key{" +
                    "thisObject=" + thisObject +
                    ", messageID='" + messageID + '\'' +
                    ", isFromMe=" + isFromMe +
                    ", remoteJid=" + remoteJid +
                    '}'
        }
    }

    override fun toString(): String {
        return "FMessageWpp{" +
                "fmessage=" + fmessage +
                " key = " + key +
                " }"
    }

    class UserJid {
        companion object {
            private val DEVICE_SUFFIX_REGEX = Regex("\\.[\\d:]+@")

            lateinit var TYPE_DEVICEJID: Class<*>

            lateinit var TYPE_USERJID: Class<*>

            lateinit var TYPE_JID: Class<*>

            lateinit var TYPE_PHONEUSERJID: Class<*>

            private fun checkValidLID(lid: String?): Boolean {
                return lid != null && lid.endsWith("@lid")
            }

            fun initialize(classLoader: ClassLoader) {
                TYPE_USERJID = Unobfuscator.findFirstClassUsingName(
                    classLoader,
                    StringMatchType.EndsWith,
                    "jid.UserJid"
                )
                TYPE_JID = Unobfuscator.findFirstClassUsingName(
                    classLoader,
                    StringMatchType.EndsWith,
                    "jid.Jid"
                )
                val convertLidToJid = Unobfuscator.loadConvertLidToJid(classLoader)
                TYPE_PHONEUSERJID = convertLidToJid.returnType

                TYPE_DEVICEJID = Unobfuscator.findFirstClassUsingName(
                    classLoader,
                    StringMatchType.EndsWith,
                    "jid.DeviceJid"
                )
            }

            fun forceConverter(lidOrJid: Any?): UserJid {
                val raw = try {
                    XposedHelpers.callMethod(lidOrJid, "getRawString") as? String
                } catch (ignored: Throwable) {
                    null
                }
                raw?.let {
                    val rawJidSanitized = raw.replaceFirst(DEVICE_SUFFIX_REGEX, "@")
                    if (checkValidLID(rawJidSanitized)) {
                        return UserJid(rawJidSanitized)
                    }
                }
                return UserJid()
            }

        }

        @JvmField
        var phoneJid: Any? = null

        @JvmField
        var userJid: Any? = null


        constructor()

        constructor(rawjid: String?) {
            if (isInvalidJid(rawjid)) return
            if (checkValidLID(rawjid)) {
                this.userJid = WppCore.createUserJid(rawjid)
                this.phoneJid = WppCore.getPhoneJidFromUserJid(this.userJid)
            } else {
                this.phoneJid = WppCore.createUserJid(rawjid)
                this.userJid = WppCore.getUserJidFromPhoneJid(this.phoneJid)
            }
        }

        constructor(lidOrJid: Any?) {
            if (lidOrJid == null) return
            var raw: String? = null
            try {
                raw = XposedHelpers.callMethod(lidOrJid, "getRawString") as? String
            } catch (ignored: Throwable) {
                return
            }
            if (isInvalidJid(raw)) return
            if (checkValidLID(raw)) {
                this.userJid = lidOrJid
                this.phoneJid = WppCore.getPhoneJidFromUserJid(this.userJid)
            } else {
                this.phoneJid = lidOrJid
                this.userJid = WppCore.getUserJidFromPhoneJid(this.phoneJid)
            }
        }

        constructor(userJid: Any?, phoneJid: Any?) {
            this.userJid = userJid
            this.phoneJid = phoneJid
        }

        val phoneRawString: String? by lazy {
            if (this.phoneJid == null) return@lazy null
            val raw =
                XposedHelpers.callMethod(this.phoneJid, "getRawString") as? String
                    ?: return@lazy null
            raw.replaceFirst(DEVICE_SUFFIX_REGEX, "@")
        }

        val userRawString: String? by lazy {
            if (this.userJid == null) return@lazy null
            val raw =
                XposedHelpers.callMethod(this.userJid, "getRawString") as? String
                    ?: return@lazy null
            raw.replaceFirst(DEVICE_SUFFIX_REGEX, "@")
        }

        val lidRawString: String?
            get() = listOf(userRawString, phoneRawString).firstOrNull { it?.endsWith("@lid") == true }

        val pnRawString: String?
            get() = listOf(phoneRawString, userRawString)
                .firstOrNull { it != null && !it.endsWith("@lid") }

        val chatKey: String?
            get() = lidRawString ?: pnRawString

        private val identity: String?
            get() = userRawString ?: phoneRawString

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is UserJid) return false
            val id = identity ?: return false
            return id == other.identity
        }

        override fun hashCode(): Int = identity?.hashCode() ?: System.identityHashCode(this)

        val phoneNumber: String?
            get() {
                val str = phoneRawString
                try {
                    if (str == null) return null
                    if (str.contains(".") && str.contains("@") && str.indexOf(".") < str.indexOf("@")) {
                        return str.substring(0, str.indexOf("."))
                    } else if (str.contains("@g.us") || str.contains("@s.whatsapp.net") || str.contains(
                            "@broadcast"
                        ) || str.contains("@lid") || str.contains("@newsletter")
                    ) {
                        return str.substring(0, str.indexOf("@"))
                    }
                    return str
                } catch (e: Exception) {
                    XposedBridge.log(e)
                    return str
                }
            }

        private fun isInvalidJid(rawjid: String?): Boolean {
            if (rawjid == null) return false
            val atIndex = rawjid.indexOf('@')
            if (atIndex == -1 || atIndex == rawjid.length - 1) {
                return false
            }
            val domain = rawjid.substring(atIndex + 1)
            return !VALID_DOMAINS.contains(domain)
        }

        val isStatus: Boolean
            get() {
                return Objects.equals(phoneNumber, "status")
            }

        val isNewsletter: Boolean
            get() {
                return phoneRawString?.endsWith("@newsletter") == true ||
                        userRawString?.endsWith("@newsletter") == true
            }

        val isBroadcast: Boolean
            get() {
                return phoneRawString?.endsWith("@broadcast") ?: false
            }

        val isGroup: Boolean
            get() {
                if (this.phoneJid == null) return false
                return phoneRawString?.endsWith("@g.us") ?: false
            }

        val isContact: Boolean
            get() {
                val userRaw = userRawString
                val phoneRaw = phoneRawString

                return when {
                    userRaw?.endsWith("@lid") == true -> true
                    phoneRaw?.endsWith("@s.whatsapp.net") == true -> true
                    else -> false
                }
            }

        val isNull: Boolean
            get() {
                return this.phoneJid == null && this.userJid == null
            }

        override fun toString(): String {
            return "UserJid{" +
                    "PhoneJid=" + phoneJid +
                    ", UserJid=" + userJid +
                    '}'
        }
    }
}