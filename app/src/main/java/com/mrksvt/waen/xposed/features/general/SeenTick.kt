package com.mrksvt.waen.xposed.features.general

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.Pair
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import com.mrksvt.waen.R
import com.mrksvt.waen.xposed.core.Feature
import com.mrksvt.waen.xposed.core.WppCore
import com.mrksvt.waen.xposed.core.components.FMessageWpp
import com.mrksvt.waen.xposed.core.components.StatusItemWpp
import com.mrksvt.waen.xposed.core.db.MessageHistoryStore
import com.mrksvt.waen.xposed.core.devkit.Unobfuscator
import com.mrksvt.waen.xposed.features.listeners.MenuStatusListener
import com.mrksvt.waen.xposed.utils.DebugUtils
import com.mrksvt.waen.xposed.utils.DesignUtils
import com.mrksvt.waen.xposed.utils.ReflectionUtils
import com.mrksvt.waen.xposed.utils.Utils
import com.mrksvt.waen.xposed.utils.WaeCoroutineExceptionHandler
import de.robv.android.xposed.XC_MethodHook
import android.content.SharedPreferences 
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.luckypray.dexkit.query.enums.StringMatchType
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

class SeenTick(
    loader: ClassLoader,
    preferences:SharedPreferences
) : Feature(loader, preferences) {

    private val messageMap = ConcurrentHashMap<String, WeakReference<ImageView>>()
    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob() + WaeCoroutineExceptionHandler)

    @Volatile
    private var lastSeenStatusId: String? = null

    @Volatile
    private var shownStatus: StatusItemWpp? = null

    companion object {
        private var mWaJobManager: Any? = null
        private var mSendReadClass: Class<*>? = null
        private var waJobManagerMethod: Method? = null

        private const val MAX_BLUE_TICK_SEND_MESSAGES = 50
        private const val STATUS_PLAYBACK_ACTIVITY = "StatusPlaybackActivity"

        private var cachedSeenDrawable: Drawable? = null
        private var cachedUnseenDrawable: Drawable? = null

        private var sendJobConstructor: Constructor<*>? = null
        private var sendJobParamTypes: Array<Class<*>>? = null
        private var sendJobJidIndexes: List<Pair<Int, Class<*>>>? = null
        private var sendJobMessageIdIndex: Int = -1
        private var sendJobDeviceJidIndex: Int = -1
        private var sendJobRecipientIndex: Int = -1

        private var sendPlayedClass: Class<*>? = null
        private var sendPlayedConstructor: Constructor<*>? = null
        private var participantInfoConstructor: Constructor<*>? = null

        fun setSeenButton(buttonImage: ImageView, isSeen: Boolean) {
            if (isSeen && cachedSeenDrawable != null) {
                buttonImage.setImageDrawable(cachedSeenDrawable)
                buttonImage.postInvalidate()
                return
            } else if (!isSeen && cachedUnseenDrawable != null) {
                buttonImage.setImageDrawable(cachedUnseenDrawable)
                buttonImage.postInvalidate()
                return
            }

            val originalDrawable = DesignUtils.getDrawableByName("ic_notif_mark_read")
            if (originalDrawable == null) {
                buttonImage.setImageResource(Utils.getID("ic_notif_mark_read", "drawable"))
                if (isSeen) buttonImage.setColorFilter(Color.CYAN, PorterDuff.Mode.SRC_ATOP)
                else buttonImage.clearColorFilter()
                return
            }

            val clonedDrawable: Drawable = if (originalDrawable is BitmapDrawable) {
                val bitmap = originalDrawable.bitmap
                val config = bitmap.config ?: Bitmap.Config.ARGB_8888
                val clonedBitmap = try {
                    bitmap.copy(config, true)
                } catch (_: Exception) {
                    val fallbackBitmap =
                        createBitmap(bitmap.width, bitmap.height)
                    try {
                        val canvas = Canvas(fallbackBitmap)
                        canvas.drawBitmap(bitmap, 0f, 0f, null)
                    } catch (_: Exception) {
                    }
                    fallbackBitmap
                }
                clonedBitmap.toDrawable(buttonImage.resources)
            } else {
                originalDrawable.constantState?.newDrawable()?.mutate() ?: originalDrawable.mutate()
            }

            if (isSeen) {
                @Suppress("DEPRECATION")
                clonedDrawable.setColorFilter(Color.CYAN, PorterDuff.Mode.SRC_ATOP)
                cachedSeenDrawable = clonedDrawable
            } else {
                clonedDrawable.clearColorFilter()
                cachedUnseenDrawable = clonedDrawable
            }

            buttonImage.setImageDrawable(clonedDrawable)
            buttonImage.postInvalidate()
        }
    }

    private fun registerMessageView(messageId: String?, view: ImageView?) {
        if (messageId == null || view == null) return
        messageMap[messageId] = WeakReference(view)
    }

    private fun getRegisteredView(messageId: String?): ImageView? {
        return messageMap[messageId]?.get()
    }

    override fun doHook() {
        waJobManagerMethod = Unobfuscator.loadBlueOnReplayWaJobManagerMethod(classLoader)
        mSendReadClass = Unobfuscator.findFirstClassUsingName(
            classLoader,
            StringMatchType.EndsWith,
            "SendReadReceiptJob"
        )

        try {
            mSendReadClass?.let { cls ->
                sendJobConstructor = cls.constructors.firstOrNull()
                sendJobConstructor?.let { constr ->
                    val paramTypes = constr.parameterTypes
                    sendJobParamTypes = paramTypes

                    // Slot JID di constructor (urutan WA 2.26.4x):
                    //   (0) chat jid, (1) participant, (2) recipient, (3) DeviceJid,
                    //   (4) peripheralDeviceOrigin, (5) receiptClass, (6) String[] messageIds, ...
                    // DeviceJid TURUN dari Jid, jadi harus dikeluarkan dulu supaya indeks
                    // participant/recipient tidak bergeser.
                    val deviceJidType = try {
                        Unobfuscator.findFirstClassUsingName(
                            classLoader,
                            StringMatchType.EndsWith,
                            "jid.DeviceJid"
                        )
                    } catch (_: Throwable) {
                        null
                    }
                    sendJobDeviceJidIndex = paramTypes.indexOfFirst { t ->
                        deviceJidType != null && deviceJidType.isAssignableFrom(t)
                    }
                    sendJobJidIndexes = paramTypes.indices
                        .filter { i ->
                            FMessageWpp.UserJid.TYPE_JID.isAssignableFrom(paramTypes[i]) &&
                                deviceJidType?.isAssignableFrom(paramTypes[i]) != true
                        }
                        .map { i -> Pair(i, paramTypes[i]) }

                    // Slot ke-3 (indeks 2) = recipient. WA mengisi ini null di semua call site
                    // miliknya, jadi hanya dipakai untuk diagnostik/verifikasi layout.
                    sendJobRecipientIndex =
                        sendJobJidIndexes?.getOrNull(2)?.first ?: -1

                    sendJobMessageIdIndex = ReflectionUtils.findIndexOfType(
                        paramTypes as Array<Any?>,
                        Array<String>::class.java
                    )

                    logDebug(
                        "SendReadReceiptJob layout: params=" +
                            (paramTypes.indices).joinToString(",") { i -> paramTypes[i].name } +
                            " jidIdx=" + sendJobJidIndexes?.map { it.first } +
                            " recipientIdx=" + sendJobRecipientIndex +
                            " devIdx=" + sendJobDeviceJidIndex +
                            " msgIdIdx=" + sendJobMessageIdIndex
                    )
                }
            }

            sendPlayedClass = Unobfuscator.findFirstClassUsingName(
                classLoader,
                StringMatchType.Contains,
                "SendPlayedReceiptJob"
            )
            sendPlayedClass?.let { cls ->
                sendPlayedConstructor = cls.declaredConstructors.firstOrNull()
                val classParticipantInfo = sendPlayedConstructor?.parameterTypes?.firstOrNull()
                participantInfoConstructor =
                    classParticipantInfo?.declaredConstructors?.firstOrNull()
            }
        } catch (e: Exception) {
            logDebug("Error caching reflection: ${e.message}")
        }

        XposedBridge.hookAllConstructors(
            waJobManagerMethod?.declaringClass,
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    mWaJobManager = param.thisObject
                }
            })

        try {
            hookOnSendMessages()
        } catch (e: Exception) {
            logDebug("Error registering blue-on-reply hook: ${e.message}")
        }

        val ticktype = prefs.getString("seentick", "0")?.toIntOrNull() ?: 0
        val effectiveTicktype = if (ticktype == 0 && prefs.getBoolean("blueonreply", false)) 1 else ticktype
        if (effectiveTicktype == 0) return

        hookConversationScreen(effectiveTicktype)
        hookViewOnceScreen(effectiveTicktype)
        hookStatusScreen(effectiveTicktype)
    }


    private fun hookStatusScreen(ticktype: Int) {
        val viewButtonMethod = Unobfuscator.loadBlueOnReplayViewButtonMethod(classLoader)
        var viewStatusField: Field? = null
        val ifaceKeyStatusItemClass =
            Unobfuscator.loadUnknownStatusPlaybackMethod(classLoader).parameterTypes.first()
        val replyContainerMethod = Unobfuscator.loadStatusPlaybackReplyContainer(classLoader)

        if (ticktype == 1) {
            XposedBridge.hookMethod(viewButtonMethod, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!prefs.getBoolean("hidestatusview", false)) return

                    if (viewStatusField == null) {
                        viewStatusField =
                            ReflectionUtils.findFieldUsingFilter(param.thisObject.javaClass) { f ->
                                f.type == ifaceKeyStatusItemClass
                            }
                    }
                    val ifaceStatusItem = viewStatusField.get(param.thisObject)
                    val fstatus = StatusItemWpp.from(ifaceStatusItem)

                    if (fstatus == null) {
                        log("FMessage is null")
                        return
                    }

                    if (fstatus.isFromMe) return

                    val fieldViewContainer =
                        ReflectionUtils.findFieldUsingFilter(param.thisObject.javaClass) {
                            replyContainerMethod.declaringClass.isAssignableFrom(it.type)
                        }
                    val replyContainer =
                        replyContainerMethod.invoke(fieldViewContainer.get(param.thisObject))
                    val replyView = XposedHelpers.callMethod(replyContainer, "A01") as View
                    val contentView =
                        replyView.findViewById<LinearLayout>(
                            Utils.getID(
                                "reply_bar_tappable",
                                "id"
                            )
                        )

                    val replyBarBackground =
                        replyView.findViewById<View>(Utils.getID("reply_bar_background", "id"))

                    val buttonImage = ImageView(replyView.context)

                    val iconSize = Utils.dipToPixels(32f)

                    buttonImage.setImageResource(Utils.getID("ic_notif_mark_read", "drawable"))

                    val containerButton = FrameLayout(replyView.context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(DesignUtils.getBackgroundColorFromMap("#ff20272b"))
                        }
                    }

                    containerButton.addView(
                        buttonImage,
                        FrameLayout.LayoutParams(iconSize, iconSize).apply {
                            gravity = Gravity.CENTER
                        }
                    )

                    replyBarBackground.post {
                        val containerSize = replyBarBackground.height

                        containerButton.layoutParams = FrameLayout.LayoutParams(
                            containerSize,
                            containerSize,
                        ).apply {
                            setMargins(0, 0, Utils.dipToPixels(5f), 0)
                        }

                        val position = contentView.indexOfChild(replyBarBackground)
                        contentView.addView(containerButton, position + 1)
                    }

                    registerMessageView(fstatus.messageID, buttonImage)

                    buttonImage.setOnClickListener {
                        scope.launch {
                            Utils.showToast(
                                replyView.context.getString(R.string.sending_read_blue_tick),
                                Toast.LENGTH_SHORT
                            )
                            sendBlueTickStatus(
                                listOf(fstatus)
                            )
                            withContext(Dispatchers.Main) {
                                setSeenButton(buttonImage, true)
                            }
                        }
                    }

                    scope.launch(Dispatchers.IO) {
                        val item = MessageHistoryStore.getInstance().getHideSeenMessage(
                            "status@broadcast",
                            "status@broadcast",
                            fstatus.messageID,
                            MessageHistoryStore.ReceiptType.READ
                        )
                        withContext(Dispatchers.Main) {
                            setSeenButton(buttonImage, item?.viewed ?: false)
                        }
                    }

                }
            })
        } else {
            MenuStatusListener.menuStatuses.add(object :
                MenuStatusListener.OnMenuItemStatusListener() {

                override fun addMenu(
                    menu: Menu,
                    statusData: MenuStatusListener.StatusData,
                ): MenuItem? {
                    if (menu.findItem(R.string.send_blue_tick) != null) return null
                    if (statusData.currentItem.isFromMe) return null
                    return menu.add(0, R.string.send_blue_tick, 0, R.string.send_blue_tick)
                }

                override fun onClick(
                    item: MenuItem,
                    statusData: MenuStatusListener.StatusData
                ) {
                    sendBlueTickStatus(listOf(statusData.currentItem))
                    Utils.showToast(
                        Utils.getString(R.string.sending_read_blue_tick),
                        Toast.LENGTH_SHORT
                    )
                }
            })
        }
    }

    private fun hookConversationScreen(ticktype: Int) {
        val onCreateMenuConversationMethod = Unobfuscator.loadOnCreatedMenuConversation(classLoader)


        XposedBridge.hookMethod(onCreateMenuConversationMethod, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val menu = param.args[0] as Menu
                val menuItem = menu.add(0, 0, 0, R.string.send_blue_tick)
                if (ticktype == 1) menuItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menuItem.setIcon(Utils.getID("ic_notif_mark_read", "drawable"))
                menuItem.setOnMenuItemClickListener {
                    val currentUserJid = WppCore.getCurrentUserJid()
                    currentUserJid?.let { jid -> sendBlueTick(jid) }
                    Utils.showToast(
                        Utils.getString(R.string.sending_read_blue_tick),
                        Toast.LENGTH_SHORT
                    )
                    true
                }
            }
        })

        MenuStatusListener.menuStatuses.add(object : MenuStatusListener.OnMenuItemStatusListener() {
            override fun addMenu(
                menu: Menu,
                statusData: MenuStatusListener.StatusData
            ): MenuItem? {
                if (menu.findItem(R.string.read_all_mark_as_read) != null) return null
                if (statusData.currentItem.isFromMe) return null
                return menu.add(
                    0,
                    R.string.read_all_mark_as_read,
                    0,
                    R.string.read_all_mark_as_read
                )
            }

            override fun onClick(
                item: MenuItem,
                statusData: MenuStatusListener.StatusData
            ) {
                val listStatus = statusData.getCurrentItemList()
                listStatus.forEach { fStatus ->
                    val view = getRegisteredView(fStatus.messageID)
                    view?.post {
                        setSeenButton(view, true)
                    }
                }
                sendBlueTickStatus(listStatus)
                Utils.showToast(
                    Utils.getString(R.string.sending_read_blue_tick),
                    Toast.LENGTH_SHORT
                )
            }
        })
    }

    private fun hookViewOnceScreen(ticktype: Int) {
        val menuMethod = Unobfuscator.loadViewOnceDownloadMenuMethod(classLoader)

        XposedBridge.hookMethod(menuMethod, object : XC_MethodHook() {
            @SuppressLint("DiscouragedApi")
            override fun afterHookedMethod(param: MethodHookParam) {
                val fmessageObj = ReflectionUtils.getArg(param.args, FMessageWpp.TYPE, 0) ?: return
                val fMessage = FMessageWpp(fmessageObj)
                if (!fMessage.isViewOnce) return

                val menu = ReflectionUtils.getArg(param.args, Menu::class.java, 0)
                if (menu == null) {
                    logDebug("Menu is null")
                    return
                }

                val item = menu.add(0, 0, 0, R.string.send_blue_tick)
                    .setIcon(Utils.getID("ic_notif_mark_read", "drawable"))
                if (ticktype == 1) item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)

                item.setOnMenuItemClickListener {
                    val userJid = fMessage.key.remoteJid
                    val messageID = fMessage.key.messageID
                    MessageHistoryStore.getInstance().updateViewedMessage(
                        userJid.phoneRawString,
                        userJid.userRawString,
                        messageID,
                        MessageHistoryStore.ReceiptType.PLAYED,
                        true
                    )
                    MessageHistoryStore.getInstance().updateViewedMessage(
                        userJid.phoneRawString,
                        userJid.userRawString,
                        messageID,
                        MessageHistoryStore.ReceiptType.READ,
                        true
                    )
                    sendBlueTickMedia(fMessage)
                    Utils.showToast(
                        Utils.getString(R.string.sending_read_blue_tick),
                        Toast.LENGTH_SHORT
                    )
                    true
                }
            }
        })

        XposedHelpers.findAndHookMethod(
            WppCore.viewOnceViewerActivityClass,
            "onCreateOptionsMenu",
            Menu::class.java,
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val menu = param.args[0] as Menu
                    val item = menu.add(0, 0, 0, R.string.send_blue_tick)
                        .setIcon(Utils.getID("ic_notif_mark_read", "drawable"))
                    if (ticktype == 1) item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)

                    item.setOnMenuItemClickListener {
                        scope.launch(Dispatchers.IO) {
                            val keyClass = FMessageWpp.Key.TYPE
                            val fieldType =
                                ReflectionUtils.getFieldByType(param.thisObject.javaClass, keyClass)
                            val keyMessage =
                                ReflectionUtils.getObjectField(fieldType, param.thisObject)
                            val fMessage = FMessageWpp.Key(keyMessage).fMessage ?: return@launch
                            val rawJid = fMessage.key.remoteJid.phoneRawString
                            val rawUserJid = fMessage.key.remoteJid.userRawString
                            val messageID = fMessage.key.messageID

                            MessageHistoryStore.getInstance().updateViewedMessage(
                                rawJid,
                                rawUserJid,
                                messageID,
                                MessageHistoryStore.ReceiptType.PLAYED,
                                true
                            )
                            MessageHistoryStore.getInstance().updateViewedMessage(
                                rawJid,
                                rawUserJid,
                                messageID,
                                MessageHistoryStore.ReceiptType.READ,
                                true
                            )
                            sendBlueTickMedia(fMessage)
                            Utils.showToast(
                                Utils.getString(R.string.sending_read_blue_tick),
                                Toast.LENGTH_SHORT
                            )
                        }
                        true
                    }
                }
            }
        )
    }

    private fun hookShownStatus() {
        val method = runCatching {
            Unobfuscator.loadUnknownStatusPlaybackMethod(classLoader)
        }.getOrNull() ?: run {
            logDebug("Shown status hook unavailable")
            return
        }
        XposedBridge.hookMethod(method, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val item = param.args.getOrNull(0) ?: return
                StatusItemWpp.from(item)?.let { shownStatus = it }
            }
        })
    }

    private fun markShownStatusSeen(target: FMessageWpp.UserJid?) {
        val status = shownStatus ?: return
        if (WppCore.getCurrentActivity()?.javaClass?.simpleName != STATUS_PLAYBACK_ACTIVITY) return
        if (status.isFromMe) return
        val sender = status.senderJid ?: return
        if (target != null && target != sender) return
        if (lastSeenStatusId == status.messageID) return
        lastSeenStatusId = status.messageID

        getRegisteredView(status.messageID)?.let { view ->
            view.post { setSeenButton(view, true) }
        }
        sendBlueTickStatus(listOf(status))
    }

    private fun hookOnSendMessages() {
        hookShownStatus()

        var messageJobMethod = Unobfuscator.loadBlueOnReplayMessageJobMethod(classLoader)
        if (messageJobMethod.parameterCount != 0) {
            val onRunMethod = Unobfuscator.findAllMethodUsingStrings(
                classLoader,
                StringMatchType.Contains,
                "SendE2EMessageJob/onRun"
            ).firstOrNull { it.parameterCount == 0 }
            if (onRunMethod != null) {
                logDebug("BlueOnReply fallback: primary method has ${messageJobMethod.parameterCount} params, using onRun ${Unobfuscator.getMethodDescriptor(onRunMethod)}")
                messageJobMethod = onRunMethod
            }
        }
        // messageSendClass harus kelas yang benar-benar mendeklarasikan method hook.
        // "Contains" bisa nyangkut ke nested class (mis. SendE2EMessageJob$ServerErrorRetryException),
        // sehingga cast di beforeHookedMethod selalu gagal dan sendBlueTick tidak pernah jalan.
        val messageSendClass = messageJobMethod.declaringClass
        logDebug("BlueOnReply: declaringClass=${messageSendClass.name}")
        val blueOnReplayEnabled = prefs.getBoolean("blueonreply", false)

        logDebug("BlueOnReply hook registered (enabled=$blueOnReplayEnabled) method=${Unobfuscator.getMethodDescriptor(messageJobMethod)} class=${messageSendClass?.name}")

        XposedBridge.hookMethod(messageJobMethod, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!blueOnReplayEnabled) {
                    return
                }
                try {
                    val obj = messageSendClass?.cast(param.thisObject) ?: return
                    val rawJid = XposedHelpers.getObjectField(obj, "jid") as String
                    val userJid = FMessageWpp.UserJid(rawJid)
                    logDebug("BlueOnReply hook triggered jid=$rawJid isStatus=${userJid.isStatus} isGroup=${userJid.isGroup}")
                    if (userJid.isStatus) {
                        markShownStatusSeen(null)
                    } else {
                        markShownStatusSeen(userJid)
                        sendBlueTick(userJid)
                    }
                } catch (e: Exception) {
                    logDebug("BlueOnReply hook error: ${e.message}")
                }
            }
        })
    }

    private fun sendBlueTick(userJid: FMessageWpp.UserJid) {

        scope.launch {
            val phoneNumber = userJid.phoneNumber
            val userRaw = userJid.userRawString ?: ""
            if (phoneNumber == Utils.getMyNumber() || userRaw.contains("lid_me") || userRaw.contains("status_me")) return@launch

            val hiddenMessages = MessageHistoryStore.getInstance()
                .getHideSeenMessages(
                    userJid.phoneRawString,
                    userJid.userRawString,
                    MessageHistoryStore.ReceiptType.READ,
                    false
                )
                ?.distinctBy { it.message }
            if (hiddenMessages.isNullOrEmpty()) return@launch
            logDebug("BlueOnReply sendBlueTick jid=${userJid.phoneRawString} hidden=${hiddenMessages.size}")

            MessageHistoryStore.getInstance().updateViewedMessagesBatch(
                userJid.phoneRawString,
                userJid.userRawString,
                hiddenMessages.map { it.message },
                MessageHistoryStore.ReceiptType.READ,
                true
            )

            val messages = ArrayList<FMessageWpp>(MAX_BLUE_TICK_SEND_MESSAGES)
            hiddenMessages.takeLast(MAX_BLUE_TICK_SEND_MESSAGES).forEach { message ->
                message.fMessage?.let { messages.add(it) }
            }

            if (messages.isEmpty()) return@launch

            messages.forEach { m ->
                if (m.mediaType == 2) {
                    MessageHistoryStore.getInstance().updateViewedMessage(
                        userJid.phoneRawString,
                        userJid.userRawString,
                        m.key.messageID,
                        MessageHistoryStore.ReceiptType.PLAYED,
                        true
                    )
                    sendBlueTickMedia(m)
                }
            }

            sendBlueTickMsg(userJid, messages)
        }
    }

    private fun sendBlueTickMsg(userJid: FMessageWpp.UserJid, messages: ArrayList<FMessageWpp>) {

        if (messages.isEmpty()) return

        val constr = sendJobConstructor ?: return
        val jidIndexes = sendJobJidIndexes ?: return

        val paramTypes = sendJobParamTypes ?: return

        if (jidIndexes.size < 2 || sendJobMessageIdIndex == -1) return

        val isGroup = userJid.isGroup

        // SendReadReceiptJob(<jid chat>, <participant|null>, String[] messageIds).
        // Pesan di-batch per JID chat: satu job untuk semua pesan di chat yang sama,
        // dan setiap pesan tetap membawa messageId-nya sendiri di dalam array.
        val groupedMap = LinkedHashMap<FMessageWpp.UserJid, MutableList<FMessageWpp>>(4)
        val ungrouped = ArrayList<FMessageWpp>()

        for (message in messages) {
            if (!isGroup) {
                ungrouped.add(message)
                continue
            }
            // Group: reply harus menyebut pengirim aslinya sebagai participant.
            // message.userJid = pengirim, message.key.remoteJid = grup.
            val sender = message.userJid
            if (sender.isNull || sender.phoneRawString == null) {
                // Pengirim tidak bisa di-resolve (mis. row DB tanpa info sender),
                // jangan buang pesannya, kirim lewat jalur tanpa participant.
                ungrouped.add(message)
                continue
            }
            groupedMap.computeIfAbsent(sender) { ArrayList(4) }.add(message)
        }

        if (isGroup) {
            if (ungrouped.isNotEmpty()) {
                logDebug("BlueOnReply: ${ungrouped.size} pesan grup tanpa sender, dikirim tanpa participant")
            }
            // Participant wajib untuk chat grup. Tanpa participant, WA menolak/mengabaikan
            // receipt sehingga centang tetap 1.
            for ((sender, senderMessages) in groupedMap) {
                submitReadReceiptJob(constr, paramTypes, jidIndexes, userJid, sender, senderMessages)
            }
            if (groupedMap.isNotEmpty()) return
        }

        // Non-grup (dan fallback grup tanpa participant): satu job untuk seluruh chat.
        submitReadReceiptJob(
            constr,
            paramTypes,
            jidIndexes,
            userJid,
            null,
            if (ungrouped.isNotEmpty()) ungrouped else messages
        )
    }

    private fun submitReadReceiptJob(
        constr: Constructor<*>,
        paramTypes: Array<Class<*>>,
        jidIndexes: List<Pair<Int, Class<*>>>,
        chatJid: FMessageWpp.UserJid,
        participant: FMessageWpp.UserJid?,
        messages: List<FMessageWpp>
    ) {
        if (messages.isEmpty()) return

        try {
            // args dibuat baru per job: object array yang sama tidak boleh dipakai ulang
            // antar job karena nilainya saling menimpa.
            @Suppress("UNCHECKED_CAST")
            val args = ReflectionUtils.initArray(paramTypes)

            val chatJidValue = chatJid.phoneJid ?: chatJid.userJid
            if (chatJidValue == null) {
                logDebug("BlueOnReply: chat jid null, skip ${messages.size} pesan")
                return
            }
            // (0) chat jid
            args[jidIndexes[0].first] = chatJidValue

            // (1) participant: pengirim asli di grup, null untuk chat 1:1
            val participantValue = participant?.let { it.userJid ?: it.phoneJid }
            args[jidIndexes[1].first] = participantValue

            // (2) recipient: WA sendiri mengisi null di semua call site-nya, jadi dibiarkan
            // null. Yang wajib benar adalah slot 0 (chat) dan slot 1 (participant).

            // (3) DeviceJid opsional; biarkan null supaya WA resolve sendiri.
            args[sendJobMessageIdIndex] = Array(messages.size) { i -> messages[i].key.messageID }

            val sendJob = constr.newInstance(*args)
            XposedHelpers.setAdditionalInstanceField(sendJob, "blue_on_reply", true)
            logDebug(
                "Submitting SendReadReceiptJob for ${messages.size} msgs " +
                    "chat=${chatJid.phoneRawString} " +
                    "participant=${participant?.userRawString ?: participant?.phoneRawString} " +
                    "jidIdx=${jidIndexes.map { it.first }} recipientIdx=$sendJobRecipientIndex " +
                    "devIdx=$sendJobDeviceJidIndex idIdx=$sendJobMessageIdIndex"
            )
            val jobManagerMethod = waJobManagerMethod
            val jobManager = mWaJobManager
            if (jobManagerMethod == null || jobManager == null) {
                logDebug(
                    "BlueOnReply: WaJobManager belum siap " +
                        "(method=${jobManagerMethod != null} instance=${jobManager != null}), receipt tidak terkirim"
                )
                return
            }
            jobManagerMethod.invoke(jobManager, sendJob)
            logDebug("BlueOnReply: job terkirim ke WaJobManager")
        } catch (ex: Exception) {
            logDebug(ex)
        }
    }

    private fun sendBlueTickStatus(
        fstatus: List<StatusItemWpp>
    ) {

        if (fstatus.isEmpty()) return

        val currentJidTarget = fstatus.first().senderJid ?: return

        scope.launch {
            try {
                val size = fstatus.size

                val constr = sendJobConstructor ?: return@launch
                val jidIndexes = sendJobJidIndexes ?: return@launch

                val paramTypes = sendJobParamTypes ?: return@launch

                if (jidIndexes.size < 2 || sendJobMessageIdIndex == -1) return@launch

                val arrS = Array(size) { "" }
                val messageHistory = MessageHistoryStore.getInstance()

                for (i in 0 until size) {
                    val msgId = fstatus[i].messageID
                    arrS[i] = msgId
                    messageHistory.insertHideSeenMessage(
                        "status@broadcast",
                        "status@broadcast",
                        msgId,
                        MessageHistoryStore.ReceiptType.READ,
                        true
                    )
                }

                val userJidSender = WppCore.createUserJid("status@broadcast")

                @Suppress("UNCHECKED_CAST")
                val args = ReflectionUtils.initArray(paramTypes)

                args[jidIndexes[0].first] = userJidSender
                args[jidIndexes[1].first] = currentJidTarget.userJid
                args[sendJobMessageIdIndex] = arrS

                val sendJob2 = constr.newInstance(*args)
                XposedHelpers.setAdditionalInstanceField(sendJob2, "blue_on_reply", true)
                logDebug("Submitting SendReadReceiptJob for ${size} status msgs to $currentJidTarget")
                waJobManagerMethod?.invoke(mWaJobManager, sendJob2)
            } catch (e: Exception) {
                logDebug(e)
            }
        }

    }

    private fun sendBlueTickMedia(fMessage: FMessageWpp) {
        scope.launch {
            try {
                val userJid = fMessage.key.remoteJid
                val participant = if (userJid.isGroup) fMessage.userJid.userJid else null

                val sPlayedClass = sendPlayedClass ?: return@launch
                val pInfoConstructor = participantInfoConstructor ?: return@launch

                val rowsId = arrayOf(fMessage.rowId)
                val messageId = fMessage.key.messageID

                val participantInfo = pInfoConstructor.newInstance(
                    userJid.userJid,
                    participant,
                    rowsId,
                    arrayOf(messageId)
                )
                val sendJob = XposedHelpers.newInstance(sPlayedClass, participantInfo, false)

                waJobManagerMethod?.invoke(mWaJobManager, sendJob)
            } catch (e: Throwable) {
                logDebug(e)
            }
        }
    }

    override fun getPluginName(): String {
        return "Seen Tick"
    }
}
