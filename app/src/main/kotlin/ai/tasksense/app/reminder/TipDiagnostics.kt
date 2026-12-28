package ai.tasksense.app.reminder

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Aggregate engineering counters only. No text, identities, deadline values or hashes are exported. */
data class TipStats(val candidateEvents:Int=0,val autoEvents:Int=0,val dispatched:Int=0,val suppressedDuplicate:Int=0,val posted:Int=0,val refused:Int=0)
class TipDiagnostics {
    private val data=MutableStateFlow(TipStats())
    val state=data.asStateFlow()
    @Synchronized fun update(change:(TipStats)->TipStats){data.value=change(data.value)}
}
