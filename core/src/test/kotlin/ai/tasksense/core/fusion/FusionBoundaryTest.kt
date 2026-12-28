package ai.tasksense.core.fusion

import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class FusionBoundaryTest {
    private fun parcel(id:String,status:LogisticsStatus,at:String,kind:SourceKind=SourceKind.DEBUG_FIXTURE)=RecognitionResult(
        observationId=id,sourceMessageId=id,sourcePackage="fixture.$id",sourceKind=kind,
        originalMessageTime=Instant.parse(at),receivedAt=Instant.parse("2026-10-08T10:00:00Z"),
        timezone="Asia/Shanghai",classification=Classification.PARCEL,
        event=RecognizedEvent(EntityType.PARCEL,EventIntent.CREATE,"示例包裹",
            parcel=ParcelFields("顺丰","DEMO123456789012",status=status)),businessTime=Instant.parse(at))
    @Test fun lateArrivalOfEarlierStatusDoesNotOverwriteCurrentPickup(){
        val a=parcel("a",LogisticsStatus.AT_STATION,"2026-10-08T04:00:00Z")
        val b=parcel("b",LogisticsStatus.IN_TRANSIT,"2026-10-08T02:00:00Z")
        val e=EntityProjector.project("e",EntityType.PARCEL,listOf(FusionMember("a",a,Instant.EPOCH),FusionMember("b",b,Instant.EPOCH)),1)
        assertEquals(LogisticsStatus.AT_STATION,e.event.parcel?.status);assertTrue(e.pickupRequired)
        assertEquals(listOf("b","a"),e.timeline.map{it.candidateId})
    }
    @Test fun stationAndSignedAreNeverPersonCollected(){
        val a=parcel("a",LogisticsStatus.AT_STATION,"2026-10-08T02:00:00Z")
        val b=parcel("b",LogisticsStatus.SIGNED,"2026-10-08T04:00:00Z")
        val e=EntityProjector.project("e",EntityType.PARCEL,listOf(FusionMember("a",a,Instant.EPOCH),FusionMember("b",b,Instant.EPOCH)),1)
        assertTrue(e.pickupRequired);assertNotEquals(LogisticsStatus.COLLECTED,e.event.parcel?.status)
    }
    @Test fun fullTrackingConflictsAreNotSemanticCandidates(){
        val a=parcel("a",LogisticsStatus.SHIPPED,"2026-10-08T02:00:00Z")
        val b=parcel("b",LogisticsStatus.SHIPPED,"2026-10-08T03:00:00Z").copy(event=a.event!!.copy(
            parcel=a.event!!.parcel!!.copy(trackingNumber="DEMO999999789012")))
        val e=EntityProjector.project("e",EntityType.PARCEL,listOf(FusionMember("a",a,Instant.EPOCH)),1)
        assertEquals(MatchDecision.NEW,FusionEngine().propose(b,listOf(e)).decision)
    }
    @Test fun sourceKindIsolationPreventsDemoMergingWithRealData(){
        val a=parcel("a",LogisticsStatus.SHIPPED,"2026-10-08T02:00:00Z")
        val e=EntityProjector.project("e",EntityType.PARCEL,listOf(FusionMember("a",a,Instant.EPOCH)),1)
        val real=parcel("real",LogisticsStatus.SHIPPED,"2026-10-08T03:00:00Z",SourceKind.SYSTEM_NOTIFICATION)
        assertEquals(MatchDecision.NEW,FusionEngine().propose(real,listOf(e)).decision)
    }
    @Test fun sameBusinessTimeConflictsArePendingDespiteExactId(){
        val a=parcel("a",LogisticsStatus.SHIPPED,"2026-10-08T02:00:00Z")
        val b=parcel("b",LogisticsStatus.COLLECTED,"2026-10-08T02:00:00Z")
        val e=EntityProjector.project("e",EntityType.PARCEL,listOf(FusionMember("a",a,Instant.EPOCH)),1)
        val proposal=FusionEngine().propose(b,listOf(e))
        assertEquals(MatchDecision.POSSIBLE,proposal.decision);assertTrue(proposal.targets.single().conflict)
    }
    @Test fun evenPerfectSemanticScoreCanOnlyRecallCandidates(){
        val a=parcel("a",LogisticsStatus.SHIPPED,"2026-10-08T02:00:00Z").copy(classification=Classification.TASK,
            event=RecognizedEvent(EntityType.TASK,EventIntent.CREATE,"提交示例报告",task=TaskFields()))
        val b=a.copy(observationId="b",sourceMessageId="b",sourcePackage="fixture.b",
            event=a.event!!.copy(title="上交示例报告"))
        val e=EntityProjector.project("e",EntityType.TASK,listOf(FusionMember("a",a,Instant.EPOCH)),1)
        assertEquals(1.0,LocalSemanticSimilarity().score(a.event!!.title,b.event!!.title),0.0)
        assertEquals(MatchDecision.POSSIBLE,FusionEngine(CandidateSimilarity{_,_->1.0}).propose(b,listOf(e)).decision)
    }
}
