package dev.komrd.core.prefetch.background

import android.app.Notification
import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.komrd.core.prefetch.PrefetchController
import dev.komrd.core.prefetch.PrefetchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** API34以降で、ユーザー開始のデータ転送ジョブとして先読みの完了を待つ。 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
open class PrefetchJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // EntryPoint経由の依存取得は初回アクセス(onStartJob)まで遅延し、テストでは
    // resolveXxx を上書きして Hilt 無しで依存を注入可能（本番挙動不変）。
    private val controller: PrefetchController by lazy { resolveController() }
    private val restorer: PrefetchRestorer by lazy { resolveRestorer() }
    private val notifier: PrefetchNotifier by lazy { resolveNotifier() }

    @VisibleForTesting
    protected open fun resolveController(): PrefetchController = entryPoint().controller()

    @VisibleForTesting
    protected open fun resolveRestorer(): PrefetchRestorer = entryPoint().restorer()

    @VisibleForTesting
    protected open fun resolveNotifier(): PrefetchNotifier = entryPoint().notifier()

    private fun entryPoint(): PrefetchJobEntryPoint =
        EntryPointAccessors.fromApplication(applicationContext, PrefetchJobEntryPoint::class.java)

    @VisibleForTesting
    protected open fun showNotification(
        params: JobParameters,
        notification: Notification,
    ) = setNotification(
        params,
        PrefetchNotifier.NOTIFICATION_ID,
        notification,
        JOB_END_NOTIFICATION_POLICY_REMOVE,
    )

    override fun onStartJob(params: JobParameters): Boolean {
        // 開始直後に通知を渡さないとシステムに止められる。文脈の復元は通信を伴うため待たない。
        showNotification(params, notifier.buildNotification(controller.state.value))
        // true: 非同期で継続し、完了時にjobFinishedを呼ぶ。
        serviceScope.launch {
            if (controller.state.value is PrefetchState.Idle) {
                if (!restorer.restore()) {
                    jobFinished(params, false)
                    return@launch
                }
            }
            val initial = controller.state.value
            if (initial is PrefetchState.Idle) {
                jobFinished(params, false)
                return@launch
            }

            // Running中の進捗を通知へ反映しつつ、Idleになるまで待機。Idle到達でprogressJobをcancelし
            // coroutineScope を完了させる（collect は無限のため明示cancelしないと完了しない）。
            coroutineScope {
                val progressJob =
                    launch {
                        controller.state.collect { state ->
                            if (state is PrefetchState.Running) notifier.updateProgress(state)
                        }
                    }
                controller.state.first { it is PrefetchState.Idle }
                progressJob.cancel()
            }

            notifier.cancel()
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        serviceScope.cancel()
        notifier.cancel()
        // 回線断などシステム都合の停止は後で再開する。アプリ自身のキャンセルなら戻り値は無視される。
        return true
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface PrefetchJobEntryPoint {
        fun controller(): PrefetchController

        fun restorer(): PrefetchRestorer

        fun notifier(): PrefetchNotifier
    }
}
