package ai.tasksense.app

import ai.tasksense.app.fixture.DiagnosticFixtures
import ai.tasksense.core.*
import org.junit.Assert.*
import org.junit.Test

class FixtureTest {
    @Test fun debugFixturesNormalizeWithExplicitSyntheticProvenance() {
        assertTrue(DiagnosticFixtures.enabled)
        assertEquals(10, DiagnosticFixtures.samples.size)
        val normalizer = NotificationNormalizer("ai.tasksense.app.debug")
        DiagnosticFixtures.samples.forEach { sample ->
            val result = normalizer.normalize(sample.input, CapturePolicy())
            assertTrue(result is NormalizationResult.Accepted)
            val obs = (result as NormalizationResult.Accepted).observation
            assertEquals(SourceKind.DEBUG_FIXTURE, obs.sourceKind)
            assertTrue(obs.sourcePackage.startsWith("fixture."))
            assertTrue(obs.fixtureLabel!!.startsWith("模拟"))
            assertNotNull(obs.bodyPreview)
            assertEquals(ProcessingState.OBSERVED_ONLY, obs.processingState)
        }
    }
    @Test fun debugInjectorUsesObservationSinkAndRejectsUnknownId() {
        val inputs = mutableListOf<RawNotification>()
        val sink = object : ObservationSink { override fun enqueue(input: RawNotification): Boolean { inputs += input; return true } }
        assertTrue(DiagnosticFixtures.inject("wechat_task", sink))
        assertFalse(DiagnosticFixtures.inject("missing_fixture_id", sink))
        assertEquals(1, inputs.size)
        assertEquals(SourceKind.DEBUG_FIXTURE, inputs.single().kind)
    }
}
