package com.mrksvt.waen.xposed.core.components

import com.mrksvt.waen.xposed.utils.ReflectionUtils
import java.io.File
import java.lang.reflect.Field

class StatusItemWpp private constructor(
    val fStatus: FStatusWpp?,
    private val directFMessage: FMessageWpp?
) {
    val fMessage: FMessageWpp?
        get() = directFMessage ?: fStatus?.fMessage

    val isFromMe: Boolean
        get() = directFMessage?.key?.isFromMe ?: fStatus?.fStatusKey?.isFromMe ?: false

    val messageID: String
        get() = directFMessage?.key?.messageID ?: fStatus?.fStatusKey?.messageID ?: ""

    val senderJid: FMessageWpp.UserJid?
        get() = directFMessage?.userJid ?: fStatus?.fStatusKey?.senderJid

    val isMediaFile: Boolean
        get() = directFMessage?.isMediaFile ?: fStatus?.isMediaFile ?: false

    fun getMediaFile(): File? = directFMessage?.mediaFile ?: fStatus?.getMediaFile()

    companion object {
        private val fStatusFieldCache = mutableMapOf<Class<*>, Field?>()

        @JvmStatic
        fun from(obj: Any?): StatusItemWpp? {
            if (obj == null) return null
            // 2.26.49+ status playback list holds FStatus subclasses directly
            if (FStatusWpp.TYPE.isInstance(obj)) return StatusItemWpp(FStatusWpp(obj), null)
            if (FMessageWpp.TYPE.isInstance(obj)) return StatusItemWpp(null, FMessageWpp(obj))
            val fMsgField = ReflectionUtils.findFieldUsingFilterIfExists(obj.javaClass) { f ->
                FMessageWpp.TYPE.isAssignableFrom(f.type)
            }
            fMsgField?.get(obj)?.let { return StatusItemWpp(null, FMessageWpp(it)) }
            val fStatusField = fStatusFieldCache.getOrPut(obj.javaClass) {
                ReflectionUtils.findFieldUsingFilterIfExists(obj.javaClass) { f ->
                    FStatusWpp.TYPE.isAssignableFrom(f.type)
                }
            }
            fStatusField?.get(obj)?.let { return StatusItemWpp(FStatusWpp(it), null) }
            de.robv.android.xposed.XposedBridge.log(
                "[MenuStatus] from null cls=${obj.javaClass.name} fMsg=${fMsgField?.type?.name ?: "-"}(${fMsgField?.get(obj) != null}) fStatus=${fStatusField?.type?.name ?: "-"}(${fStatusField?.get(obj) != null})"
            )
            return null
        }
    }
}