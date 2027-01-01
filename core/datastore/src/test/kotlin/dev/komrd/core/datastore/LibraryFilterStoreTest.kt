package dev.komrd.core.datastore

import dev.komrd.core.model.ReadStatusFilter
import dev.komrd.core.model.SeriesSort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryFilterStoreTest {
    @Test
    fun defaultsToTitleAscAndAll() =
        runTest {
            val store = DataStoreLibraryFilterStore(RuntimeEnvironment.getApplication(), testDataStoreName("libfilter"))
            val filters = store.filters("s1", "lib-1").first()
            assertEquals(SeriesSort.TITLE_ASC, filters.sort)
            assertEquals(ReadStatusFilter.ALL, filters.readStatusFilter)
        }

    @Test
    fun setSort_then_read_returnsValue() =
        runTest {
            val store = DataStoreLibraryFilterStore(RuntimeEnvironment.getApplication(), testDataStoreName("libfilter"))
            store.setSort("s1", "lib-1", SeriesSort.DATE_ADDED_DESC)
            val filters = store.filters("s1", "lib-1").first()
            assertEquals(SeriesSort.DATE_ADDED_DESC, filters.sort)
            assertEquals(ReadStatusFilter.ALL, filters.readStatusFilter)
        }

    @Test
    fun setReadStatusFilter_then_read_returnsValue() =
        runTest {
            val store = DataStoreLibraryFilterStore(RuntimeEnvironment.getApplication(), testDataStoreName("libfilter"))
            store.setReadStatusFilter("s1", "lib-1", ReadStatusFilter.UNREAD)
            val filters = store.filters("s1", "lib-1").first()
            assertEquals(SeriesSort.TITLE_ASC, filters.sort)
            assertEquals(ReadStatusFilter.UNREAD, filters.readStatusFilter)
        }

    @Test
    fun settingsArePerLibrary() =
        runTest {
            val store = DataStoreLibraryFilterStore(RuntimeEnvironment.getApplication(), testDataStoreName("libfilter"))
            store.setSort("s1", "lib-1", SeriesSort.TITLE_DESC)
            store.setReadStatusFilter("s1", "lib-2", ReadStatusFilter.READ)
            val one = store.filters("s1", "lib-1").first()
            val two = store.filters("s1", "lib-2").first()
            assertEquals(SeriesSort.TITLE_DESC, one.sort)
            assertEquals(ReadStatusFilter.ALL, one.readStatusFilter)
            assertEquals(SeriesSort.TITLE_ASC, two.sort)
            assertEquals(ReadStatusFilter.READ, two.readStatusFilter)
        }

    @Test
    fun sameLibraryIdOnAnotherServer_isIndependent_andLegacyValueIsInherited() =
        runTest {
            val context = RuntimeEnvironment.getApplication()
            val name = testDataStoreName("libfilter")
            val legacy =
                androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
                    scope = backgroundScope,
                    produceFile = { java.io.File(context.filesDir, "datastore/legacy-$name.preferences_pb") },
                )
            legacy.updateData { prefs ->
                prefs.toMutablePreferences().apply {
                    this[
                        androidx.datastore.preferences.core
                            .stringPreferencesKey("sort_lib-1"),
                    ] = "TITLE_DESC"
                }
            }
            val store = DataStoreLibraryFilterStore(context, "copy-$name")
            java.io
                .File(context.filesDir, "datastore/legacy-$name.preferences_pb")
                .copyTo(java.io.File(context.filesDir, "datastore/copy-$name.preferences_pb"), overwrite = true)

            store.setSort("s2", "lib-1", SeriesSort.DATE_ADDED_DESC)

            assertEquals(SeriesSort.TITLE_DESC, store.filters("s1", "lib-1").first().sort)
            assertEquals(SeriesSort.DATE_ADDED_DESC, store.filters("s2", "lib-1").first().sort)
        }

    @Test
    fun setSort_overwritesPreviousValue() =
        runTest {
            val store = DataStoreLibraryFilterStore(RuntimeEnvironment.getApplication(), testDataStoreName("libfilter"))
            store.setSort("s1", "lib-1", SeriesSort.TITLE_DESC)
            store.setSort("s1", "lib-1", SeriesSort.DATE_UPDATED_ASC)
            assertEquals(SeriesSort.DATE_UPDATED_ASC, store.filters("s1", "lib-1").first().sort)
        }
}
