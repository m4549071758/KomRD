package dev.komrd.core.sync

import dev.komrd.core.common.error.KomgaError
import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.epub.EpubRepository
import dev.komrd.core.data.offline.NoOpOfflineLibrary
import dev.komrd.core.data.offline.OfflineLibrary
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
    /**
     * 読んでいる正確な位置[locator]を記録し、サーバが受け付ける形にして送る。送れなければ正確なまま残す。
     * [serverPositionUnknown]なら、サーバの方が進んでいたときは送らずに捨てる。サーバへ送ったらtrueを返す。
     */
    suspend fun sync(
        server: Server,
        bookId: String,
        locator: EpubLocator,
        serverPositionUnknown: Boolean,
    ): KomgaResult<Boolean>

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
        private val epubRepository: EpubRepository,
        private val offlineLibrary: OfflineLibrary = NoOpOfflineLibrary,
        private val clock: () -> Long = System::currentTimeMillis,
    ) : EpubProgressSyncEngine {
        private val guard = ProgressPushGuard()

        /** 直近に送った本の、サーバが受け付ける位置。章のhrefごとに、章内の進捗の昇順。 */
        @Volatile private var lastPositions: Pair<BookKey, Map<String, List<EpubLocator>>>? = null

        override suspend fun sync(
            server: Server,
            bookId: String,
            locator: EpubLocator,
            serverPositionUnknown: Boolean,
        ): KomgaResult<Boolean> {
            val queued = queueDao.find(server.id, server.accountKey, bookId)
            // 送信待ちの間に終了しても失われないよう、先にキューへ書く。
            queueDao.upsert(
                EpubProgressQueueEntity(
                    serverId = server.id,
                    bookId = bookId,
                    locatorJson = KomgaJson.encodeToString(R2LocatorDto.serializer(), locator.toR2LocatorDto()),
                    updatedAt = clock(),
                    accountKey = server.accountKey,
                    serverPositionUnknown = serverPositionUnknown || queued?.serverPositionUnknown == true,
                ),
            )
            // 送信が済むとキューから消えるため、圏外で再開する位置は別に残す。
            offlineLibrary.saveLocator(server, bookId, locator)
            return guard.withBook(server.id, bookId) { push(server, bookId) }
        }

        override suspend fun flushBook(
            server: Server,
            bookId: String,
        ): EpubLocator? {
            guard.withBook(server.id, bookId) { push(server, bookId) }
            return queueDao.find(server.id, server.accountKey, bookId)?.decodeLocator()
        }

        override suspend fun flushPending(server: Server) =
            guard.flushAll(
                serverId = server.id,
                bookIds = { queueDao.findByAccount(server.id, server.accountKey).map { it.bookId } },
                push = { bookId -> guard.withBook(server.id, bookId) { push(server, bookId) } },
            )

        /** キューの当該book最新locatorを1回PUTする。失敗時は残留して再送対象に残す。 */
        @Suppress("ReturnCount") // キュー空・確認失敗の早期returnが明示的なため許容
        private suspend fun push(
            server: Server,
            bookId: String,
        ): KomgaResult<Boolean> {
            val entry = queueDao.find(server.id, server.accountKey, bookId)
            val exact = entry?.decodeLocator()
            if (entry == null || exact == null) return KomgaResult.Success(false)
            val positions =
                when (val result = positionsOf(server, bookId)) {
                    is KomgaResult.Failure -> return result
                    is KomgaResult.Success -> result.value
                }
            val locator = exact.acceptableTo(positions[exact.href].orEmpty())
            if (entry.serverPositionUnknown) {
                val saved = epubRepository.loadProgression(server, bookId)
                if (saved is KomgaResult.Failure) return saved
                val savedTotal = (saved as KomgaResult.Success).value?.totalProgression ?: 0f
                if (savedTotal > (locator.totalProgression ?: 0f)) {
                    queueDao.deleteSent(entry)
                    return KomgaResult.Success(false)
                }
            }
            trustStore.load(server.id)
            // 送信時刻ではなく読んだ時刻を送り、他端末の新しい進捗への上書きをサーバに拒否させる。
            val progression =
                R2ProgressionDto(
                    modified = Instant.ofEpochMilli(entry.updatedAt).atZone(ZoneOffset.UTC).toString(),
                    device = R2DeviceDto(id = DEVICE_ID, name = DEVICE_NAME),
                    locator = locator.toR2LocatorDto(),
                )
            val result = clientFactory.clientFor(server).putProgression(bookId, progression)
            if (result is KomgaResult.Success || result.isRejected()) queueDao.deleteSent(entry)
            return when (result) {
                is KomgaResult.Failure -> result
                is KomgaResult.Success -> KomgaResult.Success(true)
            }
        }

        private suspend fun positionsOf(
            server: Server,
            bookId: String,
        ): KomgaResult<Map<String, List<EpubLocator>>> {
            val key = BookKey(server.id, server.accountKey, bookId)
            lastPositions?.takeIf { it.first == key }?.let { return KomgaResult.Success(it.second) }
            return when (val result = epubRepository.loadPositions(server, bookId)) {
                is KomgaResult.Failure -> result
                is KomgaResult.Success -> {
                    val byChapter =
                        result.value
                            .groupBy { it.href }
                            .mapValues { (_, locators) -> locators.sortedBy { it.progression ?: 0f } }
                    lastPositions = key to byChapter
                    KomgaResult.Success(byChapter)
                }
            }
        }

        /** Komgaは章の最後のpositionを超える進捗だけを拒否する。それより手前は正確な値のまま保存される。 */
        private fun EpubLocator.acceptableTo(chapterPositions: List<EpubLocator>): EpubLocator {
            val read = progression ?: 0f
            val reached = chapterPositions.lastOrNull { (it.progression ?: 0f) <= read }
            return copy(
                progression = if (reached === chapterPositions.lastOrNull()) reached?.progression ?: read else read,
                totalProgression = reached?.totalProgression ?: totalProgression,
                position = reached?.position,
            )
        }

        /** 送信中に上書きされた新しい進捗は残す。 */
        private suspend fun EpubProgressQueueDao.deleteSent(entry: EpubProgressQueueEntity) =
            with(entry) { delete(serverId, accountKey, bookId, locatorJson, updatedAt) }

        private fun EpubProgressQueueEntity.decodeLocator(): EpubLocator? {
            val locator =
                runCatching { KomgaJson.decodeFromString(R2LocatorDto.serializer(), locatorJson) }.getOrNull()
                    ?: return null
            return EpubLocator(
                href = EpubHref.normalize(locator.href),
                progression = locator.locations?.progression,
                totalProgression = locator.locations?.totalProgression,
                position = locator.locations?.position,
            )
        }

        /** 位置が不正、またはサーバにより新しい進捗がある。再送しても結果は変わらない。 */
        private fun KomgaResult<Unit>.isRejected(): Boolean {
            val error = (this as? KomgaResult.Failure)?.error as? KomgaError.Http ?: return false
            return error.statusCode == HTTP_BAD_REQUEST || error.statusCode == HTTP_CONFLICT
        }
    }

private data class BookKey(
    val serverId: String,
    val accountKey: String,
    val bookId: String,
)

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
