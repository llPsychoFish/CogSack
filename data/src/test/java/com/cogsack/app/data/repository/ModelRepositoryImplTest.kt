package com.cogsack.app.data.repository

import app.cash.turbine.test
import com.cogsack.app.core.time.Clock
import com.cogsack.app.data.db.ModelEntity
import com.cogsack.app.data.fake.FakeModelDao
import com.cogsack.app.data.model.ModelStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelRepositoryImplTest {

    private val dao = FakeModelDao()
    private var now = 1_000L
    private val repository = ModelRepositoryImpl(dao, Clock { now })

    private fun model(
        name: String = "tiny",
        lastUsedAt: Long = 0L,
        status: ModelStatus = ModelStatus.COMPLETE,
        downloaded: Long = 0L,
        total: Long = 0L
    ) = ModelEntity(
        path = "/models/$name.gguf",
        name = name,
        sizeBytes = 500L * 1024 * 1024,
        addedAt = 10L,
        lastUsedAt = lastUsedAt,
        downloadStatus = status.storage,
        downloadedBytes = downloaded,
        totalBytes = total
    )

    @Test
    fun putAppearsInTheObservedList() = runTest {
        repository.observeAll().test {
            assertEquals(emptyList<ModelEntity>(), awaitItem())

            repository.put(model("tiny"))

            assertEquals(listOf("tiny"), awaitItem().map { it.name })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun putReplacesTheRowWithTheSamePath() = runTest {
        repository.put(model("tiny"))
        repository.put(model("tiny").copy(sizeBytes = 42L))

        assertEquals(42L, repository.observeAll().first().single().sizeBytes)
    }

    @Test
    fun markingUsedMovesTheModelToTheFront() = runTest {
        repository.put(model("small", lastUsedAt = 0L))
        repository.put(model("big", lastUsedAt = 0L))

        now = 9_000L
        repository.markUsed("/models/small.gguf")

        val ordered = repository.observeAll().first()
        assertEquals("small", ordered.first().name)
        assertEquals(9_000L, ordered.first().lastUsedAt)
    }

    @Test
    fun downloadProgressIsVisibleThroughTheFlow() = runTest {
        repository.put(model("big", status = ModelStatus.DOWNLOADING))

        repository.updateDownload(
            path = "/models/big.gguf",
            status = ModelStatus.DOWNLOADING,
            downloadedBytes = 300L,
            totalBytes = 1_000L
        )

        val row = repository.get("/models/big.gguf")!!
        assertEquals(ModelStatus.DOWNLOADING.storage, row.downloadStatus)
        assertEquals(300L, row.downloadedBytes)
        assertEquals(1_000L, row.totalBytes)
    }

    @Test
    fun failureReasonIsStoredAndCleared() = runTest {
        repository.put(model("big", status = ModelStatus.DOWNLOADING))

        repository.updateDownload("/models/big.gguf", ModelStatus.FAILED, 10L, 100L, "HTTP 404")
        assertEquals("HTTP 404", repository.get("/models/big.gguf")!!.downloadError)

        repository.updateDownload("/models/big.gguf", ModelStatus.DOWNLOADING, 10L, 100L, null)
        assertEquals(null, repository.get("/models/big.gguf")!!.downloadError)
        assertTrue(repository.get("/models/big.gguf")!!.downloadStatus == ModelStatus.DOWNLOADING.storage)
    }

    @Test
    fun removeDeletesOnlyThatModel() = runTest {
        repository.put(model("a"))
        repository.put(model("b"))

        repository.remove("/models/a.gguf")

        assertEquals(listOf("b"), repository.all().map { it.name })
    }

    @Test
    fun unknownStoredStatusFallsBackToComplete() {
        assertEquals(ModelStatus.COMPLETE, ModelStatus.fromStorage("bogus"))
        assertEquals(ModelStatus.PAUSED, ModelStatus.fromStorage("paused"))
    }
}
