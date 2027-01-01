package dev.komrd.core.prefetch

import dev.komrd.core.datastore.PrefetchSettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject

/** 画面に出ていないものを裏で取得してよいか。先読みの設定と、今の回線に従う。 */
class BackgroundFetchPolicy
    @Inject
    constructor(
        settingsStore: PrefetchSettingsStore,
        networkPolicy: NetworkPolicy,
    ) {
        val allowed: Flow<Boolean> =
            combine(settingsStore.enabled, networkPolicy.decisions) { enabled, decision ->
                enabled && decision == NetworkDecision.Run
            }.distinctUntilChanged()
    }
