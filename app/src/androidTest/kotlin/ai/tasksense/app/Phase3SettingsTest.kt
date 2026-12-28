package ai.tasksense.app

import ai.tasksense.app.data.*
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
class Phase3SettingsTest {
    private val ctx get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scope:CoroutineScope
    private lateinit var file:File
    private val sources=(0 until 65).map{"fixture.source$it"}.toSet()
    @Before fun setup(){require(ctx.packageName.endsWith(".verification"));scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        file=File(ctx.cacheDir,"phase3-source-${UUID.randomUUID()}.preferences_pb")}
    @After fun close()=runBlocking{scope.coroutineContext[Job]?.cancelAndJoin();file.delete();Unit}
    private suspend fun store(legacy:Set<String>?=null,seen:Set<String>?=null):Pair<SettingsStore,androidx.datastore.core.DataStore<Preferences>> {
        val data=PreferenceDataStoreFactory.create(scope=scope,produceFile={file})
        if(legacy!=null||seen!=null)data.edit{p->legacy?.let{p[stringSetPreferencesKey("allowed_packages")]=it}
            seen?.let{p[stringSetPreferencesKey("source_defaults_seen_v3")]=it}}
        val observations=ObservationRepository("self",true,scope)
        val settings=SettingsStore(ctx,observations,scope,providedStore=data,sourceCatalog={sources})
        withTimeout(5000){settings.state.first{it.loaded}}
        return settings to data
    }
    @Test fun freshDefaultIncludesMoreThanThirtyButCaptureAndTextConsentStayOff()=runBlocking {
        val (settings,_)=store();assertEquals(sources,settings.state.value.policy.allowedPackages)
        assertFalse(settings.state.value.policy.enabled);assertFalse(settings.state.value.localTextConsent)
    }
    @Test fun upgradePreservesPreviouslySelectedAndDisabledSources()=runBlocking {
        val (settings,_)=store(setOf("fixture.source1"));assertEquals(setOf("fixture.source1"),settings.state.value.policy.allowedPackages)
    }
    @Test fun newSourceDefaultsOnAndRepeatedWritesDoNotRestoreAnExplicitlyDisabledSource()=runBlocking {
        val (settings,data)=store(setOf("fixture.source1"),sources-"fixture.source64")
        assertEquals(setOf("fixture.source1","fixture.source64"),settings.state.value.policy.allowedPackages)
        settings.setSource("fixture.source64",false);settings.confirmCaptureScopeAndEnable(settings.state.value.policy.allowedPackages)
        withTimeout(5000){data.data.first{it[stringSetPreferencesKey("allowed_packages")]==setOf("fixture.source1")&&it[booleanPreferencesKey("capture_enabled")]==true}}
        assertFalse("fixture.source64" in settings.state.value.policy.allowedPackages)
    }
    @Test fun oneClickAllOnAndOffPersistEntireCatalog()=runBlocking {
        val (settings,data)=store();settings.setAllSources(sources,false)
        withTimeout(5000){data.data.first{it[stringSetPreferencesKey("allowed_packages")]?.isEmpty()==true}}
        settings.setAllSources(sources,true)
        withTimeout(5000){data.data.first{it[stringSetPreferencesKey("allowed_packages")]==sources}}
        assertEquals(65,settings.state.value.policy.allowedPackages.size)
    }
}
