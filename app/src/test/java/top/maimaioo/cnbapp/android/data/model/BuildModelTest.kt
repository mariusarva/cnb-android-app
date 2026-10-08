package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class BuildModelTest {

    @Test
    fun displaysCamelCaseAndSnakeCaseBuildFields() {
        val camelCase = Json.decodeFromString<Build>(
            """{"sn":"1","pipelineName":"Android","createdAt":"2026-09-22","sourceRef":"main","commitTitle":"fix","durationMillis":1200}"""
        )
        assertEquals("Android", camelCase.displayTitle)
        assertEquals("main", camelCase.displayBranch)
        assertEquals("2026-09-22", camelCase.displayTime)
        assertEquals("2026-09-22", camelCase.displayCreatedAt)
        assertEquals(1200L, camelCase.displayDuration)

        val snakeCase = Json.decodeFromString<Build>(
            """{"sn":"2","pipeline_name":"Android","created_at":"2026-09-23","source_ref":"dev","commit_title":"fix"}"""
        )
        assertEquals("Android", snakeCase.displayTitle)
        assertEquals("dev", snakeCase.displayBranch)
        assertEquals("2026-09-23", snakeCase.displayTime)
        assertEquals("2026-09-23", snakeCase.displayCreatedAt)
        assertEquals("fix", snakeCase.displayCommitTitle)
    }

    @Test
    fun exposesCreatedStartedAndFinishedTimesWithoutMixingTheirMeanings() {
        val build = Json.decodeFromString<Build>(
            """{"sn":"3","createTime":"created","startedAt":"started","finishedAt":"finished"}"""
        )

        assertEquals("created", build.displayCreatedAt)
        assertEquals("started", build.displayStartedAt)
        assertEquals("finished", build.displayFinishedAt)
    }

    @Test
    fun usesPipelineStatusNameWhenHistoryHasNoPipelineName() {
        val build = Json.decodeFromString<Build>(
            """{"sn":"1","status":"running","pipelinesStatus":{"p1":{"name":"assemble","status":"running"}}}"""
        )

        assertEquals("assemble", build.displayPipelineName)
    }
}
