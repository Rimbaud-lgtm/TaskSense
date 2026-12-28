package ai.tasksense.app.data

import ai.tasksense.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CaptureDiagnostics(
    val listener: ListenerState = ListenerState.NOT_CONNECTED,
    val acceptedReal: Int = 0, val acceptedFixture: Int = 0,
    val duplicate: Int = 0, val excluded: Int = 0,
    val queueDropped: Int = 0, val mappingErrors: Int = 0,
    val listenerConnects: Int = 0, val listenerDisconnects: Int = 0,
    val accessRevocations: Int = 0,
    val analysisErrors: Int = 0,
)
/** Only aggregate counters for the explicitly audited installed source; no text or keys. */
data class WechatCaptureStats(
    val postedCallbacks: Int = 0, val removedCallbacks: Int = 0,
    val pausedCallbacks: Int = 0, val sourceOffCallbacks: Int = 0,
    val accessDeniedCallbacks: Int = 0, val disconnectedCallbacks: Int = 0,
    val mappedPosts: Int = 0, val readablePosts: Int = 0,
    val titlePosts: Int = 0, val textPosts: Int = 0,
    val bigTextPosts: Int = 0, val messagingPosts: Int = 0, val summaryPosts: Int = 0,
    val added: Int = 0, val updated: Int = 0, val removed: Int = 0,
    val duplicates: Int = 0, val sensitiveFiltered: Int = 0,
    val oversizedFiltered: Int = 0, val unknownRemovals: Int = 0,
    val queueDropped: Int = 0, val invalidatedQueued: Int = 0, val mappingErrors: Int = 0,
)
data class DiagnosticSnapshot(
    val notificationAccess: Boolean, val policy: CapturePolicy,
    val diagnostics: CaptureDiagnostics, val wechat: WechatCaptureStats,
    val observations: List<SourceObservation>, val clearSequence: Long,
)
class ObservationRepository(
    private val ownPackage: String,
    private val allowFixtures: Boolean,
    scope: CoroutineScope,
    workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val permissionCheck: (() -> Boolean)? = null,
    private val recognitionSink: (suspend (RawNotification, SourceObservation, () -> Boolean) -> Unit)? = null,
) : ObservationSink {
    private data class Envelope(val generation: Long, val input: RawNotification)
    private val gate = Any()
    private val normalizer = NotificationNormalizer(ownPackage)
    private val queue = Channel<Envelope>(64)
    private var generation = 0L
    private var clearSequence = 0L
    private var lastClearGeneration = 0L
    private var notificationAccess = false
    private var policy = CapturePolicy()
    private val _policy = MutableStateFlow(policy)
    val capturePolicy = _policy.asStateFlow()
    private val _observations = MutableStateFlow<List<SourceObservation>>(emptyList())
    val observations = _observations.asStateFlow()
    private val _diagnostics = MutableStateFlow(CaptureDiagnostics())
    val diagnostics = _diagnostics.asStateFlow()
    private val _wechat = MutableStateFlow(WechatCaptureStats())
    val wechat = _wechat.asStateFlow()

    init {
        scope.launch(workerDispatcher) {
            for (envelope in queue) {
                val raw = envelope.input
                var acceptedObservation: SourceObservation? = null
                synchronized(gate) {
                if (raw.kind == SourceKind.SYSTEM_NOTIFICATION && permissionCheck?.invoke() == false)
                    setNotificationAccess(false)
                if (envelope.generation != generation) {
                    if (envelope.generation >= lastClearGeneration && raw.kind == SourceKind.SYSTEM_NOTIFICATION && raw.packageName == "com.tencent.mm")
                        _wechat.value = _wechat.value.copy(invalidatedQueued = _wechat.value.invalidatedQueued + 1)
                    return@synchronized
                }
                when (val result = normalizer.normalize(raw, policy)) {
                    is NormalizationResult.Accepted -> {
                        val obs = result.observation
                        acceptedObservation = obs
                        _observations.value = (_observations.value + obs).takeLast(100)
                        _diagnostics.value = if (obs.sourceKind == SourceKind.SYSTEM_NOTIFICATION)
                            _diagnostics.value.copy(acceptedReal = _diagnostics.value.acceptedReal + 1)
                        else _diagnostics.value.copy(acceptedFixture = _diagnostics.value.acceptedFixture + 1)
                        if (raw.kind == SourceKind.SYSTEM_NOTIFICATION && raw.packageName == "com.tencent.mm") {
                            val count = _wechat.value
                            _wechat.value = when(obs.change) {
                                ObservationChange.ADDED -> count.copy(added = count.added + 1)
                                ObservationChange.UPDATED -> count.copy(updated = count.updated + 1)
                                ObservationChange.REMOVED -> count.copy(removed = count.removed + 1)
                            }
                        }
                    }
                    is NormalizationResult.Rejected -> {
                        _diagnostics.value = if (result.reason == Rejection.DUPLICATE)
                            _diagnostics.value.copy(duplicate = _diagnostics.value.duplicate + 1)
                        else _diagnostics.value.copy(excluded = _diagnostics.value.excluded + 1)
                        if (raw.kind == SourceKind.SYSTEM_NOTIFICATION && raw.packageName == "com.tencent.mm") {
                            val count = _wechat.value
                            _wechat.value = when(result.reason) {
                                Rejection.DUPLICATE -> count.copy(duplicates = count.duplicates + 1)
                                Rejection.SENSITIVE -> count.copy(sensitiveFiltered = count.sensitiveFiltered + 1)
                                Rejection.OVERSIZED -> count.copy(oversizedFiltered = count.oversizedFiltered + 1)
                                Rejection.UNKNOWN_REMOVAL -> count.copy(unknownRemovals = count.unknownRemovals + 1)
                                else -> count
                            }
                        }
                    }
                }
                }
                val accepted = acceptedObservation
                if (accepted != null && raw.action == CaptureAction.POSTED) {
                    try {
                        recognitionSink?.invoke(raw, accepted) {
                            synchronized(gate) {
                                envelope.generation == generation &&
                                    (if(raw.kind == SourceKind.DEBUG_FIXTURE) allowFixtures else
                                        canCaptureLocked(raw.packageName) && permissionCheck?.invoke() != false)
                            }
                        }
                    } catch(cancelled: CancellationException) { throw cancelled }
                    catch(_: Exception) { synchronized(gate) {
                        _diagnostics.value = _diagnostics.value.copy(analysisErrors = _diagnostics.value.analysisErrors + 1)
                    } }
                }
            }
        }
    }
    private fun canCaptureLocked(packageName: String) = notificationAccess &&
        _diagnostics.value.listener == ListenerState.CONNECTED && policy.enabled &&
        packageName != ownPackage && packageName in policy.allowedPackages
    fun canCapture(packageName: String): Boolean = synchronized(gate) { canCaptureLocked(packageName) }

    /** Called before mapping; disabled source payloads never enter the input queue. */
    fun admitCallback(packageName: String, action: CaptureAction, actualAccess: Boolean): Boolean = synchronized(gate) {
        setNotificationAccess(actualAccess)
        if (packageName == ownPackage) return false
        if (packageName == "com.tencent.mm") {
            var count = _wechat.value
            count = if (action == CaptureAction.POSTED) count.copy(postedCallbacks = count.postedCallbacks + 1)
            else count.copy(removedCallbacks = count.removedCallbacks + 1)
            _wechat.value = when {
                !notificationAccess -> count.copy(accessDeniedCallbacks = count.accessDeniedCallbacks + 1)
                _diagnostics.value.listener != ListenerState.CONNECTED -> count.copy(disconnectedCallbacks = count.disconnectedCallbacks + 1)
                !policy.enabled -> count.copy(pausedCallbacks = count.pausedCallbacks + 1)
                packageName !in policy.allowedPackages -> count.copy(sourceOffCallbacks = count.sourceOffCallbacks + 1)
                else -> count
            }
        }
        canCaptureLocked(packageName)
    }
    override fun enqueue(input: RawNotification): Boolean = synchronized(gate) {
        if (input.kind == SourceKind.DEBUG_FIXTURE && !allowFixtures) return false
        if (input.kind == SourceKind.SYSTEM_NOTIFICATION && !canCaptureLocked(input.packageName)) return false
        if (input.kind == SourceKind.SYSTEM_NOTIFICATION && input.packageName == "com.tencent.mm" && input.action == CaptureAction.POSTED) {
            val count = _wechat.value
            val readable = input.messages.any { !it.text.isNullOrBlank() } || !input.bigText.isNullOrBlank() ||
                !input.text.isNullOrBlank() || input.textLines.any(String::isNotBlank)
            _wechat.value = count.copy(
                mappedPosts = count.mappedPosts + 1,
                readablePosts = count.readablePosts + if(readable) 1 else 0,
                titlePosts = count.titlePosts + if(!input.title.isNullOrBlank()) 1 else 0,
                textPosts = count.textPosts + if(!input.text.isNullOrBlank()) 1 else 0,
                bigTextPosts = count.bigTextPosts + if(!input.bigText.isNullOrBlank()) 1 else 0,
                messagingPosts = count.messagingPosts + if(input.messages.isNotEmpty()) 1 else 0,
                summaryPosts = count.summaryPosts + if(input.isGroupSummary) 1 else 0,
            )
        }
        val success = queue.trySend(Envelope(generation, input)).isSuccess
        if (!success) {
            _diagnostics.value = _diagnostics.value.copy(queueDropped = _diagnostics.value.queueDropped + 1)
            if (input.kind == SourceKind.SYSTEM_NOTIFICATION && input.packageName == "com.tencent.mm")
                _wechat.value = _wechat.value.copy(queueDropped = _wechat.value.queueDropped + 1)
        }
        success
    }
    fun updatePolicy(next: CapturePolicy) = synchronized(gate) {
        if (next == policy) return@synchronized
        generation++
        val removedPackages = if (!next.enabled) policy.allowedPackages
            else policy.allowedPackages - next.allowedPackages
        removedPackages.forEach(normalizer::forgetPackage)
        policy = next
        _policy.value = next
        _observations.value = _observations.value.filter {
            it.sourceKind == SourceKind.DEBUG_FIXTURE || (next.enabled && it.sourcePackage in next.allowedPackages)
        }
    }
    fun setNotificationAccess(granted: Boolean) = synchronized(gate) {
        if (granted == notificationAccess) return@synchronized
        notificationAccess = granted
        if (!granted) {
            generation++
            policy.allowedPackages.forEach(normalizer::forgetPackage)
            _observations.value = _observations.value.filter { it.sourceKind == SourceKind.DEBUG_FIXTURE }
            _diagnostics.value = _diagnostics.value.copy(
                accessRevocations = _diagnostics.value.accessRevocations + 1)
            listenerState(ListenerState.DISCONNECTED)
        }
    }
    fun clear() = synchronized(gate) {
        generation++
        clearSequence++
        lastClearGeneration = generation
        while (queue.tryReceive().isSuccess) { /* Release queued payloads on clear. */ }
        normalizer.clear()
        _observations.value = emptyList()
        _diagnostics.value = CaptureDiagnostics(listener = _diagnostics.value.listener)
        _wechat.value = WechatCaptureStats()
    }
    fun invalidateProcessing() = synchronized(gate) { generation++ }
    fun listenerState(value: ListenerState) = synchronized(gate) {
        val old = _diagnostics.value
        if (value == old.listener) return@synchronized
        if (value != ListenerState.CONNECTED) generation++
        _diagnostics.value = old.copy(
            listener = value,
            listenerConnects = old.listenerConnects + if(value == ListenerState.CONNECTED) 1 else 0,
            listenerDisconnects = old.listenerDisconnects + if(value == ListenerState.DISCONNECTED) 1 else 0,
        )
    }
    fun mappingError(packageName: String? = null) = synchronized(gate) {
        _diagnostics.value = _diagnostics.value.copy(mappingErrors = _diagnostics.value.mappingErrors + 1)
        if (packageName == "com.tencent.mm") _wechat.value = _wechat.value.copy(mappingErrors = _wechat.value.mappingErrors + 1)
    }
    fun accessRevoked() { setNotificationAccess(false) }
    fun diagnosticSnapshot(): DiagnosticSnapshot = synchronized(gate) {
        DiagnosticSnapshot(notificationAccess, policy, _diagnostics.value, _wechat.value,
            _observations.value.toList(), clearSequence)
    }
}
