package ai.tasksense.core.recognition

import ai.tasksense.core.SourceKind
import ai.tasksense.core.fusion.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.*

/** The sentences are invented. They guard against getting worse; they do not say how well real chats are read. */
class EverydayReaderTest {
    private val zone=ZoneId.of("Asia/Shanghai");private val reader=EverydayExtractor()
    private val now=ZonedDateTime.of(2027,3,9,14,0,0,0,zone)
    private fun input(text:String,at:ZonedDateTime=now,title:String?=null)=AnalysisInput("o","m","chat.app",SourceKind.SYSTEM_NOTIFICATION,at.toInstant(),at.toInstant(),zone.id,text,title)
    private fun read(text:String,title:String?=null)=reader.recognize(input(text,title=title))
    private fun time(event:RecognizedEvent?)=event?.task?.deadline?:event?.meeting?.scheduledTime
    private fun known(id:String,title:String,at:String,type:EntityType=EntityType.MEETING):CanonicalEntity {
        val moment=LocalDateTime.parse(at).atZone(zone);val field=TemporalField(moment.toLocalDate(),moment.toLocalTime(),zone.id,TimePrecision.EXACT,moment.toInstant())
        val event=RecognizedEvent(type,EventIntent.CREATE,title,task=if(type==EntityType.TASK)TaskFields(title,field)else null,meeting=if(type==EntityType.MEETING)MeetingFields(field)else null)
        val result=read("x").copy(observationId=id,classification=Classification.valueOf(type.name),event=event)
        return EntityProjector.project(id,type,listOf(FusionMember(id,result,moment.toInstant())),1)
    }
    @Test fun everydaySentencesAreMostlyFoundAndChatIsLeftAlone() {
        val folder=File(System.getProperty("tasksense.projectRoot")?:".","tests/fixtures/everyday")
        listOf("messages.tsv" to ZonedDateTime.of(2026,12,25,10,0,0,0,zone),"holdout.tsv" to now,"holdout2.tsv" to now).forEach{(name,at)->
            var wanted=0;var right=0;var quiet=0;var wrong=0
            File(folder,name).readLines().filter{it.isNotBlank()}.forEach{line->
                val (kind,moment,_,text)=line.split('\t');val result=reader.recognize(input(text,at));val got=result.classification.name
                if(kind=="CHAT"){quiet++;if(DirectAddPolicy.decide(input(text,at),result,MessageContext(),true,at.toInstant()).allowed)wrong++}
                else {wanted++;val same=got==kind||setOf(got,kind)==setOf("TASK","MEETING")
                    val field=time(result.event);val told=field?.instant?.atZone(zone)?.toLocalDateTime()?.toString()?:field?.date?.toString()?:"-"
                    if(same&&(kind=="CANCEL"||told==moment))right++}
            }
            assertTrue("$name $right/$wanted",right>=wanted*.95);assertTrue("$name $wrong/$quiet",wrong<=1)
        }
    }
    @Test fun privateMessagesStayUnread() {
        assertNull(read("验证码 384920，今晚8点前有效").event);assertNull(read("您的银行账户明天10点扣款").event)
    }
    @Test fun titleSaysWhatAndFromWhom() {
        assertEquals("回执交学习委员",read("回执明天中午12点前交学习委员").event!!.title)
        assertEquals("来我办公室一趟（王老师）",read("你周四上午十点来我办公室一趟","王老师").event!!.title)
    }
    @Test fun onlyWhatIsStillAheadIsAdded() {
        fun add(text:String,context:MessageContext=MessageContext()):Boolean{val i=input(text);return DirectAddPolicy.decide(i,reader.recognize(i),context,true,now.toInstant()).allowed}
        assertTrue(add("明天下午三点组会"));assertFalse(add("今天上午9点开会"))
        assertFalse(add("明天下午三点组会",MessageContext(MessageDirection.OUTGOING)));assertTrue(add("【丰巢】取件码613728，请取您的快递"))
        assertFalse(add("顺丰：您的快件预计今天18:00前送达"))
    }
    @Test fun changesFindTheirEvent() {
        val list=listOf(known("a","课题组组会","2027-03-10T14:00:00"),known("b","聚餐","2027-03-09T18:00:00"),known("c","交周报","2027-03-12T18:00:00",EntityType.TASK))
        val move=read("组会改到周四下午三点").event!!;val target=KnownEvents.target(move,list,now)!!
        assertEquals("a",target.id);assertEquals("2027-03-11T15:00",KnownEvents.moved(move,false,target,now)!!.instant!!.atZone(zone).toLocalDateTime().toString())
        // Only a clock: the event keeps its day.
        val later=read("组会改到四点");assertTrue(later.evidence.any{it.field==EverydayReader.CLOCK_ONLY})
        assertEquals("2027-03-10T16:00",KnownEvents.moved(later.event!!,true,target,now)!!.instant!!.atZone(zone).toLocalDateTime().toString())
        assertEquals("b",KnownEvents.target(read("今晚聚餐取消吧，人凑不齐").event!!,list,now)!!.id)
        assertNull(KnownEvents.target(read("周五羽毛球取消了").event!!,list,now))
    }
    @Test fun theSameThingTwiceIsOneEvent() {
        val first=known("a","课题组组会","2027-03-10T15:00:00")
        assertTrue(KnownEvents.same(read("明天下午三点组会").event!!,first));assertFalse(KnownEvents.same(read("明天下午四点组会").event!!,first))
        assertFalse(KnownEvents.same(read("明天下午三点看牙").event!!,first))
    }
    @Test fun shortFollowUpsPointBackToTheSameChat() {
        fun heard(id:String,text:String,chat:String,ago:Long):CanonicalEntity {
            val at=now.minusMinutes(ago);val i=input(text,at).copy(observationId=id,sourceMessageId=chat);val result=reader.recognize(i)
            return EntityProjector.project(id,result.event!!.type,listOf(FusionMember(id,result,at.toInstant())),1)
        }
        fun said(text:String,chat:String)=reader.recognize(input(text).copy(sourceMessageId=chat))
        fun hour(field:TemporalField?)=field!!.instant!!.atZone(zone).toLocalDateTime().toString()
        val list=listOf(heard("meet","明天下午三点开组会","group",5),heard("kfc","明天下午三点去吃KFC","friend",4),heard("old","后天下午三点看牙","dentist",300))
        listOf("算了不去了","还是别去了","不想去了","算了，明天不去了","改天吧").forEach{text->val m=said(text,"friend")
            assertEquals(text,EventIntent.CANCEL,m.event?.intent);assertEquals(text,"kfc",KnownEvents.lastFrom(m,list,now)?.id)}
        assertNull(KnownEvents.lastFrom(said("算了不去了","stranger"),list,now));assertNull(KnownEvents.lastFrom(said("算了不去了","dentist"),list,now))
        assertNull(KnownEvents.lastFrom(said("算了，后天不去了","friend"),list,now))
        val four=said("那就四点吧","group");assertEquals("2027-03-10T16:00",hour(KnownEvents.moved(four,KnownEvents.lastFrom(four,list,now)!!,now)))
        val half=said("推迟半小时","group");assertEquals("2027-03-10T15:30",hour(KnownEvents.moved(half,KnownEvents.lastFrom(half,list,now)!!,now)))
        val named=said("组会提前一个小时","other");assertEquals("2027-03-10T14:00",hour(KnownEvents.moved(named,KnownEvents.target(named.event!!,list,now)!!,now)))
        // Not about any plan.
        listOf("算了一下大概三百块","晚点到，路上堵车","我晚半小时到").forEach{assertTrue(it,said(it,"friend").evidence.none{mark->mark.field==EverydayReader.REFERS_BACK})}
    }
    @Test fun ownWordsChangeWhatIsThereOrAddSomethingNew() {
        val list=listOf(known("a","开组会","2027-03-10T15:00:00"),known("b","去吃KFC","2027-03-10T18:00:00"))
        val move=Conversation.spoken("组会改成明天下午四点",list,now)!!
        assertEquals("a",move.target.id);assertEquals("2027-03-10T16:00",move.time!!.instant!!.atZone(zone).toLocalDateTime().toString())
        assertEquals("b",Conversation.spoken("KFC不去了",list,now)!!.target.id);assertNull(Conversation.spoken("KFC不去了",list,now)!!.time)
        assertNull(Conversation.spoken("明天下午四点开组会",list,now));assertNull(Conversation.spoken("取消健身房会员",list,now))
    }
    @Test fun whatComesNextIsReadTogetherWithWhatWasSaid() {
        val folder=File(System.getProperty("tasksense.projectRoot")?:".","tests/fixtures/everyday")
        fun at(event:RecognizedEvent)=time(event).let{it?.instant?.atZone(zone)?.toLocalDateTime()?.toString()?:it?.date?.toString()?:"-"}
        listOf("dialogs.tsv","dialogs-sealed.tsv","dialogs-check.tsv").forEach{name->
            var all=0;var right=0;var touched=0
            File(folder,name).readLines().filter{it.isNotBlank()}.forEach{line->
                val (one,two,want)=line.split('\t');val before=now.minusMinutes(5)
                val first=reader.recognize(input(one,before).copy(observationId="a"));val list=listOf(EntityProjector.project("a",first.event!!.type,listOf(FusionMember("a",first,before.toInstant())),1))
                val i=input(two).copy(observationId="b");val next=reader.recognize(i);val ok=DirectAddPolicy.decide(i,next,MessageContext(),true,now.toInstant()).allowed
                val got=when(val step=Conversation.decide(next,two,list,now,ok)){Step.Pass->"NONE";is Step.Add->"ADD "+at(step.result.event!!)
                    is Step.Move->"MOVE "+(step.time.instant?.atZone(zone)?.toLocalDateTime()?.toString()?:step.time.date);is Step.AskMove->"ASK";is Step.AskCancel->"CANCEL"}
                all++;if(got.startsWith(want)||want=="ADDORNONE"&&(got=="NONE"||got.startsWith("ADD")))right++
                if(want in setOf("NONE","ADDORNONE")&&(got.startsWith("MOVE")||got=="CANCEL"))touched++
            }
            assertTrue("$name $right/$all",right>=all*.9);assertEquals(name,0,touched)
        }
    }
    @Test fun theTrainedReaderLeadsAndTheRulesGiveTheTime() {
        val list=listOf(known("a","踢球","2027-03-12T16:00:00"))
        fun step(text:String,r:Reading?):Step {
            val i=input(text);val e=reader.recognize(i);val ok=DirectAddPolicy.decide(i,e,MessageContext(),true,now.toInstant()).allowed
            return Conversation.decide(e,text,list,now,ok){earlier,_->assertEquals("周五下午4点踢球",earlier);r}
        }
        val off=Reading(.01f,.97f,.01f,.01f);val move=Reading(.97f,.01f,.01f,.01f);val talk=Reading(.01f,.01f,.005f,.975f);val other=Reading(.01f,.01f,.97f,.01f)
        assertEquals(Step.Pass,step("操场在修，这局攒不成",null))
        assertTrue(step("操场在修，这局攒不成",off) is Step.AskCancel)
        assertEquals("2027-03-12T17:00",(step("操场被占了，得等到五点",move) as Step.Move).time.instant!!.atZone(zone).toLocalDateTime().toString())
        // Sure that it moves, but no time in it: nothing is changed.
        assertEquals(Step.Pass,step("换个时间呗",move))
        assertEquals(Step.Pass,step("推迟半小时",talk));assertTrue(step("推迟半小时",null) is Step.Move)
        assertTrue(step("周六下午两点陪我去买鞋",other) is Step.Add)
        assertTrue(step("周五下午五点踢球",other) is Step.AskMove)
        // The unsure reader leaves it to the rules.
        assertTrue(step("推迟半小时",Reading(.4f,.3f,.1f,.2f)) is Step.Move)
    }
}
