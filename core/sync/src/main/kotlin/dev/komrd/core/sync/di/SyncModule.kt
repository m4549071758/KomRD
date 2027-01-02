package dev.komrd.core.sync.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.komrd.core.data.epub.EpubRepository
import dev.komrd.core.data.offline.OfflineLibrary
import dev.komrd.core.database.dao.EpubProgressQueueDao
import dev.komrd.core.database.dao.ReadProgressQueueDao
import dev.komrd.core.network.KomgaClientFactory
import dev.komrd.core.network.tls.ServerTrustStore
import dev.komrd.core.sync.EpubProgressSyncEngine
import dev.komrd.core.sync.EpubProgressSyncEngineImpl
import dev.komrd.core.sync.ReadProgressSyncEngine
import dev.komrd.core.sync.ReadProgressSyncEngineImpl
import dev.komrd.core.sync.ReadStatusUpdater
import dev.komrd.core.sync.ReadStatusUpdaterImpl
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SyncModule {
    @Provides
    @Singleton
    fun provideReadProgressSyncEngine(
        clientFactory: KomgaClientFactory,
        trustStore: ServerTrustStore,
        queueDao: ReadProgressQueueDao,
        offlineLibrary: OfflineLibrary,
    ): ReadProgressSyncEngine = ReadProgressSyncEngineImpl(clientFactory, trustStore, queueDao, offlineLibrary)

    @Provides
    @Singleton
    fun provideEpubProgressSyncEngine(
        clientFactory: KomgaClientFactory,
        trustStore: ServerTrustStore,
        queueDao: EpubProgressQueueDao,
        epubRepository: EpubRepository,
        offlineLibrary: OfflineLibrary,
    ): EpubProgressSyncEngine =
        EpubProgressSyncEngineImpl(
            clientFactory = clientFactory,
            trustStore = trustStore,
            queueDao = queueDao,
            epubRepository = epubRepository,
            offlineLibrary = offlineLibrary,
        )

    @Provides
    @Singleton
    @Suppress("LongParameterList") // DI提供関数のため閾値超は許容（DIコンテナが呼ぶのみ）
    fun provideReadStatusUpdater(
        clientFactory: KomgaClientFactory,
        trustStore: ServerTrustStore,
        pageProgress: ReadProgressSyncEngine,
        epubProgress: EpubProgressSyncEngine,
        pageQueue: ReadProgressQueueDao,
        epubQueue: EpubProgressQueueDao,
        offlineLibrary: OfflineLibrary,
    ): ReadStatusUpdater =
        ReadStatusUpdaterImpl(
            clientFactory = clientFactory,
            trustStore = trustStore,
            pageProgress = pageProgress,
            epubProgress = epubProgress,
            pageQueue = pageQueue,
            epubQueue = epubQueue,
            offlineLibrary = offlineLibrary,
        )
}
