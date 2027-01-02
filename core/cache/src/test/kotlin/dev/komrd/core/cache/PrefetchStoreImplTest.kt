package dev.komrd.core.cache

import dev.komrd.core.database.dao.PrefetchIndexDao
import dev.komrd.core.database.entity.PrefetchIndexEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PrefetchStoreImplTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var dao: FakePrefetchIndexDao
    private lateinit var store: PrefetchStoreImpl
    private var now: Long = 1000L

    @Before
    fun setup() {
        dao = FakePrefetchIndexDao()
        store = PrefetchStoreImpl(dao, tempFolder.newFolder("prefetch")) { now }
    }

    @After
    fun teardown() = tempFolder.delete()

    @Test
    fun put_createsFileAndIndexes() =
        runTest {
            val entry =
                store.put(
                    "s1",
                    "b1",
                    resourcePath = "2",
                    resourceKind = PrefetchStore.RESOURCE_KIND_PAGE,
                    variant = "full",
                    bytes = byteArrayOf(1, 2, 3),
                    etag = "e1",
                )

            assertTrue(entry.file.exists())
            assertEquals(3, entry.file.length())
            assertEquals(3L, entry.sizeBytes)
            assertEquals("e1", entry.etag)
            assertEquals(1, dao.all().size)
            assertEquals(1000L, dao.find("s1", "b1", "2", "full")?.fetchedAt)
        }

    @Test
    fun put_sameKey_overwritesFileAndIndex() =
        runTest {
            store.put("s1", "b1", "2", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1, 2), etag = null)
            now = 2000L
            store.put(
                "s1",
                "b1",
                "2",
                PrefetchStore.RESOURCE_KIND_PAGE,
                "full",
                byteArrayOf(1, 2, 3, 4, 5),
                etag = "e2",
            )

            assertEquals(1, dao.all().size)
            val entry = store.get("s1", "b1", "2", "full")
            assertEquals(5L, entry?.sizeBytes)
            assertEquals("e2", entry?.etag)
            assertEquals(2000L, entry?.fetchedAt)
        }

    @Test
    fun get_hit_touchesLastAccessedAt() =
        runTest {
            store.put("s1", "b1", "2", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)
            now += 60 * 60 * 1000L
            val entry = store.get("s1", "b1", "2", "full")

            assertEquals(now, entry?.lastAccessedAt)
            assertEquals(now, dao.find("s1", "b1", "2", "full")?.lastAccessedAt)
        }

    @Test
    fun get_indexWithoutFile_isMissAndDropsIndex() =
        runTest {
            val entry =
                store.put("s1", "b1", "2", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)
            entry.file.delete()

            assertNull(store.get("s1", "b1", "2", "full"))
            assertNull(dao.find("s1", "b1", "2", "full"))
        }

    @Test
    fun put_sameKey_doesNotDisturbReaderOfPreviousFile() =
        runTest {
            val first =
                store.put("s1", "b1", "2", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1, 2, 3), etag = null)
            first.file.inputStream().use { reading ->
                store.put("s1", "b1", "2", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(9), etag = null)
                assertEquals(listOf<Byte>(1, 2, 3), reading.readBytes().toList())
            }
        }

    @Test
    fun get_miss_returnsNull() = runTest { assertNull(store.get("s1", "b1", "2", "full")) }

    @Test
    fun listByBook_isolatesByServer() =
        runTest {
            store.put("s1", "b1", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)
            store.put("s1", "b2", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)
            store.put("s2", "b1", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)

            assertEquals(1, store.listByBook("s1", "b1").size)
            assertTrue(store.listByBook("s2", "b1").all { it.serverId == "s2" })
        }

    @Test
    fun sumBytes_aggregatesAllServers() =
        runTest {
            store.put("s1", "b1", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1, 2, 3), etag = null)
            store.put("s2", "b1", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1, 2), etag = null)

            assertEquals(5L, store.sumBytes())
        }

    @Test
    fun listAll_returnsAllServers_orderedByLastAccessedAt() =
        runTest {
            store.put("s1", "b1", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)
            now = 3000L
            store.put("s2", "b1", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)
            now = 2000L
            store.put("s1", "b2", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)

            val all = store.listAll()
            assertEquals(3, all.size)
            assertEquals(listOf(1000L, 2000L, 3000L), all.map { it.lastAccessedAt })
        }

    @Test
    fun delete_hit_removesFileAndIndex() =
        runTest {
            store.put("s1", "b1", "2", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1, 2), etag = null)
            val file = store.get("s1", "b1", "2", "full")?.file ?: error("entry missing")

            assertTrue(store.delete("s1", "b1", "2", "full"))
            assertFalse(file.exists())
            assertNull(dao.find("s1", "b1", "2", "full"))
        }

    @Test
    fun delete_miss_returnsFalse() = runTest { assertFalse(store.delete("s1", "b1", "2", "full")) }

    @Test
    fun deleteByServer_removesAllFilesAndIndexes() =
        runTest {
            store.put("s1", "b1", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)
            store.put("s1", "b2", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)
            store.put("s2", "b1", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)

            assertEquals(2, store.deleteByServer("s1"))
            assertEquals(listOf("s2"), store.listAll().map { it.serverId })
        }

    @Test
    fun put_epubResource_usesResourcePathAndKind() =
        runTest {
            val entry =
                store.put(
                    "s1",
                    "b1",
                    resourcePath = "OEBPS/ch1.xhtml",
                    resourceKind = PrefetchStore.RESOURCE_KIND_HTML,
                    variant = PrefetchStore.VARIANT_FULL,
                    bytes = byteArrayOf(0x3C, 0x21),
                    etag = null,
                )

            assertEquals("OEBPS/ch1.xhtml", entry.resourcePath)
            assertEquals(PrefetchStore.RESOURCE_KIND_HTML, entry.resourceKind)
            assertNull(entry.pageNumber)
            assertTrue(entry.file.exists())
            // 階層ディレクトリ生成(OEBPS/ch1.xhtml_full)
            assertTrue(entry.file.absolutePath.contains("OEBPS"))
            assertEquals(1, dao.all().size)
            assertEquals(
                PrefetchStore.RESOURCE_KIND_HTML,
                dao.find("s1", "b1", "OEBPS/ch1.xhtml", PrefetchStore.VARIANT_FULL)?.resourceKind,
            )
        }

    @Test
    fun get_repeatedHits_writeAccessTimeOnlyOncePerInterval() =
        runTest {
            store.put("s1", "b1", "2", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)
            now += 60 * 60 * 1000L

            repeat(100) { store.get("s1", "b1", "2", "full") }

            assertEquals(1, dao.touchCalls)
        }

    @Test
    fun sumBytes_tracksChanges_withoutRescanningIndex() =
        runTest {
            val kind = PrefetchStore.RESOURCE_KIND_PAGE
            store.put("s1", "b1", "1", kind, "full", ByteArray(10), etag = null)
            store.put("s1", "b1", "1", kind, "full", ByteArray(4), etag = null)
            store.put("s1", "b1", "2", kind, "full", ByteArray(5), etag = null)
            store.delete("s1", "b1", "2", "full")

            assertEquals(4L, store.sumBytes())
            assertEquals(1, dao.sumCalls)

            store.deleteByServer("s1")
            assertEquals(0L, store.sumBytes())
        }

    @Test
    fun put_indexFailure_leavesNoOrphanFile_andKeepsTotalAccurate() =
        runTest {
            store.put("s1", "b1", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", ByteArray(3), etag = null)
            dao.upsertFailure = IllegalStateException("server was deleted")

            runCatching {
                store.put("s1", "b1", "2", PrefetchStore.RESOURCE_KIND_PAGE, "full", ByteArray(9), etag = null)
            }

            assertEquals(listOf("1_full"), filesIn("prefetch"))
            assertEquals(3L, store.sumBytes())
        }

    @Test
    fun put_interruptedSource_leavesNoPartialFile() =
        runTest {
            val broken =
                object : okio.ForwardingSource(okio.Buffer().write(ByteArray(200_000))) {
                    private var reads = 0

                    override fun read(
                        sink: okio.Buffer,
                        byteCount: Long,
                    ): Long = if (reads++ == 2) throw java.io.IOException("reset") else super.read(sink, byteCount)
                }

            val result =
                runCatching {
                    store.put("s1", "b1", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", broken, etag = null)
                }

            assertTrue(result.isFailure)
            assertTrue(filesIn("prefetch").isEmpty())
            assertTrue(dao.all().isEmpty())
        }

    @Test
    fun put_pathEscapingCacheDirectory_isRejected() =
        runTest {
            val result =
                runCatching {
                    store.put(
                        "s1",
                        "b1",
                        "../../../evil",
                        PrefetchStore.RESOURCE_KIND_HTML,
                        "full",
                        byteArrayOf(1),
                        etag = null,
                    )
                }

            assertTrue(result.exceptionOrNull() is java.io.IOException)
            assertEquals(listOf("prefetch"), tempFolder.root.list()?.toList())
        }

    @Test
    fun deleteByServer_removesFilesEvenWhenIndexIsAlreadyGone() =
        runTest {
            store.put("s1", "b1", "1", PrefetchStore.RESOURCE_KIND_PAGE, "full", byteArrayOf(1), etag = null)
            dao.deleteByServer("s1")

            store.deleteByServer("s1")

            assertTrue(filesIn("prefetch").isEmpty())
        }

    private fun filesIn(folder: String): List<String> =
        tempFolder.root
            .resolve(folder)
            .walk()
            .filter { it.isFile }
            .map { it.name }
            .toList()

    private class FakePrefetchIndexDao : PrefetchIndexDao {
        private val rows = mutableListOf<PrefetchIndexEntity>()
        var sumCalls = 0
        var touchCalls = 0
        var upsertFailure: Exception? = null

        fun all(): List<PrefetchIndexEntity> = rows.toList()

        private fun keyOf(e: PrefetchIndexEntity) = "${e.serverId}|${e.bookId}|${e.resourcePath}|${e.variant}"

        override suspend fun upsert(entity: PrefetchIndexEntity) {
            upsertFailure?.let { throw it }
            val key = keyOf(entity)
            rows.removeAll { keyOf(it) == key }
            rows.add(entity)
        }

        override suspend fun find(
            serverId: String,
            bookId: String,
            resourcePath: String,
            variant: String,
        ): PrefetchIndexEntity? =
            rows.firstOrNull {
                it.serverId == serverId &&
                    it.bookId == bookId &&
                    it.resourcePath == resourcePath &&
                    it.variant == variant
            }

        override suspend fun listByBook(
            serverId: String,
            bookId: String,
        ): List<PrefetchIndexEntity> = rows.filter { it.serverId == serverId && it.bookId == bookId }

        override suspend fun listByKind(
            serverId: String,
            resourceKind: String,
        ): List<PrefetchIndexEntity> = rows.filter { it.serverId == serverId && it.resourceKind == resourceKind }

        override suspend fun sizeOf(
            serverId: String,
            bookId: String,
            resourcePath: String,
            variant: String,
        ): Long? = find(serverId, bookId, resourcePath, variant)?.sizeBytes

        override suspend fun listExpired(
            fetchedBefore: Long,
            limit: Int,
        ): List<PrefetchIndexEntity> = rows.filter { it.fetchedAt < fetchedBefore }.take(limit)

        override suspend fun listOutside(
            serverId: String,
            bookIds: Set<String>,
            limit: Int,
        ): List<PrefetchIndexEntity> {
            val outside = listAll().filterNot { it.serverId == serverId && it.bookId in bookIds }
            return outside.take(limit)
        }

        override suspend fun listAll(): List<PrefetchIndexEntity> = rows.sortedBy { it.lastAccessedAt }

        override suspend fun sumBytes(): Long {
            sumCalls++
            return rows.sumOf { it.sizeBytes }
        }

        override suspend fun deleteGeneration(
            serverId: String,
            bookId: String,
            resourcePath: String,
            variant: String,
            fetchedAt: Long,
        ): Int =
            removeCounting {
                it.serverId == serverId &&
                    it.bookId == bookId &&
                    it.resourcePath == resourcePath &&
                    it.variant == variant &&
                    it.fetchedAt == fetchedAt
            }

        override suspend fun deleteByBook(
            serverId: String,
            bookId: String,
        ): Int = removeCounting { it.serverId == serverId && it.bookId == bookId }

        override suspend fun deleteByServer(serverId: String): Int = removeCounting { it.serverId == serverId }

        private fun removeCounting(matches: (PrefetchIndexEntity) -> Boolean): Int {
            val before = rows.size
            rows.removeAll(matches)
            return before - rows.size
        }

        override suspend fun touchLastAccessedAt(
            serverId: String,
            bookId: String,
            resourcePath: String,
            variant: String,
            timestamp: Long,
        ) {
            touchCalls++
            val idx =
                rows.indexOfFirst {
                    it.serverId == serverId &&
                        it.bookId == bookId &&
                        it.resourcePath == resourcePath &&
                        it.variant == variant
                }
            if (idx >= 0) {
                rows[idx] = rows[idx].copy(lastAccessedAt = timestamp)
            }
        }
    }
}
