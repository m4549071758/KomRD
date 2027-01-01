package dev.komrd.core.prefetch.background

import android.app.Activity
import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.komrd.core.prefetch.PrefetchController
import dev.komrd.core.prefetch.PrefetchState
import javax.inject.Inject
import javax.inject.Singleton

/**
 * アプリが背面へ回っても先読みを続けるための予約を管理する。
 *
 * ユーザー開始のデータ転送ジョブは、アプリが見えている間しか予約できない。
 * `onStop`では間に合わないため、まだ前面にいる`onPause`の時点で予約する。
 */
@Singleton
class PrefetchBackgroundCoordinator
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val controller: PrefetchController,
    ) : Application.ActivityLifecycleCallbacks {
        override fun onActivityPaused(activity: Activity) {
            if (activity.isChangingConfigurations || controller.state.value !is PrefetchState.Running) return
            val scheduled =
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && scheduleUserInitiatedJob()
            // 予約が拒否された場合も、通常のバックグラウンド処理で続きを取得する。
            if (!scheduled) enqueueWorkManager()
        }

        override fun onActivityResumed(activity: Activity) {
            // 予約に失敗してWorkManagerへ回した場合があるため両方キャンセル。通知も消える。
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
            }
        }

        private fun enqueueWorkManager() {
            val request = OneTimeWorkRequestBuilder<PrefetchWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }

        @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        private fun scheduleUserInitiatedJob(): Boolean {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return false
            val info =
                JobInfo
                    .Builder(JOB_ID, ComponentName(context, PrefetchJobService::class.java))
                    .setUserInitiated(true)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build()
            val accepted = scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS
            if (!accepted) Log.w(TAG, "User-initiated job was rejected; falling back to WorkManager.")
            return accepted
        }

        override fun onActivityCreated(
            activity: Activity,
            savedInstanceState: Bundle?,
        ) = Unit

        override fun onActivityStarted(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(
            activity: Activity,
            outState: Bundle,
        ) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit

        companion object {
            const val UNIQUE_WORK_NAME = "prefetch_background"
            const val JOB_ID = 4001
            private const val TAG = "PrefetchCoordinator"
        }
    }
