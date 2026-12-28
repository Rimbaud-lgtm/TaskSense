package ai.tasksense.app.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.core.DataStore
import ai.tasksense.core.CapturePolicy
import ai.tasksense.app.diagnostics.installedSources
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

private val Context.captureSettings by preferencesDataStore("capture_settings")
data class LocalSettings(
    val loaded:Boolean=false,val policy:CapturePolicy=CapturePolicy(),val storageError:Boolean=false,
    val localTextConsent:Boolean=false,val retentionDays:Int=7,
    val scopeReviewed:Boolean=false,val approvedCapturePackages:Set<String> = emptySet(),
) {
    val pendingCapturePackages get()=policy.allowedPackages-approvedCapturePackages
    val effectivePolicy get()=CapturePolicy(policy.enabled&&scopeReviewed,policy.allowedPackages.intersect(approvedCapturePackages))
}
class SettingsStore(context:Context,private val repository:ObservationRepository,scope:CoroutineScope,
    private val onConsentRevoked:()->Unit={},providedStore:DataStore<Preferences>?=null,
    private val sourceCatalog:()->Set<String> = {installedSources(context).map{it.packageName}.toSet()}) {
    private val store=providedStore?:context.captureSettings
    private val enabled=booleanPreferencesKey("capture_enabled")
    private val packages=stringSetPreferencesKey("allowed_packages")
    private val consent=booleanPreferencesKey("local_text_consent_v1")
    private val retention=intPreferencesKey("pending_retention_days")
    private val seen=stringSetPreferencesKey("source_defaults_seen_v3")
    private val reviewed=booleanPreferencesKey("capture_scope_reviewed_v4")
    private val approved=stringSetPreferencesKey("capture_approved_packages_v4")
    private val gate=Any()
    private val writes=Channel<LocalSettings>(Channel.CONFLATED)
    private val _state=MutableStateFlow(LocalSettings())
    val state=_state.asStateFlow()
    init {
        scope.launch(Dispatchers.IO) {
            try {
                val visible=sourceCatalog()
                store.edit { prefs->
                    // Preserve an enabled legacy scope before adding newly visible applications.
                    if(prefs[reviewed]==null){
                        val legacy=prefs[packages]
                        val wasReviewed=prefs[enabled]==true&&legacy!=null
                        prefs[reviewed]=wasReviewed;prefs[approved]=if(wasReviewed)legacy.orEmpty()else emptySet()
                        if(!wasReviewed)prefs[enabled]=false
                    }
                    val previous=prefs[seen]
                    if(previous==null){
                        // Existing selections survive upgrade. A fresh setup enables the complete visible catalog.
                        if(prefs[packages]==null)prefs[packages]=visible
                        prefs[seen]=visible
                    } else {
                        prefs[packages]=prefs[packages].orEmpty()+(visible-previous)
                        prefs[seen]=previous+visible
                    }
                }
                val preferences=store.data.first()
                synchronized(gate) {
                    val initial=LocalSettings(true,CapturePolicy(preferences[enabled]?:false,preferences[packages]?:emptySet()),
                        localTextConsent=preferences[consent]?:false,
                        retentionDays=(preferences[retention]?:7).takeIf{it in setOf(1,7,30)}?:7,
                        scopeReviewed=preferences[reviewed]?:false,approvedCapturePackages=preferences[approved].orEmpty())
                    repository.updatePolicy(initial.effectivePolicy)
                    _state.value=initial
                }
                for(next in writes)store.edit {
                    it[enabled]=next.policy.enabled;it[packages]=next.policy.allowedPackages
                    it[consent]=next.localTextConsent;it[retention]=next.retentionDays
                    it[reviewed]=next.scopeReviewed;it[approved]=next.approvedCapturePackages
                }
            } catch(_:IOException) {
                synchronized(gate){
                    repository.invalidateProcessing()
                    repository.updatePolicy(CapturePolicy())
                    _state.value=_state.value.copy(loaded=true,storageError=true,localTextConsent=false)
                }
                onConsentRevoked()
            }
        }
    }
    private fun update(change:(LocalSettings)->LocalSettings)=synchronized(gate){
        val old=_state.value
        if(!old.loaded||old.storageError)return@synchronized
        val next=change(old)
        if(old.localTextConsent!=next.localTextConsent)repository.invalidateProcessing()
        repository.updatePolicy(next.effectivePolicy)
        _state.value=next
        writes.trySend(next)
        if(old.localTextConsent&&!next.localTextConsent)onConsentRevoked()
    }
    fun setEnabled(value:Boolean)=update{
        if(value&&(!it.scopeReviewed||it.pendingCapturePackages.isNotEmpty()))it else it.copy(policy=it.policy.copy(enabled=value))
    }
    fun confirmCaptureScopeAndEnable(expectedPackages:Set<String>)=update{
        require(expectedPackages==it.policy.allowedPackages){"Source selection changed; review the new scope"}
        it.copy(policy=it.policy.copy(enabled=true),scopeReviewed=true,approvedCapturePackages=expectedPackages)
    }
    fun setSource(packageName:String,value:Boolean)=update{
        it.copy(policy=it.policy.copy(allowedPackages=if(value)it.policy.allowedPackages+packageName else it.policy.allowedPackages-packageName))
    }
    fun setAllSources(visible:Set<String>,value:Boolean)=update{
        it.copy(policy=it.policy.copy(allowedPackages=if(value)it.policy.allowedPackages+visible else it.policy.allowedPackages-visible))
    }
    fun setLocalTextConsent(value:Boolean)=update{it.copy(localTextConsent=value)}
    fun setRetentionDays(value:Int){require(value in setOf(1,7,30));update{it.copy(retentionDays=value)}}
}
