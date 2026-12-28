package ai.tasksense.app

import ai.tasksense.app.data.*
import ai.tasksense.core.*
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class Phase4ScopeTest {
    private val ctx get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scope:CoroutineScope
    private lateinit var file:File
    private lateinit var observations:ObservationRepository
    private val catalog=setOf("fixture.scope.old","fixture.scope.new")
    @Before fun setup(){require(ctx.packageName.endsWith(".verification"));scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        file=File(ctx.cacheDir,"phase4-scope-${UUID.randomUUID()}.preferences_pb");observations=ObservationRepository("self",true,scope)}
    @After fun close()=runBlocking{scope.coroutineContext[Job]?.cancelAndJoin();file.delete();Unit}
    private suspend fun settings(seed:suspend (DataStore<Preferences>)->Unit={}):Pair<SettingsStore,DataStore<Preferences>>{
        val data=PreferenceDataStoreFactory.create(scope=scope,produceFile={file});seed(data)
        val settings=SettingsStore(ctx,observations,scope,providedStore=data,sourceCatalog={catalog})
        withTimeout(5000){settings.state.first{it.loaded}};return settings to data
    }
    @Test fun defaultAllSelectedDoesNotEnableCaptureOrTextConsent()=runBlocking{
        val (settings,_)=settings();assertEquals(catalog,settings.state.value.policy.allowedPackages)
        settings.setEnabled(true);assertFalse(settings.state.value.policy.enabled);assertFalse(observations.capturePolicy.value.enabled)
        settings.setLocalTextConsent(true);assertFalse(observations.capturePolicy.value.enabled)
        settings.confirmCaptureScopeAndEnable(catalog);assertEquals(catalog,observations.capturePolicy.value.allowedPackages)
        assertTrue(observations.capturePolicy.value.enabled)
    }
    @Test fun newInstalledAppIsSelectedButNotAdmittedToLegacyRunningScope()=runBlocking{
        val (settings,data)=settings{it.edit{p->
            p[booleanPreferencesKey("capture_enabled")]=true;p[stringSetPreferencesKey("allowed_packages")]=setOf("fixture.scope.old")
            p[stringSetPreferencesKey("source_defaults_seen_v3")]=setOf("fixture.scope.old")}}
        assertTrue(settings.state.value.policy.enabled);assertEquals(catalog,settings.state.value.policy.allowedPackages)
        assertEquals(setOf("fixture.scope.old"),observations.capturePolicy.value.allowedPackages)
        assertEquals(setOf("fixture.scope.new"),settings.state.value.pendingCapturePackages)
        settings.confirmCaptureScopeAndEnable(catalog)
        withTimeout(5000){data.data.first{it[stringSetPreferencesKey("capture_approved_packages_v4")]==catalog}}
        assertEquals(catalog,observations.capturePolicy.value.allowedPackages)
    }
    @Test fun closingSourceAndPauseImmediatelyRestrictEffectivePolicy()=runBlocking{
        val (settings,_)=settings();settings.confirmCaptureScopeAndEnable(catalog)
        settings.setSource("fixture.scope.old",false);assertEquals(setOf("fixture.scope.new"),observations.capturePolicy.value.allowedPackages)
        settings.setEnabled(false);assertFalse(observations.capturePolicy.value.enabled)
        settings.setEnabled(true);assertTrue(observations.capturePolicy.value.enabled)
        assertFalse(settings.state.value.localTextConsent)
    }
    @Test fun staleScopeApprovalCannotAdmitNewSelections()=runBlocking{
        val (settings,_)=settings();settings.setSource("fixture.scope.new",false)
        try{settings.confirmCaptureScopeAndEnable(catalog);fail("Stale scope must be rejected")}catch(_:IllegalArgumentException){}
        assertFalse(observations.capturePolicy.value.enabled)
        settings.confirmCaptureScopeAndEnable(setOf("fixture.scope.old"));settings.setSource("fixture.scope.new",true)
        assertEquals(setOf("fixture.scope.old"),observations.capturePolicy.value.allowedPackages)
    }
}
