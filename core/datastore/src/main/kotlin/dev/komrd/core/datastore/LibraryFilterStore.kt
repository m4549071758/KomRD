package dev.komrd.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.komrd.core.model.ReadStatusFilter
import dev.komrd.core.model.SeriesSort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface LibraryFilterStore {
    /** サーバとLibraryの組ごとの (sort, readStatusFilter)。未登録時は既定値を返す。 */
    fun filters(
        serverId: String,
        libraryId: String,
    ): Flow<LibraryFilters>

    suspend fun setSort(
        serverId: String,
        libraryId: String,
        sort: SeriesSort,
    )

    suspend fun setReadStatusFilter(
        serverId: String,
        libraryId: String,
        filter: ReadStatusFilter,
    )
}

/** Library ごとのソート/フィルタ。 */
data class LibraryFilters(
    val sort: SeriesSort,
    val readStatusFilter: ReadStatusFilter,
) {
    companion object {
        val DEFAULT = LibraryFilters(SeriesSort.TITLE_ASC, ReadStatusFilter.ALL)
    }
}

/**
 * Preferences DataStore による実装。サーバとLibraryの組ごとにキーを分けて保存する。
 * Library ID だけをキーにした旧形式の値は、新しいキーへ保存されるまで初期値として使う。
 */
class DataStoreLibraryFilterStore(
    private val context: Context,
    private val dataStoreName: String = DEFAULT_NAME,
) : LibraryFilterStore {
    private val dataStore: DataStore<Preferences> =
        PreferenceDataStoreFactory.create(produceFile = { context.preferencesDataStoreFile(dataStoreName) })

    override fun filters(
        serverId: String,
        libraryId: String,
    ): Flow<LibraryFilters> =
        dataStore.data
            .map { prefs ->
                val sort =
                    (prefs[sortKey(serverId, libraryId)] ?: prefs[legacySortKey(libraryId)])?.let { name ->
                        SeriesSort.entries.firstOrNull { it.name == name }
                    } ?: SeriesSort.TITLE_ASC
                val filter =
                    (prefs[filterKey(serverId, libraryId)] ?: prefs[legacyFilterKey(libraryId)])?.let { name ->
                        ReadStatusFilter.entries.firstOrNull { it.name == name }
                    } ?: ReadStatusFilter.ALL
                LibraryFilters(sort, filter)
            }.catchDataStoreError(default = LibraryFilters.DEFAULT)

    override suspend fun setSort(
        serverId: String,
        libraryId: String,
        sort: SeriesSort,
    ) {
        dataStore.edit { prefs -> prefs[sortKey(serverId, libraryId)] = sort.name }
    }

    override suspend fun setReadStatusFilter(
        serverId: String,
        libraryId: String,
        filter: ReadStatusFilter,
    ) {
        dataStore.edit { prefs -> prefs[filterKey(serverId, libraryId)] = filter.name }
    }

    private fun sortKey(
        serverId: String,
        libraryId: String,
    ) = stringPreferencesKey("sort_$serverId/$libraryId")

    private fun filterKey(
        serverId: String,
        libraryId: String,
    ) = stringPreferencesKey("filter_$serverId/$libraryId")

    private fun legacySortKey(libraryId: String) = stringPreferencesKey("sort_$libraryId")

    private fun legacyFilterKey(libraryId: String) = stringPreferencesKey("filter_$libraryId")

    private companion object {
        const val DEFAULT_NAME = "komrd_library_filter"
    }
}
