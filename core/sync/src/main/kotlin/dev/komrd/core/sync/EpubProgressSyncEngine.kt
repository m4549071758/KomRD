package dev.komrd.core.sync

import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.database.dao.EpubProgressQueueDao
import dev.komrd.core.database.entity.EpubProgressQueueEntity
import dev.komrd.core.model.EpubHref
import dev.komrd.core.model.EpubLocator
import dev.komrd.core.model.Server
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.KomgaJson
import dev.komrd.core.network.dto.R2DeviceDto
import dev.komrd.core.network.dto.R2LocationDto
import dev.komrd.core.network.dto.R2LocatorDto
import dev.komrd.core.network.dto.R2ProgressionDto
import dev.komrd.core.network.tls.ServerTrustStore
import java.time.Instant
import java.time.ZoneOffset
import javax.inject.Inject

interface EpubProgressSyncEngine {
    /** 章切替/スクロールsettle時に最新locatorを送る。PUT結果(送信可否)を返す。 */
    suspend fun sync(
        server: Server,
        bookId: String,
        locator: EpubLocator,
    ): KomgaResult<Unit>

    /** [bookId]の未送信分だけを送る。送れずに残ったら、その位置を返す。 */
    suspend fun flushBook(
        server: Server,
        bookId: String,
    ): EpubLocator?

    /** Server単位で蓄積キューを各book最新1回ずつPUT(失敗分は残留)。実行中なら何もしない。 */
    suspend fun flushPending(server: Server)
}

/**
 * [EpubProgressSyncEngine]本番実装。[ReadProgressSyncEngineImpl]と同patternの
 * online/offline一本化キュー。
 */
class EpubProgressSyncEngineImpl
    @Inject
    constructor(
        private val clientFactory: KomgaClientFactory,
        private val trustStore: ServerTrustStore,
        private val queueDao: EpubProgressQueueDao,
        private val clock: () -> Long = System::currentTimeMillis,
    ) : EpubProgressSyncEngine {
        private val guard = ProgressPushGuard()

        override suspend fun sync(
            server: Server,
            bookId: String,
            locator: EpubLocator,
        ): KomgaResult<Unit> {
            // 送信待ちの間に終了しても失われないよう、先にキューへ書く。
            queueDao.upsert(
                EpubProgressQueueEntity(
                    serverId = server.id,
                    bookId = bookId,
                    locatorJson = KomgaJson.encodeToString(R2LocatorDto.serializer(), locator.toR2LocatorDto()),
                    updatedAt = clock(),
                ),
            )
            return guard.withBook(server.id, bookId) { push(server, bookId) }
        }

        override suspend fun flushBook(
            server: Server,
            bookId: String,
        ): EpubLocator? {
            guard.withBook(server.id, bookId) { push(server, bookId) }
            return queueDao.find(server.id, bookId)?.decodeLocator()?.let { locator ->
                EpubLocator(
                    href = EpubHref.normalize(locator.href),
                    progression = locator.locations?.progression,
                    totalProgression = locator.locations?.totalProgression,
                    position = locator.locations?.position,
                )
            }
        }

        override suspend fun flushPending(server: Server) =
            guard.flushAll(
                serverId = server.id,
                bookIds = { queueDao.findByServer(server.id).map { it.bookId } },
                push = { bookId -> guard.withBook(server.id, bookId) { push(server, bookId) } },
            )

        /** キューの当該book最新locatorを1回PUTする。失敗時は残留して再送対象に残す。 */
        private suspend fun push(
            server: Server,
            bookId: String,
        ): KomgaResult<Unit> {
            val entry = queueDao.find(server.id, bookId)
            val locator = entry?.decodeLocator()
            if (entry == null || locator == null) return KomgaResult.Success(Unit)
            trustStore.load(server.id)
            // 送信時刻ではなく読んだ時刻を送り、他端末の新しい進捗への上書きをサーバに拒否させる。
            val progression =
                R2ProgressionDto(
                    modified = Instant.ofEpochMilli(entry.updatedAt).atZone(ZoneOffset.UTC).toString(),
                    device = R2DeviceDto(id = DEVICE_ID, name = DEVICE_NAME),
                    locator = locator,
                )
            val result = clientFactory.clientFor(server).putProgression(bookId, progression)
            if (result is KomgaResult.Success || result.isRejected()) {
                // 送信中に上書きされた新しい進捗は残す。
                queueDao.delete(server.id, bookId, entry.locatorJson, entry.updatedAt)
            }
            return result
        }

        private fun EpubProgressQueueEntity.decodeLocator(): R2LocatorDto? =
            runCatching { KomgaJson.decodeFromString(R2LocatorDto.serializer(), locatorJson) }.getOrNull()

        /** 位置が不正、またはサーバにより新しい進捗がある。再送しても結果は変わらない。 */
        private fun KomgaResult<Unit>.isRejected(): Boolean {
            val error = (this as? KomgaResult.Failure)?.error as? KomgaError.Http ?: return false
            return error.statusCode == HTTP_BAD_REQUEST || error.statusCode == HTTP_CONFLICT
        }
    }

/**
 * [EpubLocator]→[R2LocatorDto]へ変換。`type`は[EpubLocator]が持たないためEPUB spine既定の
 * `application/xhtml+xml`を詰める(進捗送信では参照されず検証のみ)。`locations`は進捗/位置が
 * いずれか非nullのときのみ生成する(all nullのときは送らない)。
 */
private fun EpubLocator.toR2LocatorDto(): R2LocatorDto {
    val hasLocations =
        progression != null || totalProgression != null || position != null || fragments.isNotEmpty()
    val locations =
        if (hasLocations) {
            R2LocationDto(
                fragments = fragments,
                progression = progression,
                position = position,
                totalProgression = totalProgression,
            )
        } else {
            null
        }
    return R2LocatorDto(
        href = href,
        type = TYPE_XHTML,
        locations = locations,
    )
}

private const val DEVICE_ID = "komrd-android"
private const val DEVICE_NAME = "KomRD on Android"
private const val TYPE_XHTML = "application/xhtml+xml"
private const val HTTP_BAD_REQUEST = 400
private const val HTTP_CONFLICT = 409
