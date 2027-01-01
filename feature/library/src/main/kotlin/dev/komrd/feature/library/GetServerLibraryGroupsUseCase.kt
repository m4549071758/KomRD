package dev.komrd.feature.library

import dev.komrd.core.common.result.KomgaResult
import dev.komrd.core.data.library.CollectionRepository
import dev.komrd.core.data.library.LibraryRepository
import dev.komrd.core.data.library.ReadListRepository
import dev.komrd.core.data.server.ServerRepository
import dev.komrd.core.datastore.ActiveServerStore
import dev.komrd.core.model.Server
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** 全サーバのライブラリ一覧。取得できたサーバから順に流し、応答の遅いサーバに他を待たせない。 */
@Singleton
class GetServerLibraryGroupsUseCase
    @Inject
    constructor(
        private val serverRepository: ServerRepository,
        private val libraryRepository: LibraryRepository,
        private val collectionRepository: CollectionRepository,
        private val readListRepository: ReadListRepository,
        private val activeServerStore: ActiveServerStore,
    ) {
        /** 前回取得できた内容。ホームとライブラリを行き来するたびに空へ戻さない。 */
        private val lastLoaded = ConcurrentHashMap<String, ServerLibraries>()

        /** [refreshes]が流れるたびに取得し直す。 */
        @OptIn(ExperimentalCoroutinesApi::class)
        operator fun invoke(refreshes: Flow<Unit> = emptyFlow()): Flow<List<ServerLibraries>> =
            combine(serverRepository.servers, refreshes.onStart { emit(Unit) }) { servers, _ -> servers }
                .flatMapLatest(::loadAll)

        private fun loadAll(servers: List<Server>): Flow<List<ServerLibraries>> =
            channelFlow {
                val groups = servers.associateTo(LinkedHashMap()) { it.id to placeholder(it) }
                send(groups.values.toList())
                val activeId = activeServerStore.activeServerId.first()
                val order = Mutex()
                val limit = Semaphore(MAX_PARALLEL_SERVERS)
                for (server in servers.sortedByDescending { it.id == activeId }) {
                    launch {
                        val loaded = limit.withPermit { load(server) }
                        order.withLock {
                            groups[server.id] = loaded
                            send(groups.values.toList())
                        }
                    }
                }
            }

        private fun known(server: Server): ServerLibraries? = lastLoaded[server.id]?.takeIf { it.server == server }

        private fun placeholder(server: Server): ServerLibraries =
            known(server)?.copy(loading = true) ?: ServerLibraries(server, libraries = emptyList(), loading = true)

        private suspend fun load(server: Server): ServerLibraries =
            coroutineScope {
                // 認証のやり取りを1回で済ませるため、最初の応答を待ってから残りを並列に取得する。
                val libraries = libraryRepository.libraries(server)
                val previous = known(server)
                if (libraries is KomgaResult.Failure) {
                    return@coroutineScope (previous ?: ServerLibraries(server, libraries = emptyList()))
                        .copy(error = libraries.error, loading = false)
                }
                val collectionsRequest = async { collectionRepository.collections(server) }
                val readListsRequest = async { readListRepository.readLists(server) }
                val collections = collectionsRequest.await()
                val readLists = readListsRequest.await()
                ServerLibraries(
                    server = server,
                    libraries = libraries.valueOr(emptyList()),
                    collections = collections.valueOr(previous?.collections.orEmpty()),
                    readLists = readLists.valueOr(previous?.readLists.orEmpty()),
                    incomplete = collections is KomgaResult.Failure || readLists is KomgaResult.Failure,
                ).also { lastLoaded[server.id] = it }
            }

        private fun <T> KomgaResult<T>.valueOr(fallback: T): T = (this as? KomgaResult.Success)?.value ?: fallback

        private companion object {
            const val MAX_PARALLEL_SERVERS = 3
        }
    }
