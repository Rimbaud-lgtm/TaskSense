package ai.tasksense.app

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import ai.tasksense.app.recognition.*
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File
import java.security.MessageDigest
import java.time.Instant

/** Uses only baseline-compatible API to seed v2, then verifies actual package overwrite v2→v3→Phase4. */
class Phase4UpgradeTest {
    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    @Test fun isolatedActualPackageUpgrade(){
        val arguments=InstrumentationRegistry.getArguments()
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val result=Bundle()
        try {runBlocking{
            val ctx=instrumentation.targetContext
            require(ctx.packageName=="ai.tasksense.app.upgrade.verification")
            val app=ctx.applicationContext as TaskSenseApp
            withTimeout(10000){app.settings.state.first{it.loaded}}
            val expected=arguments.getString("version")!!.toInt()
            @Suppress("DEPRECATION") val version=ctx.packageManager.getPackageInfo(ctx.packageName,0).versionCode
            check(version==expected)
            val snapshot=File(ctx.filesDir,"phase4-upgrade-snapshot.json")
            @Suppress("UNCHECKED_CAST")
            val settingsData=app.settings.javaClass.getDeclaredField("store").apply{isAccessible=true}.get(app.settings) as DataStore<Preferences>
            if(arguments.getString("upgradeAction")=="seed"){
                check(version==4)
                app.recognition.clear()
                app.settings.state.value.policy.allowedPackages.forEach{app.settings.setSource(it,false)}
                app.settings.setSource("fixture.upgrade.only",true);app.settings.setRetentionDays(30)
                app.settings.setLocalTextConsent(false);app.settings.setEnabled(true)
                withTimeout(10000){settingsData.data.first{p->p[booleanPreferencesKey("capture_enabled")]==true&&
                    p[intPreferencesKey("pending_retention_days")]==30&&p[stringSetPreferencesKey("allowed_packages")]==setOf("fixture.upgrade.only")}}
                val at=Instant.now();val raw=RawNotification("fixture.upgrade.only","upgrade-synthetic",at,at,"Asia/Shanghai",
                    text="请明天18点提交虚构升级报告；任务ID：UPGRADE-PH4-001",kind=SourceKind.DEBUG_FIXTURE)
                val obs=(NotificationNormalizer("self").normalize(raw,CapturePolicy(true,setOf(raw.packageName))) as NormalizationResult.Accepted).observation
                val parsed=RuleBasedExtractor().recognize(AnalysisInput(obs.observationId,obs.sourceMessageId,raw.packageName,raw.kind,
                    at,at,raw.timezone,raw.text))
                app.recognition.accept(obs,parsed){true};app.recognition.confirm(obs.observationId)
                val c=app.database.events().candidate(obs.observationId)!!
                val entity=app.database.events().canonicalFor(c.id)!!
                val data=mapOf("candidate" to c.id,"entity" to entity.id,"cipher_sha256" to sha(c.cipherPayload),
                    "review_count" to app.recognition.history(c.id).size,"links" to app.database.events().allLinks().size,
                    "schema" to app.database.openHelper.readableDatabase.version)
                snapshot.writeText(ResultCodec.gson.toJson(data))
                result.putString("stage","seed-phase2");result.putInt("schema",data["schema"] as Int)
            }else{
                val s=JsonParser.parseString(snapshot.readText()).asJsonObject
                val c=app.database.events().candidate(s["candidate"].asString)!!
                check(sha(c.cipherPayload)==s["cipher_sha256"].asString)
                check(app.database.events().canonical(s["entity"].asString)!=null)
                check(app.recognition.history(c.id).size==s["review_count"].asInt)
                check(app.database.events().allLinks().size==s["links"].asInt)
                val p=settingsData.data.first()
                check(p[booleanPreferencesKey("capture_enabled")]==true)
                check(p[intPreferencesKey("pending_retention_days")]==30)
                check(p[stringSetPreferencesKey("allowed_packages")]!!.contains("fixture.upgrade.only"))
                check(p[booleanPreferencesKey("local_text_consent_v1")]!=true)
                check(app.database.openHelper.readableDatabase.version==3)
                if(version==6){
                    check(p[booleanPreferencesKey("capture_scope_reviewed_v4")]==true)
                    check(p[stringSetPreferencesKey("capture_approved_packages_v4")]==setOf("fixture.upgrade.only"))
                    check(app.observations.capturePolicy.value.allowedPackages==setOf("fixture.upgrade.only"))
                }
                result.putString("stage",if(version==5)"phase2-to-phase3"else"phase3-to-phase4")
                result.putBoolean("data_and_review_preserved",true);result.putBoolean("settings_preserved",true)
                result.putInt("schema",3)
            }
            result.putString("status","PASS");result.putInt("version",version)
        };instrumentation.addResults(result)}catch(e:Exception){
            result.putString("status","FAIL");result.putString("error",e.javaClass.simpleName)
            instrumentation.addResults(result);throw e
        }
    }
}
