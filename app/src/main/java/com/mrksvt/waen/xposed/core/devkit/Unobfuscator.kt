package com.mrksvt.waen.xposed.core.devkit

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.ColorFilter
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.hardware.SensorEventListener
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.PopupWindow
import com.mrksvt.waen.xposed.core.WppCore
import com.mrksvt.waen.xposed.core.components.FMessageWpp
import com.mrksvt.waen.xposed.utils.ReflectionUtils
import com.mrksvt.waen.xposed.utils.Utils
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import org.luckypray.dexkit.query.FindClass
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.query.enums.UsingType
import org.luckypray.dexkit.query.matchers.base.OpCodesMatcher
import org.luckypray.dexkit.result.ClassData
import org.luckypray.dexkit.result.ClassDataList
import org.luckypray.dexkit.result.MethodData
import org.luckypray.dexkit.result.MethodDataList
import org.luckypray.dexkit.util.DexSignUtil
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Arrays
import java.util.Collections
import java.util.Date
import java.util.Objects
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.CopyOnWriteArrayList
import java.util.stream.Collectors

object Unobfuscator {

    private var dexKitManager: DexKitManager? = null
    private val bridge = BridgeRouter()

    val cacheClasses = HashMap<String, Class<*>>()

    init {
        System.loadLibrary("dexkit")
    }

    @JvmStatic
    fun initWithPath(path: String, classLoader: ClassLoader? = null): Boolean {
        return try {
            dexKitManager?.close()
            dexKitManager = DexKitManager(path, classLoader)
            true
        } catch (_: Exception) {
            false
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun <T> withDexKitBridge(callable: DexKitManager.BridgeCallable<T>): T {
        val manager = dexKitManager ?: throw IllegalStateException("DexKit manager not initialized")
        return manager.withBridge(callable)
    }

    @JvmStatic
    fun releaseDexKitResources() {
        dexKitManager?.releaseStartupBridge()
    }

    @Throws(Exception::class)
    @JvmStatic
    fun findFirstMethodUsingStrings(
        classLoader: ClassLoader,
        type: StringMatchType,
        vararg strings: String
    ): Method? {
        val result = bridge.findMethod {
            matcher {
                for (string in strings) {
                    addUsingString(string, type)
                }
            }
        }
        if (result.isEmpty()) return null
        for (methodData in result) {
            if (methodData.isMethod) return methodData.getMethodInstance(classLoader)
        }
        return null
    }

    @Throws(Exception::class)
    @JvmStatic
    fun findFirstMethodUsingStringsFilter(
        classLoader: ClassLoader,
        packageFilter: String,
        type: StringMatchType,
        vararg strings: String
    ): Method? {
        val result = bridge.findMethod {
            searchPackages(packageFilter)
            matcher {
                for (string in strings) {
                    addUsingString(string, type)
                }
            }
        }
        if (result.isEmpty()) return null

        for (methodData in result) {
            if (methodData.isMethod) return methodData.getMethodInstance(classLoader)
        }
        throw NoSuchMethodException()
    }

    @JvmStatic
    fun findAllMethodUsingStrings(
        classLoader: ClassLoader,
        type: StringMatchType,
        vararg strings: String
    ): Array<Method> {
        val result = bridge.findMethod {
            matcher {
                for (string in strings) {
                    addUsingString(string, type)
                }
            }
        }
        if (result.isEmpty()) return emptyArray()
        return result.stream().filter { it.isMethod }
            .map { methodData -> convertRealMethod(methodData, classLoader) }
            .filter { it != null }
            .map { it!! }
            .toArray { length -> arrayOfNulls<Method>(length) }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun findFirstClassUsingStrings(
        classLoader: ClassLoader,
        type: StringMatchType,
        vararg strings: String
    ): Class<Any>? {
        val result = bridge.findClass {
            matcher {
                for (string in strings) {
                    addUsingString(string, type)
                }
            }
        }
        if (result.isEmpty()) return null
        @Suppress("UNCHECKED_CAST")
        return result[0].getInstance(classLoader) as Class<Any>
    }

    @Throws(Exception::class)
    @JvmStatic
    fun findFirstClassUsingName(
        classLoader: ClassLoader,
        type: StringMatchType,
        name: String
    ): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader, name) {
            val result = bridge.findClass {
                matcher {
                    className(name, type)
                }
            }.firstOrNull() ?: throw ClassNotFoundException("Class not found: $name")
            result.getInstance(classLoader)
        }
    }

    @JvmStatic
    fun getMethodDescriptor(method: Method?): String? {
        if (method == null) return null
        return method.declaringClass.name + "->" + method.name + "(" +
                Arrays.stream(method.parameterTypes).map { it.name }
                    .collect(Collectors.joining(",")) + ")"
    }

    @JvmStatic
    fun getFieldDescriptor(field: Field): String {
        return field.declaringClass.name + "->" + field.name + ":" + field.type.name
    }

    @JvmStatic
    fun convertRealMethod(methodData: MethodData, classLoader: ClassLoader): Method? {
        return try {
            methodData.getMethodInstance(classLoader)
        } catch (_: Exception) {
            null
        }
    }

    @JvmStatic
    fun convertRealClass(classData: ClassData, classLoader: ClassLoader): Class<*>? {
        return try {
            classData.getInstance(classLoader)
        } catch (_: Exception) {
            null
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadFreezeSeenMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            UnobfuscatorCache.getInstance().getMethod(classLoader) {
                findFirstMethodUsingStrings(
                    classLoader,
                    StringMatchType.Contains,
                    "presencestatemanager/setAvailable/new-state"
                )
            }
        }
    }

    fun loadGhostModeMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val method = findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "HandleMeComposing/sendComposing"
            )
                ?: throw Exception("GhostMode method not found")
            if (method.parameterTypes.contains(Int::class.java)) {
                return@getMethod method
            }
            val fallback = findAllMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "HandleMeComposing/sendComposing"
            ).filter { candidate ->
                val parameters = candidate.parameterTypes
                Modifier.isStatic(candidate.modifiers) &&
                    candidate.returnType == Void.TYPE &&
                    parameters.size == 4 &&
                    parameters[1] == FMessageWpp.UserJid.TYPE_USERJID &&
                    parameters[3] == Int::class.java
            }.singleOrNull()
            fallback ?: throw Exception("GhostMode method not found parameter type")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadReceiptMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val classDeviceJid =
                findFirstClassUsingName(classLoader, StringMatchType.EndsWith, "jid.DeviceJid")
            val classProtocolTreeNode = findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "ProtocolTreeNode/getAttributeJid"
            )

            val methods = bridge.findMethod {
                matcher {
                    addUsingString("receipt")
                    returnType(classProtocolTreeNode!!)
                }
            }

            for (method in methods) {
                val params = method.paramTypeNames
                val hasRequiredParams = params.contains(classDeviceJid.name)
                if (!hasRequiredParams) continue

                return@getMethod method.getMethodInstance(classLoader)
            }

            throw NoSuchMethodError(
                "Receipt method not found. returnType=" + classProtocolTreeNode?.name +
                        ", requiredParams=[" + classDeviceJid.name + "]"
            )
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadReceiptMessageInfoClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            val methodData = bridge.findMethod {
                matcher {
                    addUsingString("ReadReceiptUtils/buildReadReceiptHandler malformed")
                }
            }.single()
            val deviceJid =
                findFirstClassUsingName(classLoader, StringMatchType.EndsWith, "jid.DeviceJid")
            for (invoke in methodData.invokes) {
                if (invoke.isConstructor && invoke.paramTypeNames.contains(deviceJid.name)) {
                    return@getClass invoke.getClassInstance(classLoader)
                }
            }
            null
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadForwardTagMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val messageInfoClass = loadFMessageClass(classLoader)
            val methodList = bridge.findMethod {
                matcher {
                    addUsingString("chatInfo/incrementUnseenImportantMessageCount")
                }
            }
            if (methodList.isEmpty()) throw Exception("ForwardTag method support not found")
            val invokes = methodList[0].invokes
            for (invoke in invokes) {
                val method = invoke.getMethodInstance(classLoader)
                if (method.parameterCount == 1 &&
                    (method.parameterTypes[0] == Int::class.java || method.parameterTypes[0] == Long::class.java) &&
                    method.declaringClass == messageInfoClass &&
                    method.returnType == Void.TYPE
                ) {
                    return@getMethod method
                }
            }
            throw Exception("ForwardTag method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadBroadcastTagField(classLoader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(classLoader) {
            val fmessage = loadFMessageClass(classLoader)
            val clazzData = bridge.findClass {
                matcher {
                    addUsingString("UPDATE_MESSAGE_MAIN_BROADCAST_SCAN_SQL")
                }
            }
            if (clazzData.isEmpty()) throw Exception("BroadcastTag class not found")

            var methodData = bridge.findMethod {
                searchInClass(clazzData)
                matcher {
                    usingStrings("participant_hash", "view_mode", "broadcast")
                }
            }

            if (methodData.isEmpty()) {
                methodData = bridge.findMethod {
                    searchInClass(clazzData)
                    matcher {
                        usingStrings("received_timestamp", "view_mode", "message")
                    }
                }
                if (!methodData.isEmpty()) {
                    val calledMethods = methodData[0].invokes
                    for (cmethod in calledMethods) {
                        if (Modifier.isStatic(cmethod.modifiers) && cmethod.paramCount == 2 &&
                            fmessage.name == cmethod.declaredClass?.name
                        ) {
                            val pTypes = cmethod.paramTypes
                            if (pTypes[0].name == ContentValues::class.java.name && pTypes[1].name == fmessage.name) {
                                methodData.clear()
                                methodData.add(cmethod)
                                break
                            }
                        }
                    }
                }
            }

            if (methodData.isEmpty()) throw Exception("BroadcastTag method support not found")
            val usingFields = methodData[0].usingFields
            for (ufield in usingFields) {
                val field = ufield.field
                if (field.declaredClass.name == fmessage.name && field.type.name == Boolean::class.java.name) {
                    return@getField field.getFieldInstance(classLoader)
                }
            }
            throw Exception("BroadcastTag field not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadForwardClassMethod(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            for (s in arrayOf(
                "UserActions/userActionForwardMessage",
                "UserActionsMessageForwarding/userActionForwardMessage"
            )) {
                val cls = findFirstClassUsingStrings(classLoader, StringMatchType.Contains, s)
                if (cls != null) return@getClass cls
            }
            throw ClassNotFoundException("ForwardClass method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadHideViewSendReadJob(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val classData = bridge.getClassData(
                findFirstClassUsingName(
                    classLoader,
                    StringMatchType.EndsWith,
                    "SendReadReceiptJob"
                )
            )
            var methodResult = classData!!.findMethod {
                matcher {
                    addUsingString("receipt", StringMatchType.Equals)
                }
            }
            if (methodResult.isEmpty()) {
                methodResult = classData.superClass!!.findMethod {
                    matcher {
                        addUsingString("receipt", StringMatchType.Equals)
                    }
                }
            }
            if (methodResult.isEmpty()) throw Exception("HideViewSendReadJob method not found")
            methodResult[0].getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadFMessageClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "FMessage/getSenderUserJid/key.id"
            )
                ?: throw Exception("Message class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadTabListMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val result = bridge.findMethod {
                matcher {
                    addUsingNumber(200)
                    addUsingNumber(300)
                    returnType(ArrayList::class.java)
                }
            }.singleOrNull() ?: throw Exception("TabList method not found")
            result.getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadGetTabMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStringsFilter(
                classLoader,
                "X.",
                StringMatchType.Contains,
                "No HomeFragment mapping for community tab id:"
            )
                ?: findFirstMethodUsingStringsFilter(
                    classLoader,
                    "X.",
                    StringMatchType.Contains,
                    "No HomeFragment mapping for tab id:"
                )
                ?: throw Exception("GetTab method not found")
        }
    }

    /**
     * Kelas fragment yang dipakai tab chat. 2.26.46 memindahkan isi
     * `ConversationsFragment` ke `ConversationsFragmentKt` (pola yang sama dengan
     * HomeActivityKt): `ConversationsFragment` hanya menyisakan konstruktor, sedangkan
     * `ConversationsFragmentKt` memegang implementasinya. Yang diinstansiasi WhatsApp untuk
     * tab chat tetap `ConversationsFragment`, jadi kelas itu yang diutamakan. Kalau di versi
     * lain kelas itu hilang, `ConversationsFragmentKt` dipakai sebagai cadangan.
     */
    @Throws(Exception::class)
    @JvmStatic
    fun loadConversationsFragmentClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader, "ConversationsFragment") {
            val exact = runCatching {
                findFirstClassUsingName(
                    classLoader,
                    StringMatchType.EndsWith,
                    ".ConversationsFragment"
                )
            }.getOrNull()
            if (exact != null) return@getClass exact

            findFirstClassUsingName(classLoader, StringMatchType.EndsWith, ".ConversationsFragmentKt")
        }
    }

    /**
     * Kelas validator tab WhatsApp: switch atas id tab yang melempar
     * `IllegalArgumentException("The item position should be less or equal to: " + jumlah tab)`
     * untuk id yang tidak dikenal. Dipakai sebagai jaring pengaman supaya id tab tambahan
     * (Separate Group) tidak pernah membuat HomeActivity crash.
     */
    @Throws(Exception::class)
    @JvmStatic
    fun loadTabValidatorClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader, "TabValidator") {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "The item position should be less or equal to:"
            ) ?: throw ClassNotFoundException("Tab validator class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadTabFragmentMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            // Anchor utama lama: method 0-arg ber-List yang dideklarasikan langsung di
            // ConversationsFragment. Hilang mulai 2.26.46 karena method pindah ke
            // ConversationsFragmentKt.
            val clsFrag = XposedHelpers.findClass(
                "com.whatsapp.conversationslist.ConversationsFragment",
                classLoader
            )
            val legacy = Arrays.stream(clsFrag.declaredMethods).parallel()
                .filter { m -> m.parameterTypes.isEmpty() && m.returnType == MutableList::class.java }
                .findFirst()
                .orElse(null)
            if (legacy != null) return@getMethod legacy

            // Fallback 2.26.46 (.11 dan .70): method daftar chat pindah ke
            // ConversationsFragmentKt dan namanya berubah antar build (A2o di .11,
            // A2y di .70). Dicari lewat bentuk: method 0-arg ber-List dengan banyak
            // invoke. Method pendek penerus (BG3 di .11, BGB di .70, 16 unit) bukan
            // penyusun daftar, hanya meneruskan hasil interface, dan punya dua invoke.
            val ktClass = runCatching {
                XposedHelpers.findClass(
                    "com.whatsapp.conversationslist.ConversationsFragmentKt",
                    classLoader
                )
            }.getOrNull() ?: throw Exception("TabFragment method not found")

            val ktData = bridge.getClassData(ktClass.name)
            if (ktData != null) {
                val matched = ktData.methods
                    .filter { it.isMethod && it.paramCount == 0 }
                    .filter { it.returnType?.name == List::class.java.name }
                    // .11: A2o punya ratusan instruksi/invoke, BG3 hanya satu invoke.
                    // .70: A2y punya ratusan instruksi/invoke, BGB hanya satu invoke.
                    // Jadi jumlah invoke memisahkan penyusun daftar dari getter pendek
                    // tanpa bergantung pada nama kelas/interface yang ikut ter-obfuscate.
                    .filter { it.invokes.size > 10 }
                val chosen = matched.singleOrNull()
                if (chosen != null) {
                    return@getMethod chosen.getMethodInstance(classLoader)
                }
            }
            throw Exception("TabFragment method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadTabNameMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            // Anchor utama: method judul tab adalah switch atas id tab (200/300/400) yang
            // melempar "No tab title override for tab id: " untuk id tak dikenal.
            // Dicoba lebih dulu karena lookup berbasis nama resource "updates" bisa
            // menunjuk method lain (nama resource itu muncul lagi di 2.26.46). Kalau hook
            // judul salah sasaran, id tab tambahan (500) jatuh ke default switch WhatsApp
            // dan HomeActivity melempar IllegalArgumentException.
            val byOverrideString = bridge.findMethod {
                matcher {
                    returnType(String::class.java)
                    paramCount(1)
                    addParamType(Int::class.javaPrimitiveType!!)
                    addUsingString("No tab title override for tab id: ", StringMatchType.Contains)
                    usingNumbers(200, 300, 400)
                }
            }
            if (byOverrideString.isNotEmpty()) {
                return@getMethod byOverrideString[0].getMethodInstance(classLoader)
            }

            val byOverrideStringOnly = bridge.findMethod {
                matcher {
                    returnType(String::class.java)
                    paramCount(1)
                    addParamType(Int::class.javaPrimitiveType!!)
                    addUsingString("No tab title override for tab id: ", StringMatchType.Contains)
                }
            }
            if (byOverrideStringOnly.isNotEmpty()) {
                return@getMethod byOverrideStringOnly[0].getMethodInstance(classLoader)
            }

            // Jalur lama dipertahankan sebagai fallback (versi WhatsApp yang masih memakai
            // nama resource "updates" untuk judul tab).
            val id = UnobfuscatorCache.getInstance().getOfuscateIDString("updates")
            if (id > 0) {
                val result = bridge.findMethod {
                    matcher {
                        returnType(String::class.java)
                        usingNumbers(id)
                    }
                }
                if (result.isNotEmpty()) return@getMethod result[0].getMethodInstance(classLoader)
            }
            throw Exception("TabName method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadFabMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val classData =
                bridge.getClassData("com.whatsapp.conversationslist.ConversationsFragment")
            Objects.requireNonNull(classData)
            for (clazz in listOf(classData, classData!!.superClass)) {
                val result = clazz?.findMethod {
                    matcher {
                        paramCount(0)
                        usingNumbers(200)
                        returnType(Int::class.java)
                    }
                }?.firstOrNull()
                if (result != null) return@getMethod result.getMethodInstance(classLoader)
            }
            throw Exception("Fab method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadIconTabMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val id1 = Utils.getID("home_tab_communities_selector", "drawable")
            val id2 = Utils.getID("home_tab_calls_selector", "drawable")
            val id3 = Utils.getID("home_tab_chats_selector", "drawable")

            val methodData = bridge.findMethod {
                searchPackages("X.")
                matcher {
                    addUsingNumber(id1)
                    addUsingNumber(id2)
                    addUsingNumber(id3)
                }
            }.singleOrNull() ?: throw Exception("IconTab method not found")
            methodData.getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadTabCountMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            // 2.27.x menghapus literal lama (free space) dari dex.
            // Hasil method ini hanya dipakai untuk log, jadi anchor pengganti
            // cukup stabil dan tidak memengaruhi fungsi SeparateGroup.
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "PlaybackErrorEvictCache: After eviction attempt"
            ) ?: findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "Tried to set badge for invalid"
            )
                ?: throw Exception("TabCount method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadEnableCountTabMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "Tried to set badge for invalid"
            )
                ?: throw Exception("EnableCountTab method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadEnableCountTabBadgeWrapper(classLoader: ClassLoader): Constructor<*> {
        return UnobfuscatorCache.getInstance().getConstructor(classLoader) {
            val countMethod = loadEnableCountTabMethod(classLoader)
            val indiceClass = countMethod.parameterTypes[1]
            val result = bridge.findClass {
                matcher {
                    superClass = indiceClass.name
                    methods {
                        add {
                            name = "<init>"
                            paramCount(1, 2)
                        }
                    }
                }
            }
            if (result.isEmpty()) throw Exception("EnableCountTabBadgeWrapper method not found")
            return@getConstructor result[0].getInstance(classLoader).constructors[0]
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadEnableCountTabBadgeItem(classLoader: ClassLoader): Constructor<*> {
        return UnobfuscatorCache.getInstance().getConstructor(classLoader) {
            val countTabConstructor1 = loadEnableCountTabBadgeWrapper(classLoader)
            val indiceClass = countTabConstructor1.parameterTypes[0]
            val result = bridge.findClass {
                matcher {
                    superClass(indiceClass.name)
                    addMethod {
                        paramCount(1)
                        addParamType(Int::class.java)
                    }
                }
            }
            if (result.isEmpty()) throw Exception("EnableCountTab method not found")
            result[0].getInstance(classLoader).constructors[0]
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadEnableCountTabEmptyBadgeClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            val countMethod = loadEnableCountTabMethod(classLoader)
            val indiceClass = countMethod.parameterTypes[1]
            val result = bridge.findClass {
                matcher {
                    superClass(indiceClass.name)
                    addMethod {
                        paramCount(0)
                    }
                }
            }
            if (result.isEmpty()) throw Exception("EnableCountTab method not found")
            result[0].getInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadTimeToSecondsMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val legacy = bridge.findMethod {
                matcher {
                    usingNumbers(223, 224)
                    modifiers = Modifier.STATIC
                    returnType = "java.lang.String"
                    paramCount = 2
                    paramTypes(null, "java.util.Calendar")
                }
            }
            if (legacy.isNotEmpty()) return@getMethod legacy.single().getMethodInstance(classLoader)

            // 2.26.47: literal 223/224 pindah ke helper pembanding dua Calendar, sehingga
            // formatter (Context, Calendar) tidak lagi memuatnya. Cari lewat bentuk
            // struktural: static, String, 2 param dengan param terakhir Calendar, dan
            // memanggil formatter lain ber-param (Context, String, Calendar).
            val candidates = bridge.findMethod {
                matcher {
                    modifiers = Modifier.STATIC
                    returnType = "java.lang.String"
                    paramCount = 2
                    paramTypes(null, "java.util.Calendar")
                }
            }
            candidates.firstOrNull { method ->
                method.invokes.any { invoke ->
                    invoke.isMethod &&
                            invoke.paramCount == 3 &&
                            invoke.paramTypeNames.getOrNull(1) == "java.lang.String" &&
                            invoke.paramTypeNames.getOrNull(2) == "java.util.Calendar" &&
                            invoke.returnTypeName == "java.lang.String"
                }
            }?.getMethodInstance(classLoader)
                ?: throw Exception("TimeToSeconds method not found")
        }
    }

    fun loadDndModeMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(classLoader, StringMatchType.Equals, "MessageHandler/start")
                ?: throw Exception("DndMode method not found")
        }
    }

    @JvmStatic
    fun loadCallingIncomingPushMethod(classLoader: ClassLoader): Method? {        return runCatching {
            UnobfuscatorCache.getInstance().getMethod(classLoader) {
                findFirstMethodUsingStrings(
                    classLoader,
                    StringMatchType.Equals,
                    "CallingIncomingPushObserver/postPushPayloadWithPing"
                ) ?: throw Exception("Incoming call push observer not found")
            }
        }.getOrNull()
    }

    @JvmStatic
    fun loadViewCoverPhotoCreateMethod(classLoader: ClassLoader): Method? {
        return UnobfuscatorCache.getInstance().getMethodOrNull(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Equals,
                "ViewCoverPhotoActivity/onCreate missing or invalid jid; finishing"
            )
        }
    }

    @JvmStatic
    fun loadGetCoverPhotoFileMethod(classLoader: ClassLoader): Method? {
        return UnobfuscatorCache.getInstance().getMethodOrNull(classLoader) {
            findFirstMethodUsingStrings(classLoader, StringMatchType.Equals, "me_cover_photo.jpg")
        }
    }

    @JvmStatic
    fun loadUpdateMissedCallNotificationMethod(classLoader: ClassLoader): Method? {
        return runCatching {
            UnobfuscatorCache.getInstance().getMethod(classLoader) {
                bridge.findMethod {
                    matcher {
                        modifiers = Modifier.STATIC
                        returnType(Void.TYPE)
                        paramCount = 3
                        usingStrings("missedcallnotification/update count: ")
                    }
                }.singleOrNull()?.getMethodInstance(classLoader)
                    ?: findScheduleMissedCallNotificationMethod(classLoader)
                    ?: throw Exception("Missed call notification update not found")
            }
        }.getOrNull()
    }

    private fun findScheduleMissedCallNotificationMethod(classLoader: ClassLoader): Method? {
        val addMethod = bridge.findMethod {
            matcher {
                returnType(Void.TYPE)
                paramTypes(null, Boolean::class.java.name)
                usingStrings("first_missed_call", "missedCalls")
            }
        }.singleOrNull() ?: return null
        return addMethod.invokes.singleOrNull {
            it.isMethod &&
                    it.declaredClassName == addMethod.declaredClassName &&
                    it.name != addMethod.name &&
                    !Modifier.isStatic(it.modifiers) &&
                    it.returnTypeName == Void.TYPE.name &&
                    it.paramTypeNames == addMethod.paramTypeNames
        }?.getMethodInstance(classLoader)
    }

    @JvmStatic
    fun loadCachedMessageStoreRowIdMethod(loader: ClassLoader): Method? {
        return UnobfuscatorCache.getInstance().getMethodOrNull(loader) {
            findAllMethodUsingStrings(
                loader,
                StringMatchType.Equals,
                "CachedMessageStore/getMessage/rowId"
            ).firstOrNull { it.parameterTypes.contentEquals(arrayOf(Long::class.javaPrimitiveType)) }
                ?: throw Exception("CachedMessageStore rowId method not found")
        }
    }

    @JvmStatic
    fun loadScrollToMessageMethod(loader: ClassLoader): Method? {
        return UnobfuscatorCache.getInstance().getMethodOrNull(loader) {
            val fMessage = loadFMessageClass(loader).name
            val controller = bridge.findClass {
                matcher {
                    methods {
                        add {
                            returnType = "void"
                            paramTypes(fMessage, fMessage, fMessage, Int::class.java.name)
                        }
                        add { returnType = "com.whatsapp.conversation.ConversationListViewImpl" }
                        add {
                            name = "<init>"
                            paramTypes(Context::class.java.name)
                        }
                    }
                }
            }.singleOrNull() ?: throw Exception("Conversation list controller not found")
            val scrollWithOptions = controller.findMethod {
                matcher {
                    returnType = "void"
                    paramTypes(fMessage, fMessage, fMessage, Int::class.java.name)
                }
            }.singleOrNull() ?: throw Exception("Scroll method not found")
            controller.findMethod {
                matcher {
                    modifiers = Modifier.PUBLIC
                    returnType = "void"
                    paramTypes(fMessage)
                    invokeMethods {
                        add { descriptor = scrollWithOptions.descriptor }
                    }
                }
            }.singleOrNull()?.getMethodInstance(loader)
                ?: throw Exception("Scroll-to-message wrapper not found")
        }
    }

    fun loadProcessVideoQualityClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.StartsWith,
                "ProcessVideoQuality("
            )
                ?: throw Exception("ProcessVideoQuality method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMenuManagerClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            val methods = findAllMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "MenuPopupHelper cannot be used without an anchor"
            )
            for (method in methods) {
                if (method.returnType == Void.TYPE) return@getClass method.declaringClass
            }
            throw Exception("MenuManager class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMenuStatusMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val menuIds = listOf(
                "menuitem_conversations_message_contact",
                "menuitem_about_this_status",
                "menuitem_status_info",
                "menuitem_status_my_status",
            ).map { Utils.getID(it, "id") }.filter { it != 0 }

            if (menuIds.isNotEmpty()) {
                val menuMethods = bridge.findMethod {
                    matcher {
                        returnType = "void"
                        paramCount = 1
                        paramTypes("android.view.Menu")
                        usingNumbers(menuIds)
                    }
                }
                if (menuMethods.isNotEmpty()) {
                    val target = menuMethods.firstOrNull {
                        val name = it.declaredClass?.name ?: return@firstOrNull false
                        name.endsWith("StatusPlaybackBaseFragment") || name.endsWith("StatusPlaybackContactFragment")
                    } ?: menuMethods.firstOrNull()
                    return@getMethod target!!.getMethodInstance(loader)
                }
            }

            if (menuIds.isNotEmpty()) {
                val menuMethods = bridge.findMethod {
                    matcher {
                        returnType = "void"
                        paramCount = 2
                        usingNumbers(menuIds)
                    }
                }
                if (menuMethods.isNotEmpty()) return@getMethod menuMethods[0].getMethodInstance(loader)
            }

            for (id in menuIds) {
                val methods = bridge.findMethod {
                    matcher { addUsingNumber(id) }
                }
                if (methods.isNotEmpty()) return@getMethod methods[0].getMethodInstance(loader)
            }
            throw Exception("MenuStatus method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadViewOnceMethod(classLoader: ClassLoader): Array<Method> {
        return UnobfuscatorCache.getInstance().getMethods(classLoader) {
            val method = bridge.findMethod {
                matcher {
                    addUsingString("INSERT_VIEW_ONCE_SQL", StringMatchType.Contains)
                }
            }
            if (method.isEmpty()) throw Exception("ViewOnce method not found")
            val methodData = method[0]
            val listMethods = methodData.invokes
            val list = ArrayList<Method>()
            for (m in listMethods) {
                val mInstance = m.getMethodInstance(classLoader)
                if (mInstance.declaringClass.isInterface && mInstance.declaringClass.methods.size == 2) {
                    val listClasses = bridge.findClass {
                        matcher {
                            addInterface(mInstance.declaringClass.name)
                        }
                    }
                    for (c in listClasses) {
                        val clazz = c.getInstance(classLoader)
                        for (m2 in clazz.declaredMethods) {
                            if (m2.parameterCount != 1 || m2.parameterTypes[0] != Int::class.javaPrimitiveType || m2.returnType != Void.TYPE) continue
                            list.add(m2)
                        }
                    }
                    if (list.isEmpty()) throw Exception("ViewOnce method not found")
                    return@getMethods list.toTypedArray()
                }
            }
            throw Exception("ViewOnce method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadViewOnceDownloadMenuMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val id1 = Utils.getID("ic_viewonce", "drawable")
            val setShowAsAction = MenuItem::class.java.getDeclaredMethod(
                "setShowAsAction",
                Int::class.javaPrimitiveType
            )
            val methodData = bridge.findMethod {
                matcher {
                    addUsingNumber(id1)
                    addInvoke(DexSignUtil.getMethodDescriptor(setShowAsAction))
                }
            }
            val result = methodData.stream().filter { m ->
                m.paramCount > 1 && m.paramTypeNames.contains(Menu::class.java.name)
            }.findFirst()
            if (!result.isPresent) throw Exception("ViewOnceDownloadMenu method not found")
            result.get().getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMaterialShapeDrawableClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            findFirstClassUsingStrings(
                loader,
                StringMatchType.Contains,
                "Compatibility shadow requested"
            )
                ?: throw Exception("MaterialShapeDrawable class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadPropsBooleanMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(loader, StringMatchType.Contains, "Unknown BooleanField")
                ?: throw Exception("Props method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadPropsIntegerMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(loader, StringMatchType.Contains, "Unknown IntField")
                ?: throw Exception("Props method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadPropsResolveMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val propsClass = loadPropsBooleanMethod(loader).declaringClass
            val staticCandidates = propsClass.declaredMethods.filter {
                val types = it.parameterTypes
                Modifier.isStatic(it.modifiers) &&
                        it.returnType == Any::class.java &&
                        types.size >= 4 &&
                        types[1] == propsClass &&
                        types[types.size - 2] == Int::class.javaPrimitiveType &&
                        types.last() == Boolean::class.javaPrimitiveType
            }
            val instanceCandidates = propsClass.declaredMethods.filter {
                val types = it.parameterTypes
                !Modifier.isStatic(it.modifiers) &&
                        it.returnType == Any::class.java &&
                        types.size >= 5 &&
                        types[1] == Int::class.javaObjectType &&
                        (types.last() == Int::class.javaPrimitiveType ||
                                (types.last() == Boolean::class.javaPrimitiveType &&
                                        types[types.size - 2] == Int::class.javaPrimitiveType))
            }
            staticCandidates.singleOrNull()
                ?: staticCandidates.singleOrNull { it.parameterTypes[2] == Int::class.javaObjectType }
                ?: instanceCandidates.singleOrNull()
                ?: throw Exception(
                    "Props resolve method not found (${staticCandidates.size} static, ${instanceCandidates.size} instance candidates)"
                )
        }
    }

    @Throws(Exception::class)
    fun loadVideoUploadParamsClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Equals,
                "shouldTranscodeAudio",
                "isSkipAudioTrack"
            ) ?: throw Exception("VideoUploadParams class not found")
        }
    }

    @Throws(Exception::class)
    fun loadVideoUploadParamsFields(classLoader: ClassLoader): HashMap<String, Field> {
        return UnobfuscatorCache.getInstance().getMapField(classLoader) {
            val clazz = loadVideoUploadParamsClass(classLoader)
            val methodData = bridge.getMethodData(clazz.getDeclaredMethod("toString"))
            val usingFields = methodData?.usingFields ?: emptyList()
            val usingStrings = methodData?.usingStrings ?: emptyList()
            val constantKeys = setOf("enableAVSynchronizedTranscoding", "sonicFactory")

            val result = HashMap<String, Field>()
            var fieldIndex = 0
            for (key in usingStrings) {
                if (fieldIndex == usingFields.size) break
                if (key in constantKeys) continue
                result[key] = usingFields[fieldIndex].field.getFieldInstance(classLoader)
                fieldIndex++
            }
            if (result["shouldTranscodeAudio"]?.type != Boolean::class.javaPrimitiveType) {
                throw Exception("VideoUploadParams fields are misaligned")
            }
            result
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun loadStatusItemTimestampMethod(loader: ClassLoader): Method? {
        return UnobfuscatorCache.getInstance().getMethodOrNull(loader) {
            val statusItemClass =
                loadUnknownStatusPlaybackMethod(loader).parameterTypes.first()
            val isStatusExpired = bridge.findMethod {
                matcher {
                    addUsingString("StatusInfoStore/isStatusExpired", StringMatchType.Contains)
                }
            }.firstOrNull() ?: throw Exception("isStatusExpired method not found")
            val candidates = sequenceOf(isStatusExpired) +
                    isStatusExpired.callers.asSequence()
                        .filter { it.paramTypeNames.contains(statusItemClass.name) }
            val getter = candidates.flatMap { it.invokes.asSequence() }.firstOrNull { invoke ->
                invoke.isMethod &&
                        invoke.paramCount == 0 &&
                        invoke.returnTypeName == Long::class.javaPrimitiveType!!.name &&
                        invoke.className == statusItemClass.name
            } ?: throw Exception("StatusItem timestamp method not found")
            getter.getMethodInstance(loader)
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun loadSelectedThemeSchemeMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val legacy = bridge.findMethod {
                matcher {
                    modifiers = Modifier.STATIC
                    paramCount = 1
                    usingStrings("selected_scheme_id")
                }
            }.firstOrNull {
                it.paramTypeNames.firstOrNull() == it.className && it.returnTypeName != "void"
            }
            if (legacy != null) return@getMethod legacy.getMethodInstance(classLoader)

            // 2.26.47: selected_scheme_id pindah ke method instance tanpa parameter.
            // Method static lama tetap menjadi accessor cache satu-parameter yang
            // memanggil method instance tersebut dan mengembalikan tipe scheme sama.
            val selectedScheme = bridge.findMethod {
                matcher {
                    paramCount = 0
                    usingStrings("selected_scheme_id")
                }
            }.firstOrNull { !Modifier.isStatic(it.modifiers) && it.returnTypeName != "void" }
                ?: throw NoSuchMethodException("Selected theme scheme reader not found")
            selectedScheme.callers.firstOrNull {
                Modifier.isStatic(it.modifiers) &&
                        it.paramCount == 1 &&
                        it.paramTypeNames.firstOrNull() == selectedScheme.className &&
                        it.returnTypeName == selectedScheme.returnTypeName
            }?.getMethodInstance(classLoader)
                ?: bridge.findMethod {
                    matcher {
                        paramCount = 0
                        usingStrings("selected_scheme_id")
                    }
                }.filter { it.returnTypeName != "void" }.firstNotNullOfOrNull { reader ->
                    reader.callers.firstOrNull {
                        it.isMethod && it.className == reader.className &&
                                Modifier.isStatic(it.modifiers) &&
                                it.paramTypeNames == listOf(reader.className) &&
                                it.returnTypeName == reader.returnTypeName
                    }
                }?.getMethodInstance(classLoader)
                ?: throw NoSuchMethodException("Selected theme scheme method not found")
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun loadDefaultThemeSchemeField(classLoader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(classLoader) {
            val method = loadSelectedThemeSchemeMethod(classLoader)
            val methodData = bridge.getMethodData(DexSignUtil.getMethodDescriptor(method))
                ?: throw NoSuchFieldException("Selected theme scheme method data not found")
            val ownFields = methodData.usingFields.filter {
                it.field.declaredClassName == method.declaringClass.name
            }
            val written = ownFields.filter { it.usingType.isWrite() }.map { it.field.name }.toSet()
            val readOnly = ownFields.filter { it.field.name !in written }
            readOnly.firstOrNull { it.field.typeName == method.returnType.name }
                ?.field?.getFieldInstance(classLoader)
                ?: run {
                    // 2.26.47: skema default dibungkus provider (getValue) dibanding field
                    // scheme langsung. Cari field kelas yang sama, dibaca method ini, dan
                    // tipe fieldnya punya getter tanpa parameter yang dipanggil method.
                    val provider = methodData.usingFields.firstOrNull { using ->
                        val fieldTypeName = using.field.typeName
                        using.field.declaredClassName == method.declaringClass.name &&
                                methodData.invokes.any {
                                    it.className == fieldTypeName &&
                                            it.paramCount == 0 &&
                                            it.returnTypeName != "void"
                                }
                    }
                    provider?.field?.getFieldInstance(classLoader)
                        ?: readOnly.asSequence()
                            .map { it.field.getFieldInstance(classLoader) }
                            .firstOrNull { field ->
                                field.type.isInterface &&
                                        field.type.methods.any {
                                            it.name == "getValue" && it.parameterCount == 0
                                        }
                            }
                        ?: throw NoSuchFieldException("Default theme scheme field not found")
                }
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadHomeConversationFragmentMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            bridge.findMethod {
                matcher {
                    usingStrings("com.whatsapp.home.ui.HomeActivity.ConversationFragment")
                    paramCount = 0
                }
            }.firstOrNull { it.returnTypeName.endsWith(".ConversationFragment") }
                ?.getMethodInstance(loader)
                ?: throw Exception("HomeConversationFragmentMethod not found")
        }
    }

    private val FRAMEWORK_PACKAGES =
        listOf("java.", "javax.", "kotlin.", "android.", "androidx.", "com.google.")

    @Throws(Exception::class)
    @JvmStatic
    fun loadHomeConversationDelegateFields(loader: ClassLoader): Array<Field> {
        return UnobfuscatorCache.getInstance().getFields(loader) {
            val chatClass = findFirstClassUsingStrings(
                loader,
                StringMatchType.Contains,
                "conversation/createconversation"
            )
            val fragmentClass = loadHomeConversationFragmentMethod(loader).returnType

            fun holdsDelegate(field: Field): Boolean =
                field.type != Any::class.java && field.type.isAssignableFrom(chatClass)

            fun instanceFields(clazz: Class<*>): List<Field> =
                generateSequence(clazz) { it.superclass }
                    .takeWhile { it != Any::class.java }
                    .flatMap { it.declaredFields.asSequence() }
                    .filter { !Modifier.isStatic(it.modifiers) && !it.type.isPrimitive }
                    .toList()

            val fragmentFields = fragmentClass.declaredFields
                .filter { !Modifier.isStatic(it.modifiers) && !it.type.isPrimitive }
            fragmentFields.firstOrNull(::holdsDelegate)?.let { return@getFields arrayOf(it) }
            fragmentFields.filter { holder ->
                FRAMEWORK_PACKAGES.none { holder.type.name.startsWith(it) }
            }.firstNotNullOfOrNull { holder ->
                instanceFields(holder.type).firstOrNull(::holdsDelegate)
                    ?.let { arrayOf(holder, it) }
            } ?: throw NoSuchFieldException("HomeConversationDelegate fields not found")
        }
    }


    @Throws(Exception::class)
    @JvmStatic
    fun loadUserJidConversationDelegate(loader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(loader) {
            val chatClass = findFirstClassUsingStrings(
                loader,
                StringMatchType.Contains,
                "conversation/createconversation"
            )
            val jidClass = findFirstClassUsingName(loader, StringMatchType.EndsWith, "jid.Jid")
            ReflectionUtils.getFieldByExtendType(chatClass, jidClass)
                ?: throw Exception("UserJidConversationDelegate field not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadNoneIncomingAckClass(loader: ClassLoader, ackType: Class<*>): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            bridge.findClass {
                matcher {
                    addInterface(ackType.name)
                    methods {
                        add {
                            name = "toString"
                            usingStrings("None")
                        }
                    }
                }
            }.firstOrNull { data ->
                val clazz = data.getInstance(loader)
                clazz.declaredFields.any { it.type == clazz && Modifier.isStatic(it.modifiers) }
            }?.getInstance(loader) ?: throw Exception("NoneIncomingAck class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadAntiRevokeMessageMethod(loader: ClassLoader): Method? {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            for (s in listOf("msgstore/revoke/", "msgstore/revoking/", "msgstore/revoking/has-placeholder", "msgstore/edit/revoke")) {
                val method = findFirstMethodUsingStrings(loader, StringMatchType.Contains, s)
                if (method != null) return@getMethod method
            }
            null
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMessageKeyField(loader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(loader) {
            val classList = bridge.findClass {
                matcher {
                    fieldCount(3)
                    addMethod {
                        addUsingString("Key")
                        name("toString")
                    }
                }
            }
            if (classList.isEmpty()) throw Exception("MessageKey class not found")
            for (classData in classList) {
                val keyMessageClass = classData.getInstance(loader)
                val classMessage = loadFMessageClass(loader)
                val fields = ReflectionUtils.getFieldsByExtendType(classMessage, keyMessageClass)
                if (fields.isEmpty()) continue
                return@getField fields[fields.size - 1]
            }
            throw Exception("MessageKey field not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadConversationRowClass(loader: ClassLoader): Class<*>? {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            val clazz = findFirstClassUsingStrings(
                loader,
                StringMatchType.Contains,
                "ConversationRow/setupUserNameInGroupView/"
            )
            if (clazz != null) return@getClass clazz
            val conversationHeader = Utils.getID("name_in_group", "id")
            val classData = bridge.findClass {
                matcher {
                    addMethod {
                        addUsingNumber(conversationHeader)
                    }
                }
            }
            for (c in classData) {
                val clazzInstance = c.getInstance(loader)
                if (ViewGroup::class.java.isAssignableFrom(clazzInstance)) return@getClass clazzInstance
            }
            null
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadUnknownStatusPlaybackMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val statusPlaybackClass = findFirstClassUsingName(
                loader,
                StringMatchType.EndsWith,
                "StatusPlaybackContactFragment"
            )
            val refreshCurrentPage = bridge.findMethod {
                matcher {
                    addUsingString("playbackFragment/refreshCurrentPageSubTitle message is empty")
                }
            }[0]
            val invokes = refreshCurrentPage.invokes
            for (invoke in invokes) {
                val method = invoke.getMethodInstance(loader)
                if (Modifier.isStatic(method.modifiers) && method.parameterCount > 1 &&
                    listOf(*method.parameterTypes).contains(statusPlaybackClass) &&
                    method.declaringClass === statusPlaybackClass
                ) {
                    return@getMethod method
                }
            }
            throw Exception("UnknownStatusPlayback method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadStatusPlaybackViewClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            val ids = listOf(Utils.getID("status_header", "id"), Utils.getID("menu", "id"))
            val clazz = bridge.findClass {
                matcher {
                    addMethod {
                        usingNumbers(ids)
                    }
                }
            }
            if (clazz.isEmpty()) throw Exception("Not Found StatusPlaybackViewClass")
            clazz[0].getInstance(loader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadBlueOnReplayMessageJobMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(loader, StringMatchType.Contains, "SendE2EMessageJob/onRun")
                ?: throw Exception("BlueOnReplayMessageJob method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadBlueOnReplayWaJobManagerMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val result =
                findFirstClassUsingStrings(loader, StringMatchType.Contains, "WaJobManager/start")
                    ?: throw Exception("BlueOnReplayWaJobManager method not found")
            val job = XposedHelpers.findClass("org.whispersystems.jobqueue.Job", loader)
            Arrays.stream(result.methods)
                .filter { m -> m.parameterCount == 1 && m.parameterTypes[0] === job }
                .findFirst()
                .orElse(null) ?: throw Exception("BlueOnReplayWaJobManager method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadArchiveChatClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            var clazz = findFirstClassUsingStrings(
                loader,
                StringMatchType.Contains,
                "archive/set-content-indicator-to-empty"
            )
            if (clazz == null)
                clazz = findFirstClassUsingStrings(
                    loader,
                    StringMatchType.Contains,
                    "archive/Unsupported mode in ArchivePreviewView:"
                )
            clazz ?: throw Exception("ArchiveHideView method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadAntiRevokeOnCallReceivedMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "voip/callStateChangedOnUIThread"
            )
                ?: throw Exception("OnCallReceiver method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadOnChangeStatus(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            var method = findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "ConversationViewFiller/setParentGroupProfilePhoto"
            )
                ?: throw Exception("OnChangeStatus method not found")

            if (method.parameterCount < 6) {
                val declaringClassData = bridge.getClassData(method.declaringClass)
                    ?: throw Exception("OnChangeStatus method not found")

                val arg1Class = loadWaContactClass(loader)
                val methodData = declaringClassData.findMethod {
                    matcher {
                        paramCount(6, 8)
                    }
                }

                for (methodItem in methodData) {
                    val paramTypes = methodItem.paramTypes
                    if (paramTypes[0].getInstance(loader) === arg1Class && paramTypes[1].getInstance(
                            loader
                        ) === arg1Class
                    ) {
                        method = methodItem.getMethodInstance(loader)
                        break
                    }
                }
            }
            method
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadViewHolder(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            val methods = bridge.findMethod {
                matcher {
                    usingNumbers(
                        Utils.getID("conversations_row_header_stub", "id"),
                        Utils.getID("pin_indicator", "id"),
                        Utils.getID("mute_indicator", "id"),
                        Utils.getID("contact_photo", "id")
                    )
                }
            }.stream()
                .filter { methodData ->
                    methodData.paramTypes.isNotEmpty() &&
                        methodData.paramTypes[0].name == Context::class.java.name
                }
                .collect(Collectors.toList())
            if (methods.isEmpty()) throw ClassNotFoundException("View Holder not found!")
            methods[0].getClassInstance(loader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadViewHolderField1(loader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(loader) {
            val class1 = loadOnChangeStatus(loader).declaringClass.superclass
            ReflectionUtils.getFieldByType(class1, loadViewHolder(loader))
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadStatusUserMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val id = UnobfuscatorCache.getInstance().getOfuscateIDString("lastseensun%s")
            if (id < 1) throw Exception("GetStatusUser ID not found")
            val result = bridge.findMethod {
                matcher {
                    addUsingNumber(id)
                    returnType(String::class.java)
                }
            }
            if (result.isNotEmpty()) return@getMethod result[result.size - 1].getMethodInstance(loader)
            // Since 2.26.41 the id is only used by an internal helper that does not
            // return String; fall back to the public instance formatter returning
            // String with non-primitive params declared in the same class.
            val users = bridge.findMethod {
                matcher {
                    addUsingNumber(id)
                }
            }
            if (users.isEmpty()) throw Exception("GetStatusUser method not found")
            for (methodData in users) {
                val declaringClass = loader.loadClass(methodData.className)
                val candidate = declaringClass.declaredMethods.firstOrNull { method ->
                    !method.isSynthetic &&
                        Modifier.isPublic(method.modifiers) &&
                        !Modifier.isStatic(method.modifiers) &&
                        method.returnType == String::class.java &&
                        method.parameterTypes.isNotEmpty() &&
                        method.parameterTypes.none { it.isPrimitive }
                }
                if (candidate != null) return@getMethod candidate
            }
            throw Exception("GetStatusUser method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadSendPresenceMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val methodData = bridge.findMethod {
                matcher {
                    addUsingString("app/send-presence-subscription jid=")
                }
            }
            if (methodData.isEmpty()) throw Exception("SendPresence method not found")
            var methodCallers = methodData[0].callers
            if (methodCallers.isEmpty()) {
                val method = methodData[0]
                val superMethodInterfaces = method.declaredClass!!.interfaces
                if (superMethodInterfaces.isEmpty()) throw Exception("SendPresence method interface list empty")
                val superMethod = superMethodInterfaces[0].findMethod {
                    matcher {
                        name(method.name)
                    }
                }.firstOrNull() ?: throw Exception("SendPresence method interface method not found")
                methodCallers = superMethod.callers
            }
            val newMethod = methodCallers.firstOrNull { it.paramCount == 4 }
                ?: throw Exception("SendPresence method not found 2")
            newMethod.getMethodInstance(loader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadPinnedHashSetMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "getPinnedJids/QUERY_CHAT_SETTINGS"
            )
                ?: throw Exception("PinnedHashSet method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadGetFiltersMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val clazzFilters = findFirstClassUsingStrings(
                loader,
                StringMatchType.Contains,
                "conversations/filter/performFiltering"
            )
                ?: throw RuntimeException("Filters class not found")
            Arrays.stream(clazzFilters.declaredMethods).parallel()
                .filter { m -> m.name == "publishResults" }.findFirst().orElse(null)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadPinnedInChatMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val method = bridge.findMethod {
                matcher {
                    addUsingNumber(3732)
                    returnType(Int::class.java)
                }
            }
            if (method.isEmpty()) throw RuntimeException("PinnedInChat method not found")
            method[0].getMethodInstance(loader)
        }
    }


    @Throws(Exception::class)
    @JvmStatic
    fun loadBlueOnReplayViewButtonMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "PLAYBACK_PAGE_ITEM_ON_CREATE_VIEW_END"
            )
                ?: throw RuntimeException("BlueOnReplayViewButton method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadBlueOnReplayStatusViewMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "StatusPlaybackPage/onViewCreated"
            )
                ?: throw RuntimeException("BlueOnReplayViewButton method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadChatLimitDeleteMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val clazz = findFirstClassUsingStrings(
                loader,
                StringMatchType.Contains,
                "app/time server update processed"
            )
                ?: throw RuntimeException("ChatLimitDelete class not found")
            var method = Arrays.stream(clazz.declaredMethods)
                .filter { m -> m.returnType == Long::class.javaPrimitiveType && Modifier.isStatic(m.modifiers) }
                .findFirst().orElse(null)
            if (method == null) {
                val methodList = bridge.getClassData(clazz)?.findMethod {
                    matcher {
                        opCodes(
                            OpCodesMatcher().opNames(
                                listOf(
                                    "invoke-static",
                                    "move-result-wide",
                                    "iget-wide",
                                    "const-wide/16",
                                    "cmp-long",
                                    "if-eqz",
                                    "iget-wide",
                                    "add-long/2addr",
                                    "return-wide",
                                    "iget-wide",
                                    "cmp-long",
                                    "if-eqz",
                                    "iget-wide",
                                    "goto",
                                    "invoke-static",
                                    "move-result-wide",
                                    "iget-wide",
                                    "sub-long/2addr",
                                    "return-wide"
                                )
                            )
                        )
                    }
                } ?: return@getMethod null
                if (methodList.isEmpty()) throw RuntimeException("ChatLimitDelete method not found")
                method = methodList[0].getMethodInstance(loader)
            }
            method
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadChatLimitDelete2Method(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "dialog/delete no messages",
                "pref_delete_media"
            )
                ?: throw RuntimeException("ChatLimitDelete2 method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadNewMessageMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val clazzMessageName = loadFMessageClass(loader).name
            val anchors = listOf(
                "extra_payment_note",
                "message_secret_key_tag",
                "message_text",
                "futureproof"
            )
            var method: java.lang.reflect.Method? = null
            for (anchor in anchors) {
                val listMethods = bridge.findMethod {
                    searchPackages("com.whatsapp")
                    matcher {
                        addUsingString(anchor, StringMatchType.Equals)
                    }
                }
                if (listMethods.isEmpty()) continue
                method = listMethods[0].invokes.parallelStream()
                    .filter { invoke ->
                        clazzMessageName == invoke.declaredClass?.name &&
                                invoke.returnType != null &&
                                invoke.returnType?.name == "java.lang.String"
                    }.findFirst().orElse(null)?.getMethodInstance(loader)
                if (method != null) break
            }
            method ?: run {
                val fMsgClass = loader.loadClass(clazzMessageName)
                val fallback = fMsgClass.declaredMethods.firstOrNull { m ->
                    m.parameterCount == 0 && m.returnType == String::class.java
                } ?: throw RuntimeException("NewMessage method not found")
                fallback
            }
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadOriginalMessageKey(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "FMessageUtil/getOriginalMessageKeyIfEdited"
            )?.let { return@getMethod it }

            // Fallback: the util string is gone on 2.26.47.xx, so rebuild the
            // shape instead - a static helper taking FMessage, reading the key
            // field, asking FMessage whether the message was edited and
            // returning a Key obtained from another class.
            val fMessageClass = loadFMessageClass(loader)
            val keyField = loadMessageKeyField(loader)
            val keyClassName = keyField.type.name
            bridge.findMethod {
                matcher {
                    modifiers = Modifier.STATIC
                    paramTypes(fMessageClass.name)
                    returnType = keyClassName
                    addUsingField(DexSignUtil.getFieldDescriptor(keyField), UsingType.Read)
                    addInvoke {
                        declaredClass(fMessageClass.name)
                        returnType = Boolean::class.java.name
                        paramCount = 0
                    }
                }
            }.firstOrNull { method ->
                method.invokes.any { invoke ->
                    invoke.isMethod && invoke.declaredClassName != fMessageClass.name &&
                            invoke.paramTypeNames == listOf(fMessageClass.name) &&
                            invoke.returnType?.fields?.any { it.typeName == keyClassName } == true
                }
            }?.getMethodInstance(loader)
                ?: throw RuntimeException("MessageEdit method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadNewMessageWithMediaMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val methodList = bridge.findMethod {
                matcher {
                    addUsingString("INSERT_TABLE_MESSAGE_QUOTED", StringMatchType.Equals)
                }
            }
            if (methodList.isEmpty()) throw Exception("NewMessageWithMedia method not found")
            val methodData = methodList[0]
            val invokes = methodData.invokes
            val clazzMessageName = loadFMessageClass(loader).name
            val method = invokes.parallelStream()
                .filter { invoke ->
                    clazzMessageName == invoke.declaredClass?.name &&
                            invoke.returnType != null &&
                            invoke.returnType?.name == "java.lang.String"
                }.findFirst().orElse(null)
                ?: throw RuntimeException("NewMessageWithMedia method not found")
            method.getMethodInstance(loader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMessageTextGetterOverrides(loader: ClassLoader): Array<Method> {
        return UnobfuscatorCache.getInstance().getMethods(loader) {
            val abstractGetter = loadNewMessageWithMediaMethod(loader)
            val subclasses = bridge.findClass {
                matcher {
                    superClass(abstractGetter.declaringClass.name)
                }
            }
            val overrides = ArrayList<Method>()
            for (classData in subclasses) {
                try {
                    val clazz = classData.getInstance(loader)
                    val override = clazz.declaredMethods.firstOrNull {
                        it.name == abstractGetter.name &&
                                it.parameterCount == 0 &&
                                it.returnType == String::class.java
                    }
                    if (override != null) overrides.add(override)
                } catch (_: Throwable) {
                }
            }
            if (overrides.isEmpty()) throw NoSuchMethodException("No concrete text-getter override")
            overrides.toTypedArray()
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMessageEditMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "MessageEditInfoStore/insertEditInfo/missing"
            )
                ?: throw RuntimeException("MessageEdit method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadCallerMessageEditMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val methodData1 = bridge.getMethodData(loadMessageEditMethod(loader))
            val fMessage = loadFMessageClass(loader)
            val invokes = methodData1!!.invokes
            for (methodData in invokes) {
                if (methodData.isConstructor) continue
                val method = methodData.getMethodInstance(loader)
                if (Modifier.isStatic(method.modifiers) &&
                    method.parameterCount == 1 && method.parameterTypes[0] == fMessage &&
                    !method.returnType.isPrimitive
                ) {
                    return@getMethod methodData.getMethodInstance(loader)
                }
            }
            throw RuntimeException("CallerMessageEdit method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMessageEditTimestampField(loader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(loader) {
            val editInfoClass = loadCallerMessageEditMethod(loader).returnType
            val methodData = bridge.getMethodData(loadMessageEditMethod(loader))
                ?: throw NoSuchFieldException("MessageEdit method data not found")
            for (ufield in methodData.usingFields) {
                val field = ufield.field.getFieldInstance(loader)
                if (field.declaringClass == editInfoClass &&
                    field.type == Long::class.javaPrimitiveType
                ) {
                    return@getField field
                }
            }
            throw NoSuchFieldException("MessageEdit timestamp field not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadGetEditMessageMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val method = findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "MessageEditInfoStore/insertEditInfo/missing"
            )
                ?: throw RuntimeException("GetEditMessage method not found")
            val methodData = bridge.getMethodData(DexSignUtil.getMethodDescriptor(method))
                ?: throw RuntimeException("GetEditMessage method not found")
            val invokes = methodData.invokes
            for (invoke in invokes) {
                if (invoke.paramTypes.isEmpty() && invoke.declaredClass == methodData.paramTypes[0]) {
                    return@getMethod invoke.getMethodInstance(loader)
                }
                if (Modifier.isStatic(invoke.getMethodInstance(loader).modifiers) &&
                    invoke.paramTypes[0] == methodData.paramTypes[0] &&
                    invoke.paramTypes[0] != invoke.declaredClass
                ) {
                    return@getMethod invoke.getMethodInstance(loader)
                }
            }
            throw RuntimeException("GetEditMessage method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadSetEditMessageField(loader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(loader) {
            var method = findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "CoreMessageStore/updateCheckoutMessageWithTransactionInfo"
            )
            if (method == null)
                method = findFirstMethodUsingStrings(
                    loader,
                    StringMatchType.Contains,
                    "UPDATE_MESSAGE_ADD_ON_FLAGS_MAIN_SQL"
                ) ?: return@getField null
            val classData = bridge.getClassData(loadFMessageClass(loader))
            val methodData = bridge.getMethodData(DexSignUtil.getMethodDescriptor(method))
            val usingFields = methodData!!.usingFields
            for (f in usingFields) {
                val field = f.field
                if (field.declaredClass == classData && field.type.name == Long::class.javaPrimitiveType?.name) {
                    return@getField field.getFieldInstance(loader)
                }
            }
            throw RuntimeException("SetEditMessage method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadCoreMessageStore(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            var clazz = findFirstClassUsingStrings(
                loader,
                StringMatchType.Contains,
                "CoreMessageStore/updateCheckoutMessageWithTransactionInfo"
            )
            if (clazz == null)
                clazz = findFirstClassUsingStrings(
                    loader,
                    StringMatchType.Contains,
                    "UPDATE_MESSAGE_ADD_ON_FLAGS_MAIN_SQL"
                )
            clazz ?: throw Exception("CoreMessageStore class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadDialogViewClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            val id = Utils.getID("touch_outside", "id")
            val results = bridge.findMethod {
                matcher {
                    addUsingNumber(id)
                    returnType(FrameLayout::class.java)
                }
            }
            if (results.isEmpty()) throw Exception("DialogView class not found")
            results[0].declaredClass!!.getInstance(loader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadRecreateFragmentConstructor(loader: ClassLoader): Constructor<*> {
        return UnobfuscatorCache.getInstance().getConstructor(loader) {
            val data = bridge.findMethod {
                searchPackages("X.")
                matcher {
                    addUsingString("Instantiated fragment")
                }
            }
            if (data.isEmpty()) throw RuntimeException("RecreateFragment method not found")
            if (!data.single().isConstructor) throw RuntimeException("RecreateFragment method not found")
            data.single().getConstructorInstance(loader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadOnTabItemAddMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "Maximum number of items supported by"
            )
                ?: throw RuntimeException("OnTabItemAdd method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadGetViewConversationMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val clazz = XposedHelpers.findClass(
                "com.whatsapp.conversationslist.ConversationsFragment",
                loader
            )
            // 2.26.46 memindahkan implementasi ConversationsFragment ke
            // ConversationsFragmentKt sebagai base class, jadi declaredMethods kelas
            // turunan tidak lagi memuat method ini. Telusuri hierarki kelas: jalur lama
            // tetap ditemukan lebih dulu kalau method masih dideklarasikan di kelas itu.
            val hierarchy = ArrayList<Class<*>>()
            var current: Class<*>? = clazz
            while (current != null && current != Any::class.java) {
                hierarchy.add(current)
                current = current.superclass
            }
            for (declaring in hierarchy) {
                val found = Arrays.stream(declaring.declaredMethods).filter { m ->
                    m.parameterCount == 3 &&
                            m.returnType == View::class.java &&
                            LayoutInflater::class.java in m.parameterTypes
                }.findFirst().orElse(null)
                if (found != null) {
                    if (declaring != clazz) {
                        XposedBridge.log(
                            "[Unobfuscator] GetViewConversation ditemukan di superclass " +
                                    declaring.name
                        )
                    }
                    return@getMethod found
                }
            }
            throw RuntimeException("GetViewConversation method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadOnMenuItemSelected(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val aClass = XposedHelpers.findClass("androidx.viewpager.widget.ViewPager", loader)
            val result = Arrays.stream(aClass.declaredMethods).filter { m ->
                m.parameterCount == 4 &&
                        m.parameterTypes[0] == Int::class.javaPrimitiveType &&
                        m.parameterTypes[1] == Int::class.javaPrimitiveType &&
                        m.parameterTypes[2] == Boolean::class.javaPrimitiveType &&
                        m.parameterTypes[3] == Boolean::class.javaPrimitiveType
            }.collect(Collectors.toList())
            if (result.isEmpty()) throw RuntimeException("OnMenuItemSelected method not found")
            result[1]
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadOnUpdateStatusChanged(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val clazzData = bridge.findClass {
                matcher {
                    addUsingString("UpdatesViewModel/")
                }
            }.firstOrNull()
            val methodSeduleche = XposedHelpers.findMethodBestMatch(
                Timer::class.java,
                "schedule",
                TimerTask::class.java,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType
            )
            var result = clazzData?.findMethod {
                matcher {
                    addInvoke(DexSignUtil.getMethodDescriptor(methodSeduleche))
                }
            } ?: emptyList()
            if (result.isEmpty()) {
                result = bridge.findMethod {
                    matcher {
                        addUsingString("UpdatesViewModel/Scheduled updates list refresh")
                    }
                }
            }
            if (result.isEmpty()) throw RuntimeException("OnUpdateStatusChanged method not found")
            result[0].getMethodInstance(loader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadGetInvokeField(loader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(loader) {
            val method = loadOnUpdateStatusChanged(loader)
            val methodData = bridge.getMethodData(DexSignUtil.getMethodDescriptor(method))
            val fields = methodData!!.usingFields
            val field = fields.stream().map { it.field }
                .filter { f -> f.declaredClass == methodData.declaredClass }.findFirst()
                .orElse(null)
                ?: throw RuntimeException("GetInvokeField method not found")
            field.getFieldInstance(loader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadStatusInfoClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            findFirstClassUsingStrings(loader, StringMatchType.Contains, "ContactStatusDataItem")
                ?: throw RuntimeException("StatusInfo class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadStatusListUpdatesClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            findFirstClassUsingStrings(loader, StringMatchType.Contains, "StatusListUpdates")
                ?: throw RuntimeException("StatusListUpdates class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadTabFrameClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            findFirstClassUsingStrings(loader, StringMatchType.Contains, "android:menu:presenters")
                ?: throw RuntimeException("TabFrame class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadRemoveChannelRecClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            findFirstClassUsingStrings(
                loader,
                StringMatchType.Contains,
                "hasNewsletterSubscriptions"
            )
                ?: throw RuntimeException("RemoveChannelRec class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadUpdatesFragmentOnStartMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Equals,
                "UpdatesFragment/onStart"
            ) ?: throw NoSuchMethodException("UpdatesFragment onStart not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadUpdatesFragmentAsyncInitMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Equals,
                "UpdatesFragment/onFragmentAsyncInit"
            ) ?: throw NoSuchMethodException("UpdatesFragment async init not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadFilterAdaperClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            val clazzList = bridge.findClass {
                matcher {
                    addMethod {
                        addUsingString("CONTACTS_FILTER")
                        paramCount(1)
                        addParamType(Int::class.java)
                    }
                }
            }
            if (clazzList.isNotEmpty()) return@getClass clazzList[0].getInstance(loader)
            findFilterAdapterClass(loader)
                ?: throw RuntimeException("FilterAdapter class not found")
        }
    }

    /**
     * Fallback for WhatsApp 2.26.40.xx+, where "CONTACTS_FILTER" moved into the
     * ConversationFilter enum and the adapter no longer references it directly.
     * The adapter is identified structurally: a RecyclerView adapter backed by a
     * CopyOnWriteArrayList of filters with a setFilter(int) method.
     */
    @Throws(Exception::class)
    @JvmStatic
    private fun findFilterAdapterClass(loader: ClassLoader): Class<*>? {
        val candidates = bridge.findClass {
            matcher {
                addFieldForType(CopyOnWriteArrayList::class.java)
                addMethod {
                    paramCount(1)
                    addParamType(Int::class.javaPrimitiveType)
                    returnType(Void.TYPE)
                }
            }
        }
        val resolved = candidates.mapNotNull { convertRealClass(it, loader) }
            .filter { !it.isInterface }
        return resolved.firstOrNull { clazz ->
            clazz.methods.any { it.name == "getItemViewType" && it.parameterCount == 1 }
        } ?: resolved.firstOrNull()
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadSeeMoreConstructor(loader: ClassLoader): Constructor<*> {
        return UnobfuscatorCache.getInstance().getConstructor(loader) {
            val commentClass =
                findFirstClassUsingName(loader, StringMatchType.EndsWith, "CommentTextView")
            val commentClassData = bridge.getClassData(commentClass)
            val methods = commentClassData!!.methods
            val arrayList = ArrayList<ClassData>()
            methods.forEach { methodData ->
                val invokes = methodData.invokes
                val classes =
                    invokes.stream().map { it.declaredClass!! }.collect(Collectors.toSet())
                arrayList.addAll(classes)
            }

            val clazzData = bridge.findClass {
                searchIn(arrayList)
                matcher {
                    addMethod {
                        addUsingNumber(16384)
                        addUsingNumber(512)
                        addUsingNumber(64)
                        addUsingNumber(16)
                    }
                }
            }.singleOrNull() ?: throw RuntimeException("SeeMore constructor 1 not found")

            for (method in clazzData.methods) {
                if (method.paramCount > 1 && method.isConstructor &&
                    method.paramTypes.stream()
                        .allMatch { c -> c.name == Int::class.javaPrimitiveType?.name }
                ) {
                    return@getConstructor method.getConstructorInstance(loader)
                }
            }
            throw RuntimeException("SeeMore constructor 2 not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadSendStickerMethods(loader: ClassLoader): Array<Method> {
        return UnobfuscatorCache.getInstance().getMethods(loader) {
            findAllMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "StickerGridViewItem.StickerLocal"
            )
                .ifEmpty { throw RuntimeException("SendSticker method not found") }
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMaterialAlertDialog(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val callConfirmationFragment = XposedHelpers.findClass(
                "com.whatsapp.calling.fragment.CallConfirmationFragment",
                loader
            )
            val method = ReflectionUtils.findMethodUsingFilter(callConfirmationFragment) { m ->
                m.parameterCount == 1 && m.parameterTypes[0] == Bundle::class.java
            }
            val methodData = bridge.getMethodData(method)
            val invokes = methodData!!.invokes
            for (invoke in invokes) {
                if (invoke.isMethod && Modifier.isStatic(invoke.modifiers) && invoke.paramCount == 1 &&
                    invoke.paramTypes[0].name == Context::class.java.name
                ) {
                    return@getMethod invoke.getMethodInstance(loader)
                }
                if (invoke.isMethod && invoke.paramCount == 1 &&
                    invoke.paramTypes[0].name == Context::class.java.name
                ) {
                    return@getMethod invoke.getMethodInstance(loader)
                }
            }
            throw RuntimeException("MaterialAlertDialog not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadJidFactory(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "lid_me",
                "status_me",
                "s.whatsapp.net"
            )
                ?: throw RuntimeException("JidFactory method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadGroupCheckAdminMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val classData = bridge.findClass {
                matcher {
                    addUsingString("saveGroupParticipants/INSERT_GROUP_PARTICIPANT_USER")
                }
            }.singleOrNull() ?: throw RuntimeException("GroupCheckAdmin class data not found")
            val groupChatClass =
                findFirstClassUsingName(loader, StringMatchType.EndsWith, "GroupChatInfoActivity")
            val onCreateMenu = ReflectionUtils.findMethodUsingFilter(groupChatClass) { method ->
                method.name == "onCreateContextMenu"
            }
            val onCreateMenuData = bridge.getMethodData(onCreateMenu)
            val invokes = onCreateMenuData!!.invokes.stream()
                .filter { m -> m.declaredClassName == classData.name }
                .collect(Collectors.toList())
            for (invoke in invokes) {
                val invokeMethod = invoke.getMethodInstance(loader)
                if (invokeMethod.parameterCount != 2 || invokeMethod.returnType != Boolean::class.javaPrimitiveType) continue
                if (invokeMethod.parameterTypes[1].name.contains("jid.UserJid")) {
                    XposedBridge.log("FIND: $invokeMethod")
                    return@getMethod invokeMethod
                }
            }
            throw RuntimeException("GroupCheckAdmin method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadStartPrefsConfig(loader: ClassLoader): Constructor<*> {
        return UnobfuscatorCache.getInstance().getConstructor(loader) {
            val results = bridge.findMethod {
                matcher {
                    addUsingString("startup_migrated_version")
                }
            }
            if (results.isEmpty()) throw RuntimeException("StartPrefsConfig constructor not found")
            results[0].getConstructorInstance(loader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadCheckOnlineMethod(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            var method = findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "MessageHandler/handleConnectionThreadReady connectionready"
            )
            if (method == null)
                method = findFirstMethodUsingStrings(
                    loader,
                    StringMatchType.Contains,
                    "app/xmpp/recv/handle_available"
                )
            method ?: throw RuntimeException("CheckOnline method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadEphemeralInsertdb(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val method = bridge.findMethod {
                matcher {
                    addUsingString("expire_timestamp")
                    addUsingString("ephemeral_initiated_by_me")
                    addUsingString("ephemeral_trigger")
                    returnType(ContentValues::class.java)
                }
            }
            if (method.isEmpty()) throw RuntimeException("FieldExpireTime method not found")
            method[0].getMethodInstance(loader)
        }
    }


    @Throws(Exception::class)
    @JvmStatic
    fun loadVideoViewContainerClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            findFirstClassUsingStrings(
                loader,
                StringMatchType.Contains,
                "frame_visibility_serial_worker"
            ) ?: findFirstClassUsingStrings(
                // 2.26.46 dropped frame_visibility_serial_worker; same class still owns this log line
                loader,
                StringMatchType.Contains,
                "thumb view type is not correct"
            )
                ?: throw RuntimeException("VideoViewContainer class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadImageVewContainerClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            val clazzList = bridge.findClass {
                matcher {
                    addMethod {
                        addUsingNumber(Utils.getID("hd_invisible_touch", "id"))
                        addUsingNumber(Utils.getID("control_btn", "id"))
                    }
                }
            }
            if (clazzList.isEmpty()) throw RuntimeException("ImageViewContainer class not found")
            for (clazzData in clazzList) {
                val clazz = clazzData.getInstance(loader)
                if (ViewGroup::class.java.isAssignableFrom(clazz)) return@getClass clazz
            }
            throw ClassNotFoundException("Class ImageViewContainer not Found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun getFilterView(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            val filterId = Utils.getID("conversations_swipe_to_reveal_filters_stub", "id")
            val results = bridge.findClass {
                matcher {
                    addMethod {
                        addUsingNumber(filterId)
                    }
                }
            }
            if (results.isEmpty()) throw RuntimeException("FilterView class not found")
            results[0].getInstance(loader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadActionUser(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            val fMessageClass = loadFMessageClass(loader)
            val result = bridge.findMethod {
                matcher {
                    paramTypes(fMessageClass, String::class.java, Boolean::class.javaPrimitiveType)
                    modifiers(Modifier.PUBLIC or Modifier.FINAL)
                    returnType(Boolean::class.javaPrimitiveType!!)
                }
            }.singleOrNull() ?: throw RuntimeException("ActionUser class not found")
            result.declaredClass!!.getInstance(loader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadOnPlaybackFinished(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "playbackPage/onPlaybackContentFinished"
            )
                ?: throw RuntimeException("OnPlaybackFinished method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadNextStatusRunMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val methodList = bridge.findMethod {
                matcher {
                    addUsingString("playMiddleTone")
                    name("run")
                }
            }
            if (methodList.isEmpty()) throw RuntimeException("RunNextStatus method not found")
            methodList[0].getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadOnInsertReceipt(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val method = bridge.findMethod {
                matcher {
                    addUsingString("INSERT_RECEIPT_USER")
                    paramCount(1)
                }
            }.singleOrNull() ?: throw RuntimeException("OnInsertReceipt method not found")
            method.getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadSendAudioTypeMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val classMsgReplyAct = findFirstClassUsingName(
                classLoader,
                StringMatchType.EndsWith,
                "MessageReplyActivity"
            )
            val method = classMsgReplyAct.getMethod(
                "onActivityResult",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Intent::class.java
            )
            val methodData = bridge.getMethodData(method) ?: return@getMethod null
            val invokes = methodData.invokes
            for (invoke in invokes) {
                if (!invoke.isMethod) continue
                val m1 = invoke.getMethodInstance(classLoader)
                val params = listOf(*m1.parameterTypes)
                if (params.contains(MutableList::class.java) && params.contains(Int::class.javaPrimitiveType) && params.contains(
                        Uri::class.java
                    )
                ) {
                    return@getMethod m1
                }
            }
            throw NoSuchMethodException("SendAudioType method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadOriginFMessageField(classLoader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(classLoader) {
            val commonStrings = arrayOf(
                "audio/ogg; codecs=opus",
                "audio/ogg",
                "audio/amr",
                "audio/mp4",
                "audio/aac"
            )

            val clazz = loadFMessageClass(classLoader)

            for (str in commonStrings) {
                try {
                    val result = bridge.findMethod {
                        matcher {
                            addUsingString(str, StringMatchType.Contains)
                        }
                    }
                    if (result.isEmpty()) continue

                    for (m in result) {
                        val fields = m.usingFields
                        for (field in fields) {
                            val f = field.field.getFieldInstance(classLoader)
                            if (f.declaringClass == clazz) return@getField f
                        }
                    }
                } catch (_: Exception) {
                }
            }
            throw RuntimeException("OriginFMessageField field not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadForwardAudioTypeMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val results = findAllMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "FMessageFactory/newFMessageForForward/thumbnail"
            )
            if (results.isEmpty()) throw RuntimeException("ForwardAudioType method not found")
            if (results.size > 1) {
                findFirstMethodUsingStrings(
                    classLoader,
                    StringMatchType.Contains,
                    "forwardable",
                    "FMessageFactory/newFMessageForForward/thumbnail"
                )!!
            } else {
                findFirstMethodUsingStrings(
                    classLoader,
                    StringMatchType.Contains,
                    "Non-forwardable message("
                )!!
            }
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadPlaybackSpeed(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val stringCandidates = listOf(
                "heroaudioplayer/setPlaybackSpeed",
                "FbHeroAudioPlayer/setPlaybackSpeed",
                "HeroServicePlayer.setPlaybackSpeed",
                "HeroManager.setPlaybackSpeed",
            )
            for (s in stringCandidates) {
                val method = findFirstMethodUsingStrings(classLoader, StringMatchType.Contains, s)
                if (method != null) return@getMethod method
            }

            val withNewSpeed = bridge.findMethod {
                matcher {
                    addUsingString("setPlaybackSpeed", StringMatchType.Contains)
                    addUsingString("newSpeed", StringMatchType.Contains)
                }
            }
            if (withNewSpeed.isNotEmpty()) {
                return@getMethod withNewSpeed.first().getMethodInstance(classLoader)
            }

            val heroFailed = bridge.findMethod {
                matcher {
                    addUsingString("FbHeroAudioPlayer/setPlaybackSpeed failed", StringMatchType.Contains)
                }
            }
            if (heroFailed.isNotEmpty()) {
                return@getMethod heroFailed.first().getMethodInstance(classLoader)
            }

            throw RuntimeException("PlaybackSpeed method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadListUpdateItems(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val method = bridge.findMethod {
                matcher {
                    addUsingString("Running diff util, updates list size", StringMatchType.Contains)
                }
            }
            if (method.isEmpty()) throw RuntimeException("ListUpdateItems method not found")
            method[0].getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadHeaderChannelItemClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "NewsletterHeaderDataItem(enableExploreButton="
            )
                ?: findFirstClassUsingStrings(classLoader, StringMatchType.Contains, "statusTilesEnabled")
                ?: findFirstClassUsingStrings(classLoader, StringMatchType.Contains, "NewsletterHeaderDataItem")
                ?: throw RuntimeException("HeaderChannelItem class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadListChannelItemClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "isMuteIndicatorEnabled"
            )
                ?: throw RuntimeException("NewsletterDataItem class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadExpirationClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            val methods = findAllMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "software_forced_expiration"
            )
            val expirationMethod = Arrays.stream(methods)
                .filter { methodData -> methodData.returnType == Date::class.java }
                .findFirst().orElse(null) ?: throw RuntimeException("Expiration class not found")
            expirationMethod.declaringClass
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadAbsViewHolder(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(classLoader, StringMatchType.Contains, "not recyclable")
                ?: throw RuntimeException("AbsViewHolder class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadFragmentViewMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "this was called before onCreateView()"
            )
                ?: throw RuntimeException("FragmentView method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadCopiedMessageMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "conversation/copymessage"
            )
                ?: throw RuntimeException("CopiedMessage method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadSenderPlayedClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "sendmethods/sendClearDirty"
            )
                ?: throw RuntimeException("SenderPlayed class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadSenderPlayedMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val clazz = loadSenderPlayedClass(classLoader)
            val abstractMediaMessageClass = loadAbstractMediaMessageClass(classLoader)
            val interfaces = abstractMediaMessageClass.interfaces

            val interfacesList = ArrayList<Class<*>>()
            interfacesList.add(abstractMediaMessageClass)
            interfacesList.addAll(listOf(*interfaces))

            var methodResult: Method? = null
            main_loop@ for (method in clazz.methods) {
                if (method.parameterCount != 1) continue
                val parameterType = method.parameterTypes[0]
                for (interfaceClass in interfacesList) {
                    if (interfaceClass.isAssignableFrom(parameterType)) {
                        methodResult = method
                        break@main_loop
                    }
                }
            }

            val fmessageClass = loadFMessageClass(classLoader)
            if (methodResult == null) {
                val method = findFirstMethodUsingStrings(
                    classLoader,
                    StringMatchType.Contains,
                    "mediaHash and fileType not both present for upload URL generation"
                )
                if (method != null) {
                    val cMethods = bridge.getMethodData(method)!!.invokes
                    Collections.reverse(cMethods)
                    for (cmethod in cMethods) {
                        if (cmethod.isMethod && cmethod.paramCount == 1) {
                            val cParamType = cmethod.paramTypes[0].getInstance(classLoader)
                            if (fmessageClass.isAssignableFrom(cParamType)) {
                                methodResult = cmethod.getMethodInstance(classLoader)
                                break
                            }
                        }
                    }
                }
            }

            methodResult ?: throw RuntimeException("SenderPlayed method not found 2")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadSenderPlayedBusiness(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val loadSenderPlayed = loadSenderPlayedClass(classLoader)
            ReflectionUtils.findMethodUsingFilter(loadSenderPlayed) { method ->
                method.parameterCount > 0 && method.parameterTypes[0] == Set::class.java
            } ?: throw RuntimeException("SenderPlayedBusiness method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMediaTypeField(classLoader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(classLoader) {
            val methodData = bridge.findMethod {
                matcher {
                    addUsingString("conversation/refresh")
                }
            }
            if (methodData.isEmpty()) throw RuntimeException("MediaType: aux method not found")
            val fclass = bridge.getClassData(loadFMessageClass(classLoader))
            val usingFields = methodData[0].usingFields
            for (f in usingFields) {
                val field = f.field
                if (field.declaredClass == fclass && field.type.name == Int::class.javaPrimitiveType?.name) {
                    return@getField field.getFieldInstance(classLoader)
                }
            }
            throw RuntimeException("MediaType field not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadDefaultDoodleWallpaperMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader, StringMatchType.Equals,
                "ConversationDelegate/marker point: getDoodleWallpaperDrawable_start"
            ) ?: throw RuntimeException("Default doodle wallpaper factory not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadBubbleDrawableMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val methodData = bridge.findMethod {
                matcher {
                    addUsingString("Unreachable code: direction=")
                    returnType(Drawable::class.java)
                }
            }
            if (methodData.isEmpty()) throw Exception("BubbleDrawable method not found")
            methodData[0].getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadBallonDateDrawable(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val methodData = bridge.findMethod {
                matcher {
                    addUsingString("Unreachable code: direction=")
                    returnType(Rect::class.java)
                }
            }
            if (methodData.isEmpty()) throw Exception("LoadDateWrapper method not found")
            val clazz = methodData[0].getMethodInstance(classLoader).declaringClass
            ReflectionUtils.findMethodUsingFilterIfExists(clazz) { m ->
                listOf(
                    1,
                    2
                ).contains(m.parameterCount) && m.parameterTypes[0] == Int::class.javaPrimitiveType && m.returnType == Drawable::class.java
            } ?: throw RuntimeException("DateWrapper method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadBallonBorderDrawable(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val clazz = loadBallonDateDrawable(classLoader).declaringClass
            ReflectionUtils.findMethodUsingFilterIfExists(clazz) { m ->
                m.parameterCount == 3 && m.returnType == Drawable::class.java
            } ?: throw RuntimeException("Ballon Border method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadRootDetector(classLoader: ClassLoader): Array<Method> {
        return UnobfuscatorCache.getInstance().getMethods(classLoader) {
            val methods =
                findAllMethodUsingStrings(classLoader, StringMatchType.Contains, "/system/bin/su")
            if (methods.isEmpty()) throw RuntimeException("RootDetector method not found")
            methods
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadCheckEmulator(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "Android SDK built for x86"
            )
                ?: throw RuntimeException("CheckEmulator method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadCheckCustomRom(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(classLoader, StringMatchType.Contains, "cyanogen")
                ?: throw RuntimeException("CheckCustomRom method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadTranscribeMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "transcribe: starting transcription"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadCheckSupportLanguage(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "Unsupported language"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadTranscriptSegment(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "TranscriptionSegment("
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadStateChangeMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "presencestatemanager/startTransitionToUnavailable/new-state"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadCachedMessageStoreKey(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "CachedMessageStore/getMessage/key"
            )
                ?: throw RuntimeException("CachedMessageStore class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadAbstractMediaMessageClass(loader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(loader) {
            for (str in listOf(
                "first_viewed_timestamp",
                "Field is set but is null in MediaDataV2"
            )) {
                val classList = bridge.findClass {
                    matcher {
                        addUsingString(str)
                    }
                }
                for (clazz in classList) {
                    val clazzInstance = clazz.getInstance(loader)
                    if (FMessageWpp.checkUnsafeIsFMessage(
                            loader,
                            clazzInstance
                        )
                    ) return@getClass clazzInstance
                }
            }
            throw ClassNotFoundException("AbstractMediaMessage Not Found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadFragmentClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(classLoader, StringMatchType.Contains, "mFragmentId=#")
                ?: throw RuntimeException("Fragment class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMediaQualitySelectionMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            var methodData = bridge.findMethod {
                matcher {
                    addUsingString("enable_media_quality_tool")
                    returnType(Boolean::class.javaPrimitiveType!!)
                }
            }
            if (methodData.isEmpty()) {
                methodData = bridge.findMethod {
                    matcher {
                        addUsingString("show_media_quality_toggle")
                        returnType(Boolean::class.javaPrimitiveType!!)
                    }
                }
            }
            if (methodData.isEmpty()) throw RuntimeException("MediaQualitySelection method not found")
            methodData[0].getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadFmessageTimestampField(classLoader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(classLoader) {
            val fmessageClass = loadFMessageClass(classLoader)
            val chatLimitDelete2Method = loadChatLimitDelete2Method(classLoader)
            val usingFields = bridge.getMethodData(chatLimitDelete2Method)!!.usingFields
            for (uField in usingFields) {
                val field = uField.field
                if (field.declaredClass.name == fmessageClass.name && field.type.name == Long::class.javaPrimitiveType?.name) {
                    return@getField field.getFieldInstance(classLoader)
                }
            }
            throw RuntimeException("FMessage Timestamp method not found")
        }
    }


    @Throws(Exception::class)
    @JvmStatic
    fun loadFilterItemClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            var methodList = bridge.findMethod {
                matcher {
                    addUsingNumber(Utils.getID("invisible_height_placeholder", "id"))
                    addUsingNumber(Utils.getID("container_view", "id"))
                }
            }
            if (methodList.isNotEmpty()) return@getClass methodList[0].getClassInstance(classLoader)

            for (s in listOf(
                "ConversationsFilter/selectFilter",
                "has_seen_detected_outcomes_nux"
            )) {
                val applyClazz =
                    findFirstClassUsingStrings(classLoader, StringMatchType.Contains, s) ?: continue
                methodList = bridge.findMethod {
                    matcher {
                        paramTypes(View::class.java, applyClazz)
                    }
                }
                if (methodList.isNotEmpty()) return@getClass methodList[0].getClassInstance(
                    classLoader
                )
            }

            for (s in listOf("FilterItem(text=", "chat_filter_pill", "SmbChatFiltersUtilsImpl")) {
                val clazz = findFirstClassUsingStrings(classLoader, StringMatchType.Contains, s) ?: continue
                return@getClass clazz
            }

            throw RuntimeException("FilterItemClass Not Found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadProximitySensorListenerClasses(classLoader: ClassLoader): Array<Class<*>> {
        return UnobfuscatorCache.getInstance().getClasses(classLoader) {
            val classDataList = bridge.findClass {
                matcher {
                    addInterface(SensorEventListener::class.java.name)
                }
            }
            if (classDataList.isEmpty()) throw Exception("Class SensorEventListener not found")
            classDataList.stream().map { classData -> convertRealClass(classData, classLoader) }
                .filter { it != null }
                .map { it!! }
                .toArray { length -> arrayOfNulls<Class<*>>(length) }
        }
    }


    @Throws(Exception::class)
    @JvmStatic
    fun loadTcTokenMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "GET_RECEIVED_TOKEN_AND_TIMESTAMP_BY_JID"
            )!!
        }
    }

    fun loadStatusDataClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            bridge.findClass {
                matcher {
                    addUsingString("StatusData(", StringMatchType.StartsWith)
                }
            }.single().getInstance(classLoader)
        }
    }

    fun loadStatusProfileMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val statusClass = loadStatusDataClass(classLoader)
            // Method ini pindah ke ConversationsFragmentKt di 2.26.46, jadi telusuri
            // hierarki ConversationsFragment, bukan hanya kelas concrete-nya.
            val convClass = findFirstClassUsingName(
                classLoader,
                StringMatchType.EndsWith,
                ".ConversationsFragment"
            )
            generateSequence(convClass) { it.superclass }
                .takeWhile { it.name.contains("ConversationsFragment") }
                .firstNotNullOfOrNull { clazz ->
                    bridge.getClassData(clazz.name)?.findMethod {
                        matcher {
                            anyOf {
                                statusClass.declaredMethods.filter {
                                    it.returnType == Boolean::class.javaPrimitiveType
                                }.forEach {
                                    match {
                                        addInvoke(DexSignUtil.getMethodDescriptor(it))
                                    }
                                }
                            }
                        }
                    }?.singleOrNull {
                        it.paramCount > 0 &&
                                !Modifier.isStatic(it.modifiers) &&
                                it.paramTypeNames[0] == "android.view.View"
                    }
                }?.getMethodInstance(classLoader)
                ?: throw NoSuchMethodException("StatusProfile method not found")
        }
    }

    @Throws(ClassNotFoundException::class)
    @JvmStatic
    fun getClassByName(className: String, classLoader: ClassLoader): Class<*> {
        if (cacheClasses.containsKey(className)) return cacheClasses[className]!!
        val classDataList = bridge.findClass {
            matcher {
                className(className, StringMatchType.EndsWith)
            }
        }
        if (classDataList.isEmpty()) throw RuntimeException("Class $className not found!")
        val clazz = classDataList[0].getInstance(classLoader)
        cacheClasses[className] = clazz
        return clazz
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadVoipManager(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            val voipClass = WppCore.voipManagerClass
            val superClasses = bridge.findClass {
                matcher {
                    superClass(voipClass.name)
                }
            }
            if (superClasses.isEmpty()) throw ClassNotFoundException("VoipManager Class not found")
            for (supclass in superClasses) {
                if (!Modifier.isAbstract(supclass.modifiers)) return@getClass supclass.getInstance(
                    classLoader
                )
            }
            throw ClassNotFoundException("VoipManager Class not found")
        }
    }

    /**
     * `com.whatsapp.voipcalling.VoipCall` tidak ada lagi di 2.26.49.x, jadi
     * implementasi konkret `getPeerJid()` dicari lewat nama method literal.
     */
    @JvmStatic
    fun loadGetPeerJidMethods(classLoader: ClassLoader): List<Method> {
        return runCatching {
            bridge.findMethod {
                searchPackages("com.whatsapp")
                matcher {
                    name = "getPeerJid"
                    paramCount(0)
                }
            }.filter {
                it.isMethod && !Modifier.isAbstract(it.modifiers) &&
                    it.returnType?.name?.endsWith("Jid") == true
            }.mapNotNull { runCatching { it.getMethodInstance(classLoader) }.getOrNull() }
        }.getOrDefault(emptyList())
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadVoipActivityClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            val voipCls = findFirstClassUsingName(
                classLoader,
                StringMatchType.Contains,
                "VoipActivityV2"
            ) ?: findFirstClassUsingName(
                classLoader,
                StringMatchType.Contains,
                "VoipActivity"
            )
            voipCls!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadWaContactClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "problematic contact:"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadViewAddSearchBarMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            for (str in listOf(
                "HeaderFooterRecyclerViewAdapter/addHeaderViewItemIfNeeded",
                "HeaderFooterRecyclerViewAdapter/addFooterViewItemAtPositionIfNeeded"
            )) {
                val method = findFirstMethodUsingStrings(classLoader, StringMatchType.Contains, str)
                if (method != null) return@getMethod method
            }
            throw RuntimeException("ViewAddSearchBar method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadAddOptionSearchBarMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val classData = bridge.getClassData(WppCore.homeActivityClass)
                ?: return@getMethod null
            var methodData = classData.findMethod {
                matcher {
                    addUsingNumber(Utils.getID("menuitem_search", "id"))
                    addUsingNumber(200)
                    paramCount(1)
                    addParamType(Menu::class.java)
                }
            }
            // WhatsApp 2.26.43+ moved onPrepareOptionsMenu/menu building into HomeActivityKt (superclass)
            if (methodData.isEmpty()) {
                methodData = classData.superClass?.findMethod {
                    matcher {
                        addUsingNumber(Utils.getID("menuitem_search", "id"))
                        addUsingNumber(200)
                        paramCount(1)
                        addParamType(Menu::class.java)
                    }
                } ?: methodData
            }
            // Fallback: walk the whole com.whatsapp.* superclass chain (2.26.44+ may move
            // the callback one level deeper, or drop the menu-id literals entirely).
            if (methodData.isEmpty()) {
                val chained = homeActivityClassDataChain(WppCore.homeActivityClass)
                    .firstNotNullOfOrNull { chainData ->
                        chainData.findMethod {
                            matcher {
                                addUsingNumber(Utils.getID("menuitem_search", "id"))
                                addUsingNumber(200)
                                paramCount(1)
                                addParamType(Menu::class.java)
                            }
                        }.firstOrNull()
                    }
                if (chained != null) return@getMethod chained.getMethodInstance(classLoader)
            }
            if (methodData.isEmpty()) throw NoSuchMethodError("MenuSearch not found in HomeActivity")
            methodData[0].getMethodInstance(classLoader)
        }
    }

    /**
     * Resolves a HomeActivity options-menu method ("onCreateOptionsMenu" / "onPrepareOptionsMenu")
     * by signature instead of by name. WhatsApp 2.26.43+ (R8 full mode) renamed and moved these
     * methods to a superclass (HomeActivityKt), so name-based reflection
     * (findAndHookMethod(..., "onCreateOptionsMenu", ...)) fails with NoSuchMethodError.
     *
     * Walks the actual superclass chain of [homeActivityClass], so the returned method is always
     * hookable via XposedBridge.hookMethod (works for static bridge methods too).
     *
     * @return the resolved method, or `null` if it does not exist in this WhatsApp build.
     */
    @JvmStatic
    fun findHomeMenuMethod(classLoader: ClassLoader, menuArgPosition: Int = 0): Method? {
        return try {
            val menuClass = Menu::class.java
            var current: Class<*>? = WppCore.homeActivityClass

            while (current != null && current != Any::class.java) {
                val match = current.declaredMethods.firstOrNull { method ->
                    method.parameterTypes.size == 1 &&
                        method.parameterTypes[menuArgPosition] == menuClass
                }
                if (match != null) return match
                current = current.superclass
            }
            null
        } catch (e: Throwable) {
            XposedBridge.log("[Unobfuscator] findHomeMenuMethod failed: ${e.message}")
            null
        }
    }

    /**
     * Same as [findHomeMenuMethod] but DexKit-based: matches the method using the
     * `menuitem_search`/`menuitem_conversations` menu ids plus signature. More precise, but it
     * depends on DexKit being available, therefore [findHomeMenuMethod] is the primary strategy.
     */
    @JvmStatic
    fun loadHomeMenuMethod(classLoader: ClassLoader): Method? {
        val searchId = Utils.getID("menuitem_search", "id")
        val conversationsId = Utils.getID("menuitem_conversations", "id")

        return try {
            UnobfuscatorCache.getInstance().getMethod(classLoader) {
                val candidates = mutableListOf<ClassData>()
                var current = bridge.getClassData(WppCore.homeActivityClass)
                while (current != null && candidates.size < 4) {
                    candidates.add(current)
                    current = current.superClass
                }

                for (classData in candidates) {
                    val methodData = classData.findMethod {
                        matcher {
                            paramCount(1)
                            addParamType(Menu::class.java)
                            if (searchId != 0) addUsingNumber(searchId)
                            if (conversationsId != 0) addUsingNumber(conversationsId)
                        }
                    }
                    if (methodData.isNotEmpty()) return@getMethod methodData[0].getMethodInstance(classLoader)
                }

                // Fallback: strict matching (2.26.43+ may drop the menu-id literals)
                for (classData in candidates) {
                    val methodData = classData.findMethod {
                        matcher {
                            paramCount(1)
                            addParamType(Menu::class.java)
                        }
                    }
                    if (methodData.isNotEmpty()) return@getMethod methodData[0].getMethodInstance(classLoader)
                }
                throw NoSuchMethodError("HomeActivity options-menu method not found")
            }
        } catch (e: Throwable) {
            XposedBridge.log("[Unobfuscator] loadHomeMenuMethod failed: ${e.message}")
            // Last resort: plain reflection over the superclass chain
            findHomeMenuMethod(classLoader)
        }
    }

    /**
     * Resolves the stanza writer that serializes a [ProtocolTreeNode] into the encrypted
     * socket stream. Used to drop leaked delivery receipts before they leave the device.
     *
     * Anchored on the DeflaterOutputStream constructor invocation inside the writer.
     */
    @Throws(Exception::class)
    @JvmStatic
    fun loadStanzaWriterMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val protocolTreeNodeClass = loadProtocolTreeNodeClass(classLoader)
            val found = bridge.findMethod {
                matcher {
                    paramTypes(protocolTreeNodeClass.name, "int")
                    returnType = "void"
                    addInvoke("Ljava/util/zip/DeflaterOutputStream;-><init>(Ljava/io/OutputStream;)V")
                }
            }
            if (found.isEmpty()) throw NoSuchMethodError("StanzaWriter method not found")
            if (found.size > 1) {
                XposedBridge.log(
                    "[Unobfuscator] loadStanzaWriterMethod: ${found.size} candidates, using first"
                )
            }
            found[0].getMethodInstance(classLoader)
        }
    }

    /**
     * Resolves the bottom navigation base class. WhatsApp 2.26.43+ introduced
     * `WDSBottomBar`, which extends the real bottom bar class that declares
     * `getMaxItemCount`. The returned class is the base class (superclass when the
     * match is `WDSBottomBar`).
     */
    @Throws(Exception::class)
    @JvmStatic
    fun loadBottomNavigationViewClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader, "BottomNavigationView") {
            val clazz = bridge.findClass {
                matcher {
                    anyOf {
                        match {
                            className(".BottomNavigationView", StringMatchType.EndsWith)
                        }
                        match {
                            className(".WDSBottomBar", StringMatchType.EndsWith)
                        }
                    }
                }
            }.firstOrNull()?.getInstance(classLoader)
                ?: throw ClassNotFoundException("BottomNavigationView class not found")
            if (clazz.simpleName == "WDSBottomBar") clazz.superclass else clazz
        }
    }

    /**
     * Walks the superclass chain of [homeActivityClass] while it stays inside the
     * `com.whatsapp.` package, so menu callbacks moved to a generated superclass
     * (WhatsApp 2.26.43+) are still reachable.
     */
    private fun homeActivityClassDataChain(homeActivityClass: Class<*>): List<ClassData> {
        val chain = ArrayList<ClassData>()
        var current = bridge.getClassData(homeActivityClass)
        while (current != null && current.name.startsWith("com.whatsapp.")) {
            chain.add(current)
            current = current.superClass
        }
        return chain
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadAddMenuAndroidX(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "Maximum number of items supported by"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadConvertLidToJid(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "WaJidMapRepository/getPhoneJidByAccountUserJid"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadConvertJidToLid(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            findFirstMethodUsingStrings(
                loader,
                StringMatchType.Contains,
                "WaJidMapRepository/getAccountUserJidByPhoneJid"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMeManagerClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(classLoader, StringMatchType.StartsWith, "memanager/setMe")
                ?: throw RuntimeException("MeManager class not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMySearchBarMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.EndsWith,
                "search_bar_render_start"
            )
                ?: throw NoSuchMethodException("MySearchBar method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadAdVerifyMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val method = bridge.findMethod {
                matcher {
                    usingStrings("is_wfal_paused")
                    paramCount(1)
                }
            }.singleOrNull() ?: throw NoSuchMethodException("loadAdVerify Not Found")
            method.getMethodInstance(classLoader)
        }
    }

    private fun findConversationsHeightMethodData(classLoader: ClassLoader): MethodData? {
        val hierarchy = generateSequence(
            ReflectionUtils.findClass(
                "com.whatsapp.conversationslist.ConversationsFragment",
                classLoader
            )
        ) { it.superclass }
            .takeWhile { it.name.contains("ConversationsFragment") }
            .toList()
        hierarchy.firstNotNullOfOrNull { clazz ->
            bridge.getClassData(clazz.name)?.findMethod {
                matcher {
                    returnType = "int"
                    paramCount = 0
                    modifiers = Modifier.PRIVATE
                }
            }?.firstOrNull()
        }?.let { return it }

        return hierarchy.firstNotNullOfOrNull { clazz ->
            bridge.findMethod {
                matcher {
                    returnType = "int"
                    paramCount = 1
                    modifiers = Modifier.STATIC
                    addInvoke("Landroid/content/res/Resources;->getDimensionPixelSize(I)I")
                    callerMethods {
                        add { declaredClass = clazz.name }
                    }
                }
            }.firstOrNull { it.paramTypeNames.firstOrNull() == it.declaredClassName }
        }
    }

    private fun headerDimenIds(methodData: MethodData): List<Int> =
        methodData.usingNumbers.filter { it.bitWidth == 32 }.map { it.intValue() }
            .filter { idInt ->
                (idInt ushr 24) == 0x7F && ((idInt ushr 16) and 0xFF) == 0x07
            }.distinct()

    @JvmStatic
    @Throws(Exception::class)
    fun loadFilterDimenId(classLoader: ClassLoader): Int {
        return UnobfuscatorCache.getInstance().getNumber(classLoader) {
            val methodData = findConversationsHeightMethodData(classLoader)
                ?: throw Exception("ConversationsFragment A00 method not found")
            val dimenIds = headerDimenIds(methodData)
            val dimenId = if (Modifier.isStatic(methodData.modifiers)) {
                dimenIds.lastOrNull()
            } else {
                dimenIds.firstOrNull()
            }
            dimenId ?: throw Exception("Filter dimen ID not found in ConversationsFragment")
        }.toInt()
    }

    @JvmStatic
    @Throws(Exception::class)
    fun loadHeaderRowDimenId(classLoader: ClassLoader): Int {
        return UnobfuscatorCache.getInstance().getNumber(classLoader) {
            val methodData = findConversationsHeightMethodData(classLoader)
                ?: throw Exception("ConversationsFragment A00 method not found")
            val dimenIds = headerDimenIds(methodData)
            if (Modifier.isStatic(methodData.modifiers) && dimenIds.size > 1) {
                dimenIds.first()
            } else {
                0
            }
        }.toInt()
    }

    @JvmStatic
    @Throws(Exception::class)
    fun loadChatFilterViewMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val value = Utils.getID("conversations_swipe_to_reveal_filter_recycler_view", "id")
            val method = bridge.findMethod {
                matcher {
                    usingNumbers(value)
                    modifiers = Modifier.PUBLIC or Modifier.STATIC
                }
            }.firstOrNull() ?: throw RuntimeException("ChatFilterView method not found")
            return@getMethod method.getMethodInstance(classLoader)
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun loadConversationsHeightMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val methodData = findConversationsHeightMethodData(classLoader)
                ?: throw RuntimeException("ConversationsFragment height calculation method not found")
            return@getMethod methodData.getMethodInstance(classLoader)
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun loadConversationsUpdateLayoutMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val classData = bridge.findClass {
                matcher {
                    className(".ConversationsFragment", StringMatchType.EndsWith)
                }
            }
            val methodData = classData.findMethod {
                matcher {
                    paramCount = 1
                    paramTypes(classData.first().name)
                    returnType = "void"
                    modifiers = Modifier.PUBLIC or Modifier.STATIC
                }
            }.firstOrNull() ?: throw RuntimeException("ConversationsFragment update layout method not found")
            return@getMethod methodData.getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadNotificationMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val invokedMethod = bridge.findMethod {
                matcher {
                    addUsingString("LastMessageStore/getLastMessagesForNotificationAfterReply")
                }
            }.singleOrNull() ?: throw RuntimeException("Notification invoked method not found")
            invokedMethod.getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadLockedChatsMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            // The locked chats screen reads its list from a no-arg ArrayList getter on the chats
            // manager. R8 merges the fragment's A2l into its superclass, so scan both.
            val lockedFragment = bridge.getClassData(
                "com.whatsapp.conversation.conversationslist.LockedConversationsFragment"
            )
            if (lockedFragment != null) {
                val candidates = listOfNotNull(lockedFragment, lockedFragment.superClass)
                    .flatMap { it.methods }
                    .filter { it.paramCount == 0 && it.returnType?.name == List::class.java.name }
                    .flatMap { it.invokes }
                    .filter {
                        it.isMethod && !Modifier.isStatic(it.modifiers) && it.paramCount == 0 &&
                                it.returnType?.name == ArrayList::class.java.name
                    }
                    .distinctBy { it.descriptor }
                val notificationInvokes = runCatching {
                    bridge.getMethodData(loadNotificationMethod(classLoader))
                }.getOrNull()?.invokes?.map { it.descriptor }?.toSet().orEmpty()
                val reachable = candidates.filter { it.descriptor in notificationInvokes }
                // The locked getter filters the chat list through a (Jid) -> boolean check
                val locked = reachable.firstOrNull { candidate ->
                    candidate.invokes.any {
                        it.isMethod && it.paramCount == 1 && it.returnType?.name == "boolean"
                    }
                }
                if (locked != null) {
                    return@getMethod locked.getMethodInstance(classLoader)
                }
            }

            val classData = bridge.findClass {
                matcher {
                    addUsingString("conversationsmgr/replacecontact")
                }
            }.singleOrNull() ?: throw RuntimeException("ConversationsManager class not found")

            val invokedMethod = bridge.getMethodData(loadNotificationMethod(classLoader))
            for (invoke in invokedMethod!!.invokes) {
                if (!invoke.isMethod) continue
                if (invoke.className != classData.name) continue
                if (invoke.returnType?.name != ArrayList::class.java.name) continue
                return@getMethod invoke.getMethodInstance(classLoader)
            }
            throw RuntimeException("LockedChats method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadGetProfilePhotoMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "contactPhotosBitmapManager/getphotostream/"
            )!!
        }
    }


    @Throws(Exception::class)
    @JvmStatic
    fun loadChatCacheClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(classLoader, StringMatchType.StartsWith, "Chatscache/")!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadLoadedContactsMethod(classLoader: ClassLoader): Method? {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            // 2.26.43-, anchor: method dengan resource id 8726 (feature flag picker) + 1 param Object
            val methods = bridge.findMethod {
                matcher {
                    addUsingNumber(8726)
                    paramCount(1)
                    addParamType(Any::class.java)
                }
            }
            if (methods.isNotEmpty()) return@getMethod methods[0].getMethodInstance(classLoader)

            // 2.26.44+, WhatsApp memindahkan callback onContactsLoaded ke ContactPickerFragment
            // dan mengubur resource-id anchor, tetapi string log-nya masih ada.
            val loadedAll = bridge.findMethod {
                matcher {
                    addUsingString("ContactPickerFragment/onContactsLoaded/loaded all:")
                    paramCount(1)
                }
            }
            if (loadedAll.isNotEmpty()) return@getMethod loadedAll[0].getMethodInstance(classLoader)

            // Fallback terakhir: method di ContactPickerFragment yang menerima payload list kontak.
            // 2.27.2+: FQN lengkap kelas hilang dari string pool (masih ada sebagai descriptor dex),
            // jadi cari kelasnya lewat string log yang tetap dipakai, baru cocokkan nama kelasnya.
            val pickerFragment = runCatching {
                findFirstClassUsingName(
                    classLoader,
                    StringMatchType.EndsWith,
                    "contact.ui.picker.ContactPickerFragment"
                )
            }.getOrNull() ?: findFirstClassUsingStrings(
                classLoader,
                StringMatchType.EndsWith,
                "ContactPickerFragment"
            )?.let { cls ->
                cls.takeIf { it.name.endsWith("contact.ui.picker.ContactPickerFragment") }
            }
            if (pickerFragment != null) {
                val candidate = pickerFragment.declaredMethods.firstOrNull { m ->
                    m.parameterCount == 1 &&
                        !Modifier.isStatic(m.modifiers) &&
                        m.returnType == Void.TYPE &&
                        m.parameterTypes[0].name.startsWith("X.")
                }
                if (candidate != null) return@getMethod candidate
            }

            throw NoSuchMethodException("ContactPicker onContactsLoaded method not found")
        }
    }

    fun loadVideoTranscoderStartMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            // The classic "VideoTranscoder/transcodeVideoNew/" task was removed before
            // 2.26.43 (absent from both 2.26.43.76 and 2.26.45.3), so the videolite
            // spec-builder path below is the only one that can resolve.
            findVideoTranscoderStartMethod(classLoader)
            ?: throw NoSuchMethodException("VideoTranscoder start method not found")
        }
    }

    /**
     * Resolves the transcode entry point. The classic VideoTranscoder task
     * ("VideoTranscoder/transcodeVideoNew/") was removed before 2.26.43, so the
     * only supported path is the videolite-based BaseMediaProcessingEngine flow.
     * The transcode entry point is the spec builder that takes the media processor
     * as its first argument and a MediaDataVideoConfiguration holder (a class
     * declaring a configuration field plus the transcode boolean flags) as its second.
     */
    @Throws(Exception::class)
    @JvmStatic
    private fun findVideoTranscoderStartMethod(classLoader: ClassLoader): Method? {
        val configurationClass = runCatching {
            loadMediaDataVideoConfigurationClass(classLoader)
        }.getOrNull() ?: return null

        if (!getAllMapFields(configurationClass).containsKey("forceSingleTranscoding")) return null

        val holderTypes = bridge.findClass {
            matcher { addFieldForType(configurationClass) }
        }.mapNotNull { convertRealClass(it, classLoader) }
            .filter { booleanFieldCount(it) >= 3 }
            .map { it.name }
            .toHashSet()
        if (holderTypes.isEmpty()) return null

        val candidates = bridge.findMethod {
            matcher { paramCount(2) }
        }
        return candidates.asSequence()
            .filter { it.paramTypeNames.size == 2 && it.paramTypeNames[1] in holderTypes }
            .mapNotNull { convertRealMethod(it, classLoader) }
            .firstOrNull {
                !Modifier.isStatic(it.modifiers) &&
                    booleanFieldCount(it.parameterTypes[0]) >= 3
            }
    }

    private fun booleanFieldCount(clazz: Class<*>): Int {
        var current: Class<*>? = clazz
        var count = 0
        while (current != null && current != Any::class.java) {
            count += current.declaredFields.count { it.type == Boolean::class.javaPrimitiveType }
            current = current.superclass
        }
        return count
    }


    fun loadMediaTranscoderStart(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            bridge.findMethod {
                matcher {
                    usingStrings("MediaTranscode/Starting")
                }
            }.first().getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadWaContactGetWaNameField(classLoader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(classLoader) {
            val method = bridge.findMethod {
                matcher {
                    addUsingString("ContactManagerDatabase/updateContactWAName")
                }
            }.singleOrNull() ?: throw NoSuchMethodException("WaContactGetWaName field not found")

            val waContact = loadWaContactClass(classLoader).name
            val usingFields = method.usingFields
            for (usingField in usingFields) {
                val field = usingField.field
                if (field.className == waContact && field.type.name == String::class.java.name) {
                    return@getField field.getFieldInstance(classLoader)
                }
            }
            val waContactData = loadWaContactDataClass(classLoader).name
            for (usingField in usingFields) {
                val field = usingField.field
                if (field.className == waContactData && field.type.name == String::class.java.name) {
                    return@getField field.getFieldInstance(classLoader)
                }
            }
            throw NoSuchMethodException("WaContactGetWaName field not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadWaContactDataClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(classLoader, StringMatchType.EndsWith, "WaContactData")!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadWaContactDataDisplayNameMethod(classLoader: ClassLoader): Field? {
        return UnobfuscatorCache.getInstance().getField(classLoader) {
            val methods = bridge.findMethod {
                matcher {
                    addUsingString("ContactManagerDatabase/updateGroupInfo")
                }
            }
            if (methods.isEmpty()) throw NoSuchMethodException("WaContactDiplayName not found")

            val waContactDataClassName = loadWaContactDataClass(classLoader).name
            val waContactClassName = loadWaContactClass(classLoader).name
            val invokes = methods[0].invokes
            for (invoke in invokes) {
                if (invoke.className != waContactClassName) continue
                if (invoke.returnTypeName == String::class.java.name) {
                    for (usingFieldData in invoke.usingFields) {
                        if (usingFieldData.field.declaredClassName != waContactDataClassName) continue
                        if (usingFieldData.field.typeName == String::class.java.name) {
                            return@getField usingFieldData.field.getFieldInstance(classLoader)
                        }
                    }
                }
            }
            for (usingFieldData in methods[0].usingFields) {
                if (usingFieldData.field.declaredClassName != waContactDataClassName) continue
                if (usingFieldData.field.typeName == String::class.java.name) {
                    return@getField usingFieldData.field.getFieldInstance(classLoader)
                }
            }
            null
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadGetWaContactMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "ContactManager/getContactFromCacheOrDbByJid"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadSharedPreferencesClasses(classLoader: ClassLoader): Array<Class<*>>? {
        return UnobfuscatorCache.getInstance().getClasses(classLoader) {
            val classesData = bridge.findClass {
                matcher {
                    addInterface(SharedPreferences::class.java.name)
                }
            }
            if (classesData.isEmpty()) return@getClasses null
            classesData.stream()
                .map { classData -> convertRealClass(classData, classLoader) }
                .filter { clazz -> clazz != null && !Modifier.isAbstract(clazz.modifiers) }
                .toArray { length -> arrayOfNulls<Class<*>>(length) }
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadPinnedChatsPremiumUpsellMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            bridge.findMethod {
                matcher {
                    returnType(Boolean::class.javaPrimitiveType!!)
                    paramCount(2)
                    addUsingNumber(3)
                    modifiers(Modifier.STATIC)
                }
            }.filter {
                val types = it.paramTypeNames
                types[0] == it.className && types[1] == Set::class.java.name
            }.singleOrNull()?.getMethodInstance(classLoader)
                ?: throw NoSuchMethodException("PinnedChatsPremiumUpsell method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadPinChatHandlerMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "PinChatHandler/setArchive"
            ) ?: throw NoSuchMethodException("PinChatHandler method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadPinSelectedChatsMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "ConversationPinHelper/pinSelectedJids max="
            ) ?: throw NoSuchMethodException("PinSelectedChats method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadTrimExcessPinnedChatsMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "ConversationPinHelper/trimExcessPinnedChats"
            ) ?: throw NoSuchMethodException("TrimExcessPinnedChats method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadSetPinnedLimitMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "ChatSettingsStore/setPin"
            )
                ?: throw NoSuchMethodException("SetPinnedLimit method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun getAllMapFields(clazz: Class<*>): HashMap<String, Field> {
        val cache = UnobfuscatorCache.getInstance()
        val classLoader = clazz.classLoader
        if (classLoader != null) {
            val cacheKey = "getAllMapFields:" + clazz.name
            return cache.getMapField(classLoader, cacheKey) { buildAllMapFields(clazz) }
        }
        return buildAllMapFields(clazz)
    }

    @Throws(Exception::class)
    @JvmStatic
    private fun buildAllMapFields(clazz: Class<*>): HashMap<String, Field> {
        val methodString = try {
            clazz.getDeclaredMethod("toString")
        } catch (_: Exception) {
            return HashMap()
        }
        val methodData = bridge.getMethodData(methodString) ?: return HashMap()
        val usingFields = methodData.usingFields
        val usingStrings = methodData.usingStrings
        val result = HashMap<String, Field>()
        var idxFields = 0
        for (i in usingStrings.indices) {
            if (idxFields == usingFields.size) break
            val raw = usingStrings[i]
            val string = raw.trim()
            if (string.isEmpty()) continue
            val eq = string.lastIndexOf('=')
            if (eq < 0) continue
            var start = 0
            for (j in eq - 1 downTo 0) {
                val c = string[j]
                if (c == '\'' || c == ',' || c == ' ' || c == '(' || c == ')' || c == ':' || c == '{' || c == '}') {
                    start = j + 1
                    break
                }
            }
            if (start >= eq) continue
            val name = string.substring(start, eq)
            val field = usingFields[idxFields].field.getFieldInstance(clazz.classLoader!!)
            result[name] = field
            idxFields++
        }
        return result
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadMediaDataVideoConfigurationClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "MediaDataVideoConfiguration("
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadStatusStyleMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val method = bridge.findMethod {
                matcher {
                    addUsingNumber(8522)
                    returnType(Int::class.javaPrimitiveType!!)
                }
            }.singleOrNull() ?: throw NoSuchMethodException("StatusStyle method not found")
            method.getMethodInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadProcessImageQualityClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            val classDataList = bridge.findClass {
                matcher {
                    addUsingString("ProcessImageQuality(", StringMatchType.StartsWith)
                }
            }
            if (classDataList.isEmpty()) throw RuntimeException("ProcessImageQuality class not found")
            classDataList[0].getInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadGetProfilePhoto(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "ProfilePhotoManager/sendGetProfilePhoto"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadDialerProfilePictureLoader(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "DialerProfilePictureLoader/syncFetchProfilePhoto/onPhotoReceived"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadBottomBarConfigClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(classLoader, StringMatchType.Contains, "BottomBarConfig(")!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadOnCreatedMenuConversation(loader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(loader) {
            val conversationClass =
                findFirstClassUsingName(loader, StringMatchType.EndsWith, "Conversation")
            ReflectionUtils.findMethodUsingFilter(conversationClass) { m -> m.parameterCount == 1 && m.parameterTypes[0] == Menu::class.java }!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadFStatusKeyClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            bridge.findClass {
                matcher {
                    addUsingString("Key(id=")
                    addUsingString("senderJid")
                }
            }.first().getInstance(classLoader)
        }
    }

    @Throws(Exception::class)

    @JvmStatic
    fun loadFStatusClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(classLoader, StringMatchType.Contains, "FStatus state")!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadAntiRevokeFStatusMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val fStatusKeyClass = loadFStatusKeyClass(classLoader)
            // 2.27.x mengganti literal lama (revoke failed) dengan pesan lain
            // di kelas RevokeStatusManager yang sama.
            val clazz = findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "RevokeStatusManager/cannot resolve authenticated revoke poster"
            ) ?: findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "RevokeStatusOrphanResolver"
            ) ?: throw Exception("Revoke FStatus class not found")
            ReflectionUtils.findMethodUsingFilter(clazz) { method ->
                method.parameterCount > 0 && fStatusKeyClass.isAssignableFrom(method.parameterTypes[0])
            } ?: clazz!!.declaredMethods.firstOrNull { method ->
                // WhatsApp 2.26.43+ takes the key as a non-first parameter and returns an enum
                Enum::class.java.isAssignableFrom(method.returnType) &&
                    method.parameterTypes.count { fStatusKeyClass.isAssignableFrom(it) } >= 2
            } ?: throw Exception("Revoke FStatus method not found")
        }
    }

    @Throws(Exception::class)

    @JvmStatic
    fun loadGetStatusByKey(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "StatusStore/GET_STATUS_BY_KEY"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadFStatusToFMessage(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "mapFStatusToFMessageForForwarding"
            ) ?: bridge.findMethod {
                matcher {
                    addUsingString("mapFStatusToFMessageForForwarding", StringMatchType.Contains)
                }
            }.filter { it.isMethod }
                .map { it.getMethodInstance(classLoader) }
                .firstOrNull { !it.isSynthetic }
                ?: throw Exception("FStatusToFMessage method not found")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadStatusPlaybackReplyContainer(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val clazz = findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "replyContainer",
                "bottomSheet",
                "contentSheet"
            ) ?: return@getMethod null
            val clazzData = bridge.getClassData(clazz)
            val methodData = clazzData!!.findMethod {
                matcher {
                    addUsingString("replyContainer")
                }
            }
            if (methodData.isEmpty()) throw RuntimeException("StatusPlaybackReply method not found")
            methodData[0].getMethodInstance(classLoader)
        }
    }

    /**
     * Resolves the getter that returns the reply bar View inside the status playback
     * reply container holder. WhatsApp 2.26.43+ renamed the getter, so the literal
     * "A01" call is not reliable anymore.
     */
    @Throws(Exception::class)
    @JvmStatic
    fun loadStatusPlaybackReplyContainerViewMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val holderClass = loadStatusPlaybackReplyContainer(classLoader).returnType
            bridge.getClassData(holderClass.name)?.findMethod {
                matcher {
                    paramCount(0)
                    returnType(View::class.java)
                    usingStrings(
                        listOf("ViewStubHolder.getView()"),
                        StringMatchType.Contains
                    )
                }
            }?.firstOrNull()?.getMethodInstance(classLoader)?.let { return@getMethod it }

            holderClass.declaredMethods.firstOrNull {
                it.name == "A01" && it.parameterCount == 0 &&
                        View::class.java.isAssignableFrom(it.returnType)
            } ?: throw NoSuchMethodException("StatusPlaybackReplyContainer getView not found")
        }
    }

    @Throws(Exception::class)

    @JvmStatic
    fun loadProtocolTreeNodeClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "ProtocolTreeNode/getAttributeJid"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadKeyValueClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(classLoader, StringMatchType.Contains, "KeyValue{key=")!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadLockedAuthCheckMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "privacy_fingerprint_enabled",
                "app_lock_auth_needed"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadGetCurrentPageInHomeField(classLoader: ClassLoader): Field {
        return UnobfuscatorCache.getInstance().getField(classLoader) {
            val method = bridge.getMethodData(loadAddOptionSearchBarMethod(classLoader))
            for (uField in method!!.usingFields) {
                if (uField.field.declaredClassName == method.declaredClassName && uField.field.typeName == "int")
                    return@getField uField.field.getFieldInstance(classLoader)
            }
            throw NoSuchFieldException("CurrentPageInHome field not found")
        }
    }

    @Throws(Exception::class)

    @JvmStatic
    fun loadFMediaStatusClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "FStatusMedia/mediaDataV2"
            )!!
        }
    }

    @Throws(Exception::class)

    @JvmStatic
    fun loadWaContactNumberField(classLoader: ClassLoader): Field? {
        return UnobfuscatorCache.getInstance().getField(classLoader) {
            val waContact = loadWaContactClass(classLoader)
            val waContactData = bridge.getClassData(waContact)
                ?: throw NoSuchFieldException("WaContact class data not found")

            val methodData = waContactData.findMethod {
                matcher {
                    usingNumbers(-4, 0)
                    returnType(Long::class.javaPrimitiveType!!)
                }
            }.firstOrNull() ?: throw NoSuchFieldException("Number Method not found!")

            for (ufield in methodData.usingFields) {
                val field = ufield.field.getFieldInstance(classLoader)
                if (field.declaringClass == waContact && !field.type.isPrimitive) {
                    return@getField field
                }
            }
            null
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadSeenReceiptForStatus(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "StatusReceiptStore/insertOrUpdateSeenReceiptForStatus"
            )!!
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadOnConversationsListChangedMethod(classLoader: ClassLoader): Method? {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            findFirstMethodUsingStringsFilter(
                classLoader,
                "com.whatsapp.conversationslist",
                StringMatchType.Contains,
                "onConversationsListChanged"
            )
        }
    }

    fun loadMultiSelectionLimitInfoClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            bridge.findClass {
                matcher {
                    usingStrings("MultiSelectionLimitInfo")
                }
            }.single().getInstance(classLoader)
        }
    }


    fun loadOndispatchMessage(classLoader: ClassLoader): Array<Method> {
        return UnobfuscatorCache.getInstance().getMethods(classLoader) {
            val result = bridge.findMethod {
                matcher {
                    usingNumbers(419)
                    paramCount(1, 3)
                }
            }.filter { !it.paramTypeNames.isEmpty() && it.paramTypeNames[0].contains("Message") }
                .map { it.getMethodInstance(classLoader) }.toTypedArray()
            if (result.isEmpty()) return@getMethods null
            result
        }

    }

    fun loadLayoutClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            findFirstClassUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "BubbleRelativeLayout/ConversationRowText"
            )
                ?: throw RuntimeException("BubbleRelativeLayout class not found")
        }
    }


    fun loadTextStatusDataClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            val textDataList = bridge.findClass {
                matcher {
                    usingStrings("TextData;")
                }
            }
            if (textDataList.isEmpty()) {
                findFirstClassUsingName(classLoader, StringMatchType.EndsWith, "TextData")
            } else {
                textDataList[0].getInstance(classLoader)
            }

        }
    }

    fun loadTextStatusComposerOnCreate(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val clazz = findFirstClassUsingName(
                classLoader,
                StringMatchType.EndsWith,
                "TextStatusComposerFragment"
            )
            ReflectionUtils.findMethodUsingFilter(clazz) { method ->
                method.parameterCount == 2 && (
                        (method.parameterTypes[0] === View::class.java &&
                                method.parameterTypes[1] === Bundle::class.java) ||
                                (method.parameterTypes[0] === Bundle::class.java &&
                                        method.parameterTypes[1] === View::class.java))
            }
        }
    }

    fun loadTextStatusData(classLoader: ClassLoader): Array<Method> {
        return UnobfuscatorCache.getInstance().getMethods(classLoader) {
            val textData = loadTextStatusDataClass(classLoader)
            bridge.findMethod {
                matcher {
                    addParamType(textData)
                }
            }.filter { it.isMethod }.map { it.getMethodInstance(classLoader) }.toTypedArray()
        }
    }

    fun loadTextStatusDataFStatus(classLoader: ClassLoader): Constructor<*> {
        return UnobfuscatorCache.getInstance().getConstructor(classLoader) {
            val textData = loadTextStatusDataClass(classLoader)
            bridge.findMethod {
                matcher {
                    paramTypes(textData.name, null, null, null, null, null, null)
                }
            }.single().getConstructorInstance(classLoader)
        }
    }

    fun loadStickerColoredOutline(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val candidates = bridge.findMethod {
                matcher {
                    paramCount(3, 6)
                    returnType(Bitmap::class.java)
                    usingNumbers(0.70710678118)
                }
            }
            val matched = candidates.firstOrNull { data ->
                val types = data.paramTypeNames
                types.size in 3..6 &&
                    types.firstOrNull() == Bitmap::class.java.name &&
                    types.getOrNull(1) == ColorFilter::class.java.name &&
                    types.lastOrNull() == "float"
            }
            val target = matched ?: bridge.findMethod {
                matcher {
                    paramTypes(
                        Bitmap::class.java,
                        ColorFilter::class.java,
                        Float::class.javaPrimitiveType
                    )
                    returnType(Bitmap::class.java)
                }
            }.firstOrNull()
            (target ?: throw Exception("StickerColoredOutline method not found"))
                .getMethodInstance(classLoader)
        }
    }

    fun loadDrawSpanMethods(classLoader: ClassLoader): Array<Method> {
        return UnobfuscatorCache.getInstance().getMethods(classLoader) {
            findSpanMethods(classLoader, "draw", 9)
        }
    }

    fun loadGetSizeSpanMethods(classLoader: ClassLoader): Array<Method> {
        return UnobfuscatorCache.getInstance().getMethods(classLoader) {
            findSpanMethods(classLoader, "getSize", 5)
        }
    }

    private fun findSpanMethods(
        classLoader: ClassLoader,
        name: String,
        paramCount: Int
    ): Array<Method> {
        val visited = linkedSetOf<String>()
        val methods = linkedSetOf<Method>()
        var frontier = listOf(
            "android.text.style.ImageSpan",
            "android.text.style.ReplacementSpan"
        )
        while (frontier.isNotEmpty()) {
            val next = mutableListOf<String>()
            for (parent in frontier) {
                bridge.findClass {
                    matcher { superClass(parent) }
                }.forEach { clazz ->
                    if (!visited.add(clazz.name)) return@forEach
                    next.add(clazz.name)
                    clazz.methods
                        .filter {
                            it.isMethod && it.methodName == name && it.paramTypes.size == paramCount
                        }
                        .forEach { methods.add(it.getMethodInstance(classLoader)) }
                }
            }
            frontier = next
        }
        return methods.toTypedArray()
    }

    fun loadProfilePhotoProtocolHelperClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            bridge.findClass {
                matcher {
                    usingStrings("ProfilePhotoManager/sendGetSubProfilePhoto")
                }
            }.single().getInstance(classLoader)
        }
    }

    /**
     * Getter status "sudah dibaca" pada kelas pesan.
     *
     * WhatsApp meng-obfuscate nama method (mis. `A0X`), jadi pencarian berdasarkan nama
     * seperti `isRead` selalu gagal. Di sini getter dicari dari bytecode: method yang
     * hanya membaca satu field boolean milik kelas pesan lalu me-return-nya.
     *
     * @param readFlagFieldName nama field penanda baca bila sudah diketahui dari versi
     *   yang sedang didukung (mis. `A17` pada 2.26.45.xx). Boleh null.
     */
    @Throws(Exception::class)
    @JvmStatic
    fun loadMessageReadGetter(classLoader: ClassLoader, readFlagFieldName: String?): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val fMessage = loadFMessageClass(classLoader)
            val boolTypeName = Boolean::class.javaPrimitiveType?.name

            val classData = bridge.getClassData(fMessage)
                ?: throw Exception("Message class data not found: ${fMessage.name}")

            // Nama asli masih dipakai bila WhatsApp tidak meng-obfuscate getter ini.
            for (methodData in classData.methods) {
                if (!methodData.isMethod) continue
                if (methodData.paramTypeNames.isNotEmpty()) continue
                if (methodData.returnTypeName != boolTypeName) continue
                if (!methodData.name.contains("isRead", ignoreCase = true)) continue
                val method = methodData.getMethodInstance(classLoader)
                if (!Modifier.isStatic(method.modifiers)) return@getMethod method
            }

            // Field boolean penanda baca: yang namanya sudah diketahui lebih dulu,
            // kalau tidak ada ambil field boolean mana pun lalu periksa pembacanya.
            val boolFields = classData.fields.filter {
                it.typeName == boolTypeName && it.declaredClassName == fMessage.name
            }
            val orderedFields = boolFields.sortedByDescending {
                if (readFlagFieldName != null && it.fieldName == readFlagFieldName) 1 else 0
            }

            for (fieldData in orderedFields) {
                // `readers` berisi method yang membaca field ini — persis yang dicari.
                for (reader in fieldData.readers) {
                    if (!reader.isMethod) continue
                    if (reader.declaredClassName != fMessage.name) continue
                    if (reader.paramTypeNames.isNotEmpty()) continue
                    if (reader.returnTypeName != boolTypeName) continue
                    val method = reader.getMethodInstance(classLoader)
                    if (!Modifier.isStatic(method.modifiers)) return@getMethod method
                }
            }

            throw Exception("Message read getter not found on ${fMessage.name}")
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadPopupWindowMessageClass(classLoader: ClassLoader): Class<*> {
        return UnobfuscatorCache.getInstance().getClass(classLoader) {
            bridge.findClass {
                matcher {
                    usingStrings("MessageSelectionDropDownRecyclerView")
                    superClass = PopupWindow::class.java.name
                }
            }.single().getInstance(classLoader)
        }
    }

    @Throws(Exception::class)
    @JvmStatic
    fun loadComposerInputFieldMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val clazz = classLoader.loadClass("com.whatsapp.conversation.ConversationFragment")
            ReflectionUtils.findMethodUsingFilter(clazz) { m ->
                m.parameterCount == 2 &&
                        m.parameterTypes[0] == android.os.Bundle::class.java &&
                        m.parameterTypes[1] == android.view.View::class.java
            }
        }
    }

    fun loadSwipeUpInGroupMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val id = UnobfuscatorCache.getInstance().getOfuscateIDString("Keep holding to talk")
            bridge.findMethod {
                matcher {
                    usingNumbers(id)
                }
            }.single().getMethodInstance(classLoader)
        }
    }

    private class BridgeRouter {

        private fun <T> execute(callable: DexKitManager.BridgeCallable<T>): T {
            return try {
                withDexKitBridge(callable)
            } catch (e: RuntimeException) {
                throw e
            } catch (e: Exception) {
                throw RuntimeException(e)
            }
        }

        fun findMethod(query: FindMethod.() -> Unit): MethodDataList =
            execute { it.findMethod(query) }

        fun findClass(query: FindClass.() -> Unit): ClassDataList =
            execute { it.findClass(query) }

        fun getClassData(clazz: Class<*>): ClassData? = execute { it.getClassData(clazz) }

        fun getClassData(className: String): ClassData? = execute { it.getClassData(className) }

        fun getMethodData(method: Method): MethodData? = execute { it.getMethodData(method) }

        fun getMethodData(constructor: Constructor<*>): MethodData? =
            execute { it.getMethodData(constructor) }

        fun getMethodData(methodDescriptor: String): MethodData? =
            execute { it.getMethodData(methodDescriptor) }
    }
}
