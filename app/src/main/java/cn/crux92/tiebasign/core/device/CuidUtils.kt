package cn.crux92.tiebasign.core.device

import cn.crux92.tiebasign.core.helios.Base32
import cn.crux92.tiebasign.core.helios.Hasher

/** 等价于原项目 `CuidUtils`：`{cuid}|V{Base32(Hasher(cuid))}` */
object CuidUtils {

    @Volatile
    private var cached: String? = null

    fun getNewCuid(): String {
        cached?.let { return it }
        val cuid = UIDUtil.cUID
        val encode = Base32.encode(Hasher.hash(cuid.toByteArray()))
        return "$cuid|V$encode".also { cached = it }
    }
}
