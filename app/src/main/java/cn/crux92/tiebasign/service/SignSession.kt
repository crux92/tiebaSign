package cn.crux92.tiebasign.service

import android.content.Context
import cn.crux92.tiebasign.core.net.NetModule
import cn.crux92.tiebasign.data.SignRepository
import kotlinx.coroutines.runBlocking

/**
 * [NetModule.SessionProvider] 的实现。
 *
 * 网络层在每次请求时同步读取这些字段，所以这里全部走内存缓存 + `runBlocking` 回源，
 * 与调用方所在的协程上下文保持一致。
 */
class SignSession(
    private val repository: SignRepository,
    @Suppress("unused") private val context: Context,
) : NetModule.SessionProvider {

    @Volatile
    private var cached: Snapshot? = null

    private data class Snapshot(
        val bduss: String?,
        val sToken: String?,
        val uid: String?,
        val clientId: String?,
        val sampleId: String?,
        val baiduId: String?,
    )

    /** 登录/切号后调用，强制下次请求重新读取 */
    fun invalidate() {
        cached = null
    }

    private fun snapshot(): Snapshot {
        cached?.let { return it }
        val account = runBlocking {
            runCatching { repository.currentAccount() }.getOrNull()
        }
        val snap = Snapshot(
            bduss = account?.bduss?.takeIf { it.isNotBlank() },
            sToken = account?.sToken?.takeIf { it.isNotBlank() },
            uid = account?.uid?.takeIf { it.isNotBlank() },
            clientId = ClientIds.clientId,
            sampleId = ClientIds.sampleId,
            baiduId = ClientIds.baiduId,
        )
        cached = snap
        return snap
    }

    override val bduss: String? get() = snapshot().bduss
    override val sToken: String? get() = snapshot().sToken
    override val uid: String? get() = snapshot().uid
    override val clientId: String? get() = ClientIds.clientId
    override val sampleId: String? get() = ClientIds.sampleId
    override val baiduId: String? get() = ClientIds.baiduId

    override val isLoggedIn: Boolean
        get() = !snapshot().bduss.isNullOrBlank() && !snapshot().sToken.isNullOrBlank()
}
