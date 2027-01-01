package dev.komrd.core.database

import androidx.room.Room
import dev.komrd.core.database.entity.BookmarkEntity
import dev.komrd.core.database.entity.EpubProgressQueueEntity
import dev.komrd.core.database.entity.ReadProgressQueueEntity
import dev.komrd.core.database.entity.ServerEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerAccountDaoTest {
    private lateinit var db: KomrdDatabase

    @Before
    fun setup() {
        db =
            Room
                .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), KomrdDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }

    @After
    fun teardown() = db.close()

    @Test
    fun switchingAccount_hidesPreviousData_andSwitchingBackRestoresIt() =
        runTest {
            db.serversDao().upsert(server("alice-1"))
            saveReading("alice-1", page = 7)

            db.serverAccountDao().switchAccount(server("bob-1"), "alice-1", "user:alice", listOf("user:bob"))

            assertNull(db.readProgressQueueDao().find("s1", "bob-1", "b1"))
            assertNull(db.epubProgressQueueDao().find("s1", "bob-1", "b1"))
            assertTrue(bookmarks().isEmpty())

            saveReading("bob-1", page = 2)
            db.serverAccountDao().switchAccount(server("alice-2"), "bob-1", "user:bob", listOf("user:alice"))

            assertEquals(7, db.readProgressQueueDao().find("s1", "alice-2", "b1")?.page)
            assertEquals("{}", db.epubProgressQueueDao().find("s1", "alice-2", "b1")?.locatorJson)
            assertEquals(listOf(7), bookmarks())
        }

    @Test
    fun mergeArchive_addsMissingData_withoutOverwritingNewerOnes() =
        runTest {
            db.serversDao().upsert(server("now"))
            saveReading("user:alice", page = 3)
            db.bookmarkDao().upsert(BookmarkEntity("s1", "b1", 9, null, 1L, "now"))
            db.readProgressQueueDao().upsert(ReadProgressQueueEntity("s1", "b1", 9, false, 2L, "now"))

            db.serverAccountDao().mergeArchive("s1", "now", "user:alice")

            assertEquals(9, db.readProgressQueueDao().find("s1", "now", "b1")?.page)
            assertEquals(listOf(3, 9), bookmarks())
            assertNull(db.readProgressQueueDao().find("s1", "user:alice", "b1"))
        }

    private suspend fun bookmarks() =
        db
            .bookmarkDao()
            .observeByBook("s1", "b1")
            .first()
            .map { it.pageNumber }

    private suspend fun saveReading(
        accountKey: String,
        page: Int,
    ) {
        db.readProgressQueueDao().upsert(ReadProgressQueueEntity("s1", "b1", page, false, 1L, accountKey))
        db.epubProgressQueueDao().upsert(EpubProgressQueueEntity("s1", "b1", "{}", 1L, accountKey))
        db.bookmarkDao().upsert(BookmarkEntity("s1", "b1", page, null, 1L, accountKey))
    }

    private fun server(accountKey: String) =
        ServerEntity("s1", "n", "https://k", "API_KEY", null, byteArrayOf(1), byteArrayOf(1), 0L, accountKey)
}
