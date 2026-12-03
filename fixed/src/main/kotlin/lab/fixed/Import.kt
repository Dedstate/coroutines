package lab.fixed

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*

data class FileEntry(val path: String, val lines: Int)
data class Page(val files: List<FileEntry>, val next: Int?)
class PageException(val number: Int) : Exception("Cannot load page $number")
class PageGate {
    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
}

class PageClient(private val pages: Map<Int, Page> = mapOf(
    1 to Page(listOf(FileEntry("README.md", 30), FileEntry("src/Main.kt", 12)), 2),
    2 to Page(listOf(FileEntry("src/Parser.kt", 7), FileEntry("logo.svg", 40), FileEntry("src/Report.kt", 5)), 3),
    3 to Page(listOf(FileEntry("src/Cache.kt", 9), FileEntry("notes.txt", 4)), null)
)) {
    val requestedPages = mutableListOf<Int>()
    var failSecond = false
    var secondGate: PageGate? = null

    suspend fun loadPage(number: Int): Page {
        requestedPages.add(number)
        if (number == 2) {
            if (failSecond) throw PageException(number)
            secondGate?.let {
                it.started.complete(Unit)
                it.release.await()
            }
        }
        return pages.getValue(number)
    }

    fun files(start: Int = 1): Flow<FileEntry> = flow {
        var number: Int? = start
        while (number != null) {
            val page = loadPage(number)
            for (file in page.files) emit(file)
            number = page.next
        }
    }
}

enum class ImportStatus { WORKING, DONE, ERROR, CANCELLED }
data class ImportProgress(
    val status: ImportStatus,
    val files: Int = 0,
    val lines: Long = 0,
    val failedPage: Int? = null
)

class FileImport(private val client: PageClient, private val extension: String, private val limit: Int) {
    init { require(limit > 0) }
    private val indexer = Indexer()
    private val state = MutableStateFlow(ImportProgress(ImportStatus.WORKING))
    val progress: StateFlow<ImportProgress> = state.asStateFlow()
    private var started = false

    private fun publish(status: ImportStatus, failedPage: Int? = null) {
        val stats = indexer.snapshot()
        state.value = ImportProgress(status, stats.filesByExtension.values.sum(), stats.totalLines, failedPage)
    }

    suspend fun run() {
        check(!started) { "Use resume or create a new import" }
        started = true
        collectFrom(1)
    }

    suspend fun resume() {
        val current = progress.value
        check(current.status == ImportStatus.ERROR)
        collectFrom(requireNotNull(current.failedPage))
    }

    fun restart(): FileImport = FileImport(client, extension, limit)

    private suspend fun collectFrom(page: Int) {
        publish(ImportStatus.WORKING)
        try {
            currentCoroutineContext().ensureActive()
            client.files(page)
                .filter { it.path.substringAfterLast('.', "") == extension }
                .take(limit - progress.value.files)
                .collect {
                    currentCoroutineContext().ensureActive()
                    indexer.record(it.path, it.lines)
                    publish(ImportStatus.WORKING)
                }
            currentCoroutineContext().ensureActive()
            publish(ImportStatus.DONE)
        } catch (e: CancellationException) {
            publish(ImportStatus.CANCELLED)
            throw e
        } catch (e: PageException) {
            publish(ImportStatus.ERROR, e.number)
        }
    }
}
