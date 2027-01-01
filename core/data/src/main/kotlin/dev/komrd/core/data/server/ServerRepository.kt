package dev.komrd.core.data.server

import android.util.Log
import dev.komrd.core.common.error.CertificateInfo
import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.database.crypto.SecretCipher
import dev.komrd.core.database.dao.ServerAccountDao
import dev.komrd.core.database.dao.ServersDao
import dev.komrd.core.database.entity.ServerEntity
import dev.komrd.core.database.mapper.toDomain
import dev.komrd.core.database.mapper.toEntity
import dev.komrd.core.model.ConnectionResult
import dev.komrd.core.model.Server
import dev.komrd.core.model.hasSameAccountAs
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.ServerTrustStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.security.cert.X509Certificate
import java.util.UUID

@Suppress("TooManyFunctions")
interface ServerRepository {
    val servers: Flow<List<Server>>

    suspend fun byId(id: String): Server?

    suspend fun add(server: Server)

    suspend fun update(server: Server)

    suspend fun delete(id: String)

    suspend fun verifyConnection(server: Server): KomgaResult<ConnectionResult>

    suspend fun pinCertificate(
        serverId: String,
        certificate: CertificateInfo,
    ): KomgaResult<Unit>

    suspend fun pinCustomCa(
        serverId: String,
        certificates: List<X509Certificate>,
    ): KomgaResult<Unit>

    fun existingPinMismatch(
        serverId: String,
        newFingerprint: String,
    ): Boolean

    /** 証明書をピン留め済みか。 */
    fun hasPinnedCertificate(serverId: String): Boolean

    /** ピン留めを解除し、通常の証明書検証に戻す。 */
    suspend fun unpinCertificate(serverId: String)

    fun certificateInfoOf(error: KomgaError): CertificateInfo?
}

/** 利用者を確認できていないサーバについて、Komga上の利用者IDを調べて記録する。 */
fun interface ServerUserIdentifier {
    suspend fun identifyUsers()
}

/**
 * [ServerRepository]の標準実装。
 *
 * - [add]/[update]/[delete]でDB永続化と[KomgaClientFactory.invalidate]を連動させる。
 * - [verifyConnection]/[pinCertificate]/[pinCustomCa]で接続・ピン留め後に[invalidate]し、
 *   旧OkHttpにピン未反映が残らないようにする（計画リスク4）。
 */
@Suppress("LongParameterList", "TooManyFunctions")
class ServerRepositoryImpl(
    private val serversDao: ServersDao,
    private val accountDao: ServerAccountDao,
    private val cipher: SecretCipher,
    private val clientFactory: KomgaClientFactory,
    private val trustStore: ServerTrustStore,
    private val invalidateImageLoaders: (serverId: String) -> Unit = {},
    private val stopPrefetch: suspend (serverId: String) -> Unit = {},
    private val purgeCachedPages: suspend (serverId: String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : ServerRepository,
    ServerUserIdentifier {
    /** 利用者の判定と保存の間に、別の更新を挟まない。 */
    private val accountLock = Mutex()

    // 復号失敗(KeyPermanentlyInvalidatedException等)でFlow全体が終了しないよう、1件の復号失敗は
    override val servers: Flow<List<Server>> =
        serversDao
            .observeAll()
            .map { entities ->
                entities.mapNotNull { entity ->
                    runCatching { entity.toDomain(cipher) }
                        .getOrElse { error ->
                            Log.w(TAG, "Failed to decrypt server ${entity.id}, skipping.", error)
                            null
                        }
                }
            }.flowOn(Dispatchers.IO)

    override suspend fun byId(id: String): Server? = serversDao.findById(id)?.toDomain(cipher)

    override suspend fun add(server: Server) {
        serversDao.upsert(server.toEntity(cipher, createdAt = clock()))
    }

    override suspend fun update(server: Server) =
        accountLock.withLock {
            val existing =
                serversDao.findById(server.id)
                    ?: throw NoSuchElementException("Server ${server.id} not found")
            // 復号できない行は接続先を比べられないため、変わったものとして扱う。
            val previous = runCatching { existing.toDomain(cipher) }.getOrNull()
            val updated = server.toEntity(cipher, createdAt = existing.createdAt)
            val sameUser =
                if (previous?.hasSameAccountAs(server) == true) {
                    serversDao.upsert(updated.copy(accountKey = existing.accountKey, userId = existing.userId))
                    true
                } else {
                    stopPrefetch(server.id)
                    saveNewLogin(existing, previous, server, updated)
                }
            clientFactory.invalidate(server.id)
            invalidateImageLoaders(server.id)
            // 変更先に同じIDのBookがあると、変更前のページを表示してしまう。
            if (!sameUser) purgeCachedPages(server.id)
        }

    /**
     * 接続先や認証情報が変わったサーバを保存する。同じ利用者と確認できたらtrue。
     * 確認できなければ、しおりと未送信の進捗を変更前の利用者のものとして残し、変更後の利用者には見せない。
     */
    private suspend fun saveNewLogin(
        existing: ServerEntity,
        previous: Server?,
        server: Server,
        updated: ServerEntity,
    ): Boolean {
        val userId = userIdOf(server)
        val previousUserId = existing.userId ?: previous?.takeIf { userId != null }?.let { userIdOf(it) }
        if (userId != null && userId == previousUserId) {
            serversDao.upsert(updated.copy(accountKey = existing.accountKey, userId = userId))
            return true
        }
        accountDao.switchAccount(
            server = updated.copy(accountKey = UUID.randomUUID().toString(), userId = userId),
            previousKey = existing.accountKey,
            archiveKey =
                previousUserId?.let(::userArchiveKey)
                    ?: previous?.let(::loginArchiveKey)
                    ?: existing.accountKey,
            restoredKeys = listOfNotNull(loginArchiveKey(server), userId?.let(::userArchiveKey)),
        )
        return false
    }

    /** 接続できない環境で編集しても、保存を長く待たせない。 */
    private suspend fun userIdOf(server: Server): String? =
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(IDENTIFY_TIMEOUT_MS) { connect(server).userIdOrNull() }
        }

    private fun KomgaResult<ConnectionResult>.userIdOrNull(): String? {
        val authenticated = (this as? KomgaResult.Success)?.value as? ConnectionResult.Authenticated
        return authenticated?.userId
    }

    override suspend fun identifyUsers() {
        val unidentified = serversDao.observeAll().first().filter { it.userId == null }
        for (entity in unidentified) {
            val server = runCatching { entity.toDomain(cipher) }.getOrNull() ?: continue
            verifyConnection(server)
        }
    }

    /** [server]の利用者が分かったら記録し、その利用者のものとして残してあったデータを引き取る。 */
    private suspend fun recordUser(
        server: Server,
        userId: String,
    ) = accountLock.withLock {
        val entity = serversDao.findById(server.id) ?: return@withLock
        val saved = runCatching { entity.toDomain(cipher) }.getOrNull()
        if (entity.userId == userId || saved?.hasSameAccountAs(server) != true) return@withLock
        val previousUserId = entity.userId
        if (previousUserId == null) {
            serversDao.upsert(entity.copy(userId = userId))
            accountDao.mergeArchive(server.id, entity.accountKey, userArchiveKey(userId))
        } else {
            accountDao.switchAccount(
                server = entity.copy(accountKey = UUID.randomUUID().toString(), userId = userId),
                previousKey = entity.accountKey,
                archiveKey = userArchiveKey(previousUserId),
                restoredKeys = listOf(userArchiveKey(userId)),
            )
        }
    }

    override suspend fun delete(id: String) {
        stopPrefetch(id)
        serversDao.deleteById(id)
        trustStore.clear(id)
        clientFactory.invalidate(id)
        invalidateImageLoaders(id)
        // 先に消すと、消した後に保存されたファイルが残る。サーバの行が無ければ新たな登録は失敗する。
        purgeCachedPages(id)
    }

    override suspend fun verifyConnection(server: Server): KomgaResult<ConnectionResult> {
        val result = connect(server)
        result.userIdOrNull()?.let { recordUser(server, it) }
        return result
    }

    private suspend fun connect(server: Server): KomgaResult<ConnectionResult> {
        trustStore.load(server.id)
        return clientFactory.clientFor(server).verifyConnection()
    }

    override suspend fun pinCertificate(
        serverId: String,
        certificate: CertificateInfo,
    ): KomgaResult<Unit> {
        trustStore.load(serverId)
        // TOFU: 確認した単一のリーフ指紋へ「置換」する。merge にすると旧証明書の指紋が信頼済みに残り、
        trustStore.replacePins(serverId, setOf(certificate.sha256Fingerprint))
        clientFactory.invalidate(serverId)
        invalidateImageLoaders(serverId)
        return KomgaResult.Success(Unit)
    }

    override suspend fun pinCustomCa(
        serverId: String,
        certificates: List<X509Certificate>,
    ): KomgaResult<Unit> {
        trustStore.load(serverId)
        trustStore.replaceCustomCas(serverId, certificates)
        clientFactory.invalidate(serverId)
        invalidateImageLoaders(serverId)
        return KomgaResult.Success(Unit)
    }

    override fun existingPinMismatch(
        serverId: String,
        newFingerprint: String,
    ): Boolean {
        val existing = trustStore.pinnedCertificateFingerprints(serverId)
        return existing.isNotEmpty() && newFingerprint !in existing
    }

    override fun hasPinnedCertificate(serverId: String): Boolean {
        val fingerprints = trustStore.pinnedCertificateFingerprints(serverId)
        return fingerprints.isNotEmpty()
    }

    override suspend fun unpinCertificate(serverId: String) {
        trustStore.load(serverId)
        trustStore.replacePins(serverId, emptySet())
        clientFactory.invalidate(serverId)
        invalidateImageLoaders(serverId)
    }

    override fun certificateInfoOf(error: KomgaError): CertificateInfo? {
        val untrusted = error as? KomgaError.UntrustedCertificate ?: return null
        return untrusted.certificate
    }

    private companion object {
        private const val TAG = "ServerRepository"
        private const val IDENTIFY_TIMEOUT_MS = 5_000L
    }
}
