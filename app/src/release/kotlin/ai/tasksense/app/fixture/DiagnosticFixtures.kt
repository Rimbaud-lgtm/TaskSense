package ai.tasksense.app.fixture

import ai.tasksense.core.*

data class FixtureSpec(val id: String, val label: String, val input: RawNotification)
object DiagnosticFixtures {
    const val enabled = false
    val samples: List<FixtureSpec> = emptyList()
    val fusionSamples: List<FixtureSpec> = emptyList()
    fun injectFusion(@Suppress("UNUSED_PARAMETER") id:String,@Suppress("UNUSED_PARAMETER") sink:ObservationSink):Boolean=false
    fun inject(@Suppress("UNUSED_PARAMETER") id: String, @Suppress("UNUSED_PARAMETER") sink: ObservationSink): Boolean = false
}
