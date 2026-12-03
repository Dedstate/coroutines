package lab.proof

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import lab.fixed.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ImportTest {
    private val done = ImportProgress(ImportStatus.DONE, 3, 24)
    private val partial = ImportProgress(ImportStatus.WORKING, 1, 12)

    @Test
    fun loadOnePage() = runBlocking {
        val client = PageClient()
        assertEquals(Page(listOf(FileEntry("src/Parser.kt", 7), FileEntry("logo.svg", 40), FileEntry("src/Report.kt", 5)), 3), client.loadPage(2))
        assertEquals(listOf(2), client.requestedPages)
    }

    @Test
    fun coldFlow() = runBlocking {
        val client = PageClient()
        val flow = client.files()
        assertTrue(client.requestedPages.isEmpty())
        assertEquals(7, flow.toList().size)
        assertEquals(7, flow.toList().size)
        assertEquals(listOf(1, 2, 3, 1, 2, 3), client.requestedPages)
    }

    @Test
    fun limit() = runBlocking {
        val client = PageClient()
        val job = FileImport(client, "kt", 3)
        job.run()
        assertEquals(done, job.progress.value)
        assertEquals(listOf(1, 2), client.requestedPages)
    }

    @Test
    fun noMatches() = runBlocking {
        val client = PageClient()
        val job = FileImport(client, "java", 3)
        job.run()
        assertEquals(ImportProgress(ImportStatus.DONE), job.progress.value)
        assertEquals(listOf(1, 2, 3), client.requestedPages)
    }

    @Test
    fun lateObserver() = runBlocking {
        val client = PageClient()
        val gate = PageGate().also { client.secondGate = it }
        val job = FileImport(client, "kt", 3)
        val worker = launch { job.run() }
        withTimeout(5000) { gate.started.await() }
        assertEquals(partial, job.progress.first())
        gate.release.complete(Unit)
        worker.join()
        assertEquals(done, job.progress.value)
        assertEquals(listOf(1, 2), client.requestedPages)
    }

    @Test
    fun failure() = runBlocking {
        val client = PageClient().apply { failSecond = true }
        val job = FileImport(client, "kt", 3)
        job.run()
        assertEquals(ImportProgress(ImportStatus.ERROR, 1, 12, 2), job.progress.value)
        assertEquals(listOf(1, 2), client.requestedPages)
    }

    @Test
    fun cancellation() = runBlocking {
        val client = PageClient()
        val gate = PageGate().also { client.secondGate = it }
        val job = FileImport(client, "kt", 3)
        val worker = launch { job.run() }
        withTimeout(5000) { gate.started.await() }
        worker.cancelAndJoin()
        assertTrue(worker.isCancelled)
        assertEquals(ImportProgress(ImportStatus.CANCELLED, 1, 12), job.progress.value)
        assertEquals(listOf(1, 2), client.requestedPages)
        client.secondGate = null
        val restarted = job.restart()
        restarted.run()
        assertEquals(done, restarted.progress.value)
        assertEquals(listOf(1, 2, 1, 2), client.requestedPages)
    }

    @Test
    fun resume() = runBlocking {
        val client = PageClient().apply { failSecond = true }
        val job = FileImport(client, "kt", 3)
        job.run()
        val progress = job.progress
        client.failSecond = false
        job.resume()
        assertSame(progress, job.progress)
        assertEquals(done, job.progress.value)
        assertEquals(listOf(1, 2, 2), client.requestedPages)
    }

    @Test
    fun restart() = runBlocking {
        val client = PageClient().apply { failSecond = true }
        val first = FileImport(client, "kt", 3)
        first.run()
        client.failSecond = false
        val second = first.restart()
        assertEquals(ImportProgress(ImportStatus.WORKING), second.progress.value)
        second.run()
        assertEquals(done, second.progress.value)
        assertEquals(listOf(1, 2, 1, 2), client.requestedPages)
    }

    @Test
    fun fewerThanLimit() = runBlocking {
        val client = PageClient(mapOf(
            1 to Page(listOf(FileEntry("a.kt", 4)), 2),
            2 to Page(listOf(FileEntry("b.md", 5)), 3),
            3 to Page(listOf(FileEntry("c.kt", 8)), null)
        ))
        val job = FileImport(client, "kt", 3)
        job.run()
        assertEquals(ImportProgress(ImportStatus.DONE, 2, 12), job.progress.value)
        assertEquals(listOf(1, 2, 3), client.requestedPages)
    }
}
