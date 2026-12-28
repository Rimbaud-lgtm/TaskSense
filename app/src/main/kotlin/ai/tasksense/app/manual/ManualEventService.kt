package ai.tasksense.app.manual

import ai.tasksense.app.fusion.FusionRepository
import ai.tasksense.core.manual.ManualEventDraft

/** Deliberately independent of notification extraction and its quality/admission policy. */
class ManualEventService(private val fusion: FusionRepository) {
    suspend fun save(drafts: List<ManualEventDraft>) = fusion.saveManualBatch(drafts)
}
