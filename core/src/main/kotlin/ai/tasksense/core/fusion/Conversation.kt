package ai.tasksense.core.fusion

import ai.tasksense.core.quick.QuickAdd
import ai.tasksense.core.recognition.*
import java.time.*

/** What to do with a message, given what is already on the list. */
sealed interface Step {
    data object Pass:Step
    data class Add(val result:RecognitionResult):Step
    data class Move(val target:CanonicalEntity,val time:TemporalField):Step
    /** Probably a new time for a known event, possibly another event. */
    data class AskMove(val target:CanonicalEntity,val time:TemporalField,val canAdd:Boolean):Step
    data class AskCancel(val target:CanonicalEntity):Step
}

/** What a trained reader makes of a message, given the plan spoken of before it. The scores add up to one. */
data class Reading(val move:Float,val cancel:Float,val other:Float,val talk:Float)
fun interface FollowUpReader { fun read(earlier:String,said:String):Reading? }

/**
 * Reads a message together with what was said before it. "推到九点哈" or "下雨了，今晚不打了" mean nothing alone,
 * but right after "今晚八点打羽毛球" they are clear. So the earlier event says which words count.
 */
object Conversation {
    private val RECENT=Duration.ofHours(2);private val NAMED=Duration.ofDays(14)
    private val dated=Regex("今天|明天|后天|大后天|今[早晚晨]|明[早晚儿]|今儿|当天|第二天|次日|(?:下下|下|这个?|本)?(?:周|星期|礼拜)[一二三四五六日天末](?![次直共期般个些])|\\d{1,2}月\\d{1,2}|(?<!\\d)\\d{1,2}[号日](?!线|楼|门|院|机|厅|库|车|航|柜|店)|月底")
    private val clock=Regex("(?:早上|上午|中午|下午|傍晚|晚上|今晚|明晚)?\\s*(?:(?<!\\d)\\d{1,2}[:：]\\d{2}(?!\\d)|(?<![\\d第])(?!(?<=[早晚快有差大小])[一两]点)(?:\\d{1,2}|[一二两三四五六七八九十]{1,3})[点點](?!建议|意见|要求|注意|想法|说明|原因|内容|需要|评|赞|击|菜|单|名|儿|都|也)(?:半|一刻|三刻|整|钟|[\\d一二三四五六七八九十]{2,3}分?|[\\d一二三四五六七八九]分)?)")
    private val afterwards=Regex("^\\S{0,3}完|结束后|之后|然后")
    private val part=Regex("早上|上午|中午|下午|傍晚|晚上|早|晚")
    private const val N="\\d+|[一二两三四五六七八九十]+"
    private const val BACKWARD="推迟|延后|延迟|顺延|延|往后推|往后挪|往后|推后|推|晚(?!到|上|饭|会|安)"
    private const val FORWARD="提前|提早|往前挪|往前|早(?!上|饭|点|退|八|九|十)"
    private val shift=Regex("(?:($BACKWARD)|($FORWARD))\\s*(?:个)?(?:($N)\\s*个?(半)?\\s*(小时|钟头|分钟|天|周|星期)|(半)个?(?:小时|钟头))(?!\\s*(?:到|来|进|值机|入|集合|出门|出发|提醒))")
    private val cue=Regex("改|换|挪|推|延|提前|调整|变更|有变|变了|重新约|重约|约到|约在|定在|定到|定的?是|订的?是|还是|要不|不如|那就|干脆|只能|放到|放在|同一时间|老时间|晚点|早点|晚一点|早一点|行吗|行不|可以吗|怎么样|好吗|如何")
    private val same=Regex("同一时间|同样时间|老时间")
    private val refuse=Regex("来不及|太早|太晚|太赶|不行|不方便|没空|没时间|有事|有雨|下雨|有课|不合适|再说|再约|再聊|通知|醒|起床|睡")
    private val off=Regex("取消|作废|作罢|泡汤|鸽了|黄了|散了吧|撤了|免了|算了(?!一|下|算)|停诊|停课|停了|停掉|过[几两]天|停[一两]?次|停一[周天]|闭馆|改天|下次再|下回再|回头再|以后再|放弃|场地没了|没场地|没票了|临时有事|突然有事")
    private val vague=Regex("延期|推迟|延后|另行通知|再通知|等通知|待定")
    private val another=Regex("还有|还要|还得|另外|此外|顺便|再(?:陪|去|来|帮|开个|约个)|也有")
    private val asked=Regex("(?:是吧|对吧|对吗|是吗|吗|几点|么)[？?呀啊]*$|怎么办|[？?]$")
    private val offer=Regex("行吗|行不|可以吗|怎么样|好吗|如何|呢[？?]?$")
    private val act=Regex("开会|会议|组会|例会|班会|讨论|面试|答辩|考试|培训|讲座|体检|看牙|看个牙|看病|吃饭|聚餐|火锅|电影|唱歌|打球|羽毛球|篮球|爬山|健身|跑步|游泳|逛|搬家|看房|看展|上课|发我|发给|交给|前交|汇报|下班|下课|到家|接我|送我")
    /** Words that stand for doing the thing, by what the thing is. */
    private val deeds=listOf("球" to "打踢约","游戏|剧本杀|密室|桌游" to "打玩约开","吃|饭|餐|火锅|KFC|烤肉|聚" to "吃聚约","影|展|房|剧|演" to "看约","会" to "开参","歌|KTV" to "唱约","山" to "爬约","跑" to "跑练","健身|瑜伽|舞" to "练健跳","课|培训" to "上开训","考" to "考","游泳" to "游","酒|咖啡|茶" to "喝约","逛|街" to "逛约","讨论|聊|谈" to "聊谈讨","搬" to "搬","答辩|面试" to "辩面","聊天" to "聊","诊|牙|病|检" to "看检")

    fun decide(result:RecognitionResult,text:String?,known:List<CanonicalEntity>,now:ZonedDateTime,allowed:Boolean,reader:FollowUpReader?=null):Step {
        val event=result.event;val back=result.evidence.any{it.field==EverydayReader.REFERS_BACK}
        val said=text?.trim()?.replace(Regex("^\\[\\d+条]\\s*"),"")?.lines()?.lastOrNull{it.isNotBlank()}?.trim().orEmpty()
        val unreadable=result.reasons.any{it in setOf(RecognitionReason.PRIVACY_EXCLUDED,RecognitionReason.UNTRUSTED_INSTRUCTION,RecognitionReason.GROUP_SUMMARY)}
        if(said.isNotEmpty()&&said.length<=60&&!unreadable&&event?.type!=EntityType.PARCEL) {
            val before=KnownEvents.fromChat(result,known,now,NAMED)
            // The one it names, else the one last spoken of.
            (before.firstOrNull{(entity,_)->names(entity,said)}?:before.firstOrNull{(_,at)->at>=now.toInstant().minus(RECENT)})?.let{(entity,_)->
                val ruled=if(afterwards.containsMatchIn(said))null else follow(said,entity,now,event,allowed)
                weigh(ruled,reader?.read(told(entity,now),said.take(60)),said,entity,now,event,allowed)?.let{return it}}
        }
        if(event==null)return Step.Pass
        fun meant()=if(back)KnownEvents.lastFrom(result,known,now)else KnownEvents.target(event,known,now)
        return when(event.intent) {
            EventIntent.CREATE->if(allowed)Step.Add(sameDay(result,said,known,now))else Step.Pass
            EventIntent.CANCEL->meant()?.let{Step.AskCancel(it)}?:Step.Pass
            EventIntent.UPDATE->{
                val target=meant()
                if(target!=null)KnownEvents.moved(result,target,now)?.takeIf{differs(it,target)}?.let{Step.Move(target,it)}?:Step.Pass
                else if(!back&&ahead(event,now))Step.Add(result.copy(classification=Classification.valueOf(event.type.name),event=event.copy(intent=EventIntent.CREATE)))
                else Step.Pass
            }
            else->Step.Pass
        }
    }
    private const val SURE=.9f;private const val LIKELY=.7f;private const val TALK=.97f
    /**
     * The trained reader leads: it says whether the plan moves, is off, or whether this is something else.
     * New times always come from the rules, never from the reader. Where it is unsure, the rules decide.
     */
    private fun weigh(ruled:Step?,read:Reading?,text:String,earlier:CanonicalEntity,now:ZonedDateTime,event:RecognizedEvent?,allowed:Boolean):Step? {
        if(read==null)return ruled
        val creates=event?.intent==EventIntent.CREATE&&allowed
        // The same plan told again with another time: only the user knows whether it moved or comes twice.
        if(ruled is Step.AskMove)return ruled
        // "周日下午三点再陪我去看牙" is one more thing.
        if(creates&&(read.other>=LIKELY||another.containsMatchIn(text)))return null
        if(read.talk>=TALK)return if(event?.intent==EventIntent.CREATE&&ruled !is Step.Pass)null else Step.Pass
        val moved=ruled is Step.Move
        if(read.cancel>=(if(moved)SURE else LIKELY))return Step.AskCancel(earlier)
        if(moved)return ruled
        if(read.move>=LIKELY&&!lasting.containsMatchIn(text))newTime(text,earlier,now)?.let{step->
            return if(read.move>=SURE||step !is Step.Move)step else Step.AskMove(step.target,step.time,creates)
        }
        return ruled
    }
    private val lasting=Regex("大概|差不多|最多|结束|左右|散场|散了|关门")
    /** The time a message gives, once it is known to be about [earlier]. The last one that is not turned down counts. */
    private fun newTime(text:String,earlier:CanonicalEntity,now:ZonedDateTime):Step? {
        val clauses=text.split(Regex("[，。,；;！!\\n]|(?<=[\u4e00-\u9fa5])\\s+")).filter{dated.containsMatchIn(it)||clock.containsMatchIn(it)}
        val clause=clauses.lastOrNull{!refuse.containsMatchIn(it)&&!it.trim().startsWith("不是")}?:clauses.lastOrNull()?:return null
        val next=whenIn(clause,time(earlier.event),now)?:return null
        return move(earlier,next.first,next.second,now)
    }
    /** The earlier plan in the words people use, as the reader was trained on. */
    fun told(entity:CanonicalEntity,now:ZonedDateTime):String {
        val at=time(entity.event);val date=at?.date;val clock=at?.time
        val day=date?.let{when(it.toEpochDay()-now.toLocalDate().toEpochDay()){0L->"今天";1L->"明天";2L->"后天";in 3L..6L->"周"+"一二三四五六日"[it.dayOfWeek.value-1];else->"${it.monthValue}月${it.dayOfMonth}号"}}.orEmpty()
        val hour=clock?.let{val part=when(it.hour){in 0..5->"凌晨";in 6..10->"上午";in 11..12->"中午";in 13..17->"下午";else->"晚上"}
            part+(if(it.hour>12)it.hour-12 else it.hour)+"点"+(when(it.minute){0->"";30->"半";else->"${it.minute}分"})}.orEmpty()
        return day+hour+entity.event.title
    }
    /** "看完展晚上六点吃饭" is on the day of the exhibition. */
    private fun sameDay(result:RecognitionResult,text:String,known:List<CanonicalEntity>,now:ZonedDateTime):RecognitionResult {
        val event=result.event!!;val at=time(event)
        if(result.evidence.none{it.field==EverydayReader.CLOCK_ONLY}||at?.time==null||!afterwards.containsMatchIn(text))return result
        val day=KnownEvents.fromChat(result,known,now,RECENT).firstOrNull()?.let{time(it.first.event)?.date}?:return result
        val next=field(day,at.time,now);if(next.instant!!<=now.toInstant())return result
        return result.copy(event=event.copy(task=event.task?.copy(deadline=next),meeting=event.meeting?.copy(scheduledTime=next)))
    }
    private fun time(event:RecognizedEvent)=event.task?.deadline?:event.meeting?.scheduledTime
    private fun ahead(event:RecognizedEvent,now:ZonedDateTime)=event.type in setOf(EntityType.TASK,EntityType.MEETING)&&
        time(event).let{at->at?.instant?.let{it>now.toInstant()}?:at?.date?.let{it>=now.toLocalDate()}}==true
    private fun differs(next:TemporalField,target:CanonicalEntity)=time(target.event).let{old->next.instant!=old?.instant||next.date!=old?.date}
    private fun plain(title:String)=title.replace(Regex("（.*?）|[\\s，。]|一起|^(?:去|来|开|交|参加)"),"")
    private fun names(entity:CanonicalEntity,text:String):Boolean {
        val title=plain(entity.event.title)
        return if(title.length<2)title.isNotEmpty()&&title in text else title.windowed(2).any{it in text&&it !in setOf("我办","办公","公室")}||
            title.contains("会")&&Regex("(?:^|[，。\\s]|的|这)会(?:先|不|议|就|改|推|$)").containsMatchIn(text)
    }
    /** What the message does to [earlier], or null when it is about something else. */
    private fun follow(text:String,earlier:CanonicalEntity,now:ZonedDateTime,event:RecognizedEvent?,allowed:Boolean):Step? {
        val old=time(earlier.event);val title=plain(earlier.event.title)
        val verbs="去来约搞办聚"+deeds.filter{Regex(it.first).containsMatchIn(title)}.joinToString(""){it.second}+(title.firstOrNull()?:"")
        val question=asked.containsMatchIn(text)&&!offer.containsMatchIn(text)
        if(question)return null
        val clauses=text.split(Regex("[，。,；;！!\\n]|(?<=[\u4e00-\u9fa5])\\s+")).map{it.trim()}.filter{it.isNotEmpty()}
        val late=Regex("晚到|迟到|堵车|(?:我|他|她).{0,4}晚.{0,6}到").containsMatchIn(text)
        val other=another.containsMatchIn(text)
        // 1. "往后挪一天", "推迟二十分钟".
        if(!late&&!other)shift.find(text)?.let{m->
            val count=if(m.groupValues[6].isNotEmpty())0 else number(m.groupValues[3])?:return@let
            val unit=m.groupValues[5];val sign=if(m.groupValues[2].isNotEmpty())-1L else 1L
            val base=old?.date?:return@let;val at=old.time
            if(unit in setOf("天","周","星期"))return move(earlier,base.plusDays(sign*count*(if(unit=="天")1 else 7)),at,now)
            if(at==null)return@let
            val minutes=if(m.groupValues[6].isNotEmpty())30 else if(unit=="分钟")count else count*60+(if(m.groupValues[4].isNotEmpty())30 else 0)
            val next=base.atTime(at).plusMinutes(sign*minutes);return move(earlier,next.toLocalDate(),next.toLocalTime(),now)
        }
        // 2. Another day or clock takes the place of the old one.
        val refused={clause:String->refuse.containsMatchIn(clause)||off.containsMatchIn(clause)||denies(clause,verbs,title)}
        val timed=clauses.filter{(dated.containsMatchIn(it)||clock.containsMatchIn(it))&&!refused(it)}
        val then=Regex("那时候|到时候见|那会儿").containsMatchIn(text)
        val chosen=timed.firstOrNull{cue.containsMatchIn(it)}?:timed.lastOrNull()
        // The whole plan told again with another time, and no word like "改": a correction or a second one. Left to step 4.
        val again=event?.intent==EventIntent.CREATE&&KnownEvents.likeness(event.title,earlier.event.title)>=.5&&!cue.containsMatchIn(text)
        if(chosen!=null&&!late&&!other&&!again) {
            val rest=rest(chosen,title,verbs)
            val busyWith=act.findAll(chosen).any{it.value !in title&&title !in it.value&&it.value.none{letter->letter in title}}
            val ends=Regex("到\\s*${clock.pattern}|大概|差不多|最多|结束|之前|以前|前(?=[^，。]{0,4}(?:发|给|交))|左右|开始入场").containsMatchIn(chosen)&&!Regex("[改换挪推延调约定]\\S{0,3}到").containsMatchIn(chosen)
            val clear=cue.containsMatchIn(chosen)||rest.length<=2||then||Regex("有变|变了|早一点|晚一点|早点|晚点").containsMatchIn(text)
            if(clear&&!ends&&(!busyWith||then)) {
                val next=whenIn(chosen,old,now)
                if(next!=null)return if(differs(field(next.first,next.second,now),earlier))move(earlier,next.first,next.second,now)else Step.Pass
            }
        }
        // 3. It is off. Only asked about, never removed at once.
        val gone=clauses.firstOrNull{denies(it,verbs,title)}
        val called=off.find(text)?.takeIf{!Regex("取消(?:了)?(?:提醒|关注|订单)").containsMatchIn(text)}
            // "讲座取消" says nothing about the dinner spoken of before.
            ?.takeIf{m->m.value!="取消"||names(earlier,text)||clauses.filter{"取消" in it}.all{rest(it.replace("取消",""),title,verbs).length<=1}}
        val whom=gone?.let{someoneElse(it,verbs,title)}==true
        if(!other&&(gone!=null&&!whom||called!=null||vague.containsMatchIn(text)&&chosen==null&&names(earlier,text)))return Step.AskCancel(earlier)
        if(whom)return Step.Pass
        // 4. Nearly the same event with another time: a change, or one more. Not decided alone.
        if(event?.intent==EventIntent.CREATE&&allowed&&!other&&!(event.type==EntityType.TASK&&earlier.type==EntityType.MEETING)&&KnownEvents.likeness(event.title,earlier.event.title)>=.5) {
            val next=time(event)
            if(next?.date!=null&&old?.date!=null&&differs(next,earlier))return Step.AskMove(earlier,next,true)
        }
        return null
    }
    private fun denial(verbs:String)=Regex("(?:不想|不用|别|没法|没办法|不能|先不|就不|都不|不)(?:再)?([${Regex.escape(verbs).removePrefix("\\Q").removeSuffix("\\E")}])|([${verbs}])不(?:了|成|上|动|起来)")
    /** "不打了" after a ball game, "吃不了了" after a dinner. "他不吃辣" says something else. */
    private fun denies(clause:String,verbs:String,title:String):Boolean=denial(verbs).findAll(clause).any{m->
        val after=clause.substring(m.range.last+1)
        !Regex("吗[？?]?$").containsMatchIn(clause)&&(after.isEmpty()||Regex("^(?:了|啦|吧|成|啊|呀|咯|哈|哦|[，。！!~～]|$)").containsMatchIn(after)||title.windowed(2).any{after.startsWith(it)}||title.startsWith(after.take(2)))
    }
    private fun someoneElse(clause:String,verbs:String,title:String):Boolean {
        val m=denial(verbs).find(clause)?:return false
        var before=clause.substring(0,m.range.first).replace(clock,"").replace(dated,"").replace(part,"")
        title.windowed(2).forEach{before=before.replace(it,"")}
        before=before.replace(Regex("不好意思|抱歉|对不起|我们|咱们?|大家|我|那就?|就|可能|估计|感觉|突然|还是|真的?|都|也|先|今|明|两天|这周|这次|会|局|的话|实在|恐怕|应该|了|的|吧|\\s"),"")
        return Regex("^(?:小.|老[^师板]|阿.|他们?|她们?|[\u4e00-\u9fa5]{2,3})").containsMatchIn(before)&&!Regex("雨|雪|风|人不|场|店|票|老师|导师|老板|医生|累|忙|身体|天气").containsMatchIn(before)
    }
    private fun rest(clause:String,title:String,verbs:String):String {
        var left=clause.replace(clock,"").replace(dated,"").replace(part,"").replace(cue,"")
        title.windowed(2).forEach{left=left.replace(it,"")}
        return left.replace(Regex("开始|集合|出发|见面|碰面|见|走|再|也行|以后|之后|那场|那天|的话|时间|我们|咱们?|你们?|大家|我|吧|呢|哈|啊|呀|哦|了|的|就|先|都|到|在|为|成|至|来|去|好|是|说|[，。？?！!~～\\s]|[$verbs$title]"),"")
    }
    private fun number(text:String)=text.toIntOrNull()?:"一二三四五六七八九".indexOf(text).takeIf{it>=0&&text.length==1}?.plus(1)?:when{
        text=="两"->2;text=="十"->10
        text.startsWith("十")->10+("一二三四五六七八九".indexOf(text[1])+1)
        text.length>=2&&text[1]=='十'->("一二三四五六七八九".indexOf(text[0])+1)*10+(if(text.length==3)"一二三四五六七八九".indexOf(text[2])+1 else 0)
        else->null}
    /** The day and clock that hold now. What is not said stays as it was. */
    private fun whenIn(clause:String,old:TemporalField?,now:ZonedDateTime):Pair<LocalDate,LocalTime?>? {
        val dayText=dated.find(clause)?.value;val clockText=clock.find(clause)?.value
        val day=if(dayText=="第二天"||dayText=="次日")(old?.date?:return null).plusDays(1)else dayText?.let{QuickAdd.parse(it.replace("当天","今天")+" 办事",now)?.date}
        if(dayText!=null&&day==null)return null
        // "改到周二" after something next Monday is the Tuesday next to it.
        val near=if(day!=null&&old?.date!=null&&Regex("^(?:周|星期|礼拜).$").matches(dayText!!))listOf(day,day.plusDays(7)).filter{it>=now.toLocalDate()}.minByOrNull{kotlin.math.abs(it.toEpochDay()-old.date!!.toEpochDay())}else day
        var time=clockText?.let{QuickAdd.parse("明天$it 办事",now)?.time}
        if(clockText!=null&&time==null)return null
        val before=old?.time
        // "十点半" after a meeting at ten in the morning is not in the evening.
        if(time!=null&&before!=null&&!part.containsMatchIn(clockText!!)&&!Regex("今晚|明晚|今早|明早").containsMatchIn(clause)&&(time.hour%12)*60+time.minute!=0) {
            val early=LocalTime.of(time.hour%12,time.minute);val late=early.plusHours(12)
            if(!Regex("(?:1[3-9]|2[0-3]|0\\d)[:：点]").containsMatchIn(clockText))time=listOf(early,late).minByOrNull{kotlin.math.abs(it.toSecondOfDay()-before.toSecondOfDay())}
        }
        val date=near?:old?.date?:return null
        return date to (time?:if(dayText!=null||same.containsMatchIn(clause))before else null)
    }
    private fun field(date:LocalDate,time:LocalTime?,now:ZonedDateTime)=if(time==null)TemporalField(date,null,now.zone.id,TimePrecision.DATE_ONLY)
        else TemporalField(date,time,now.zone.id,TimePrecision.EXACT,date.atTime(time).atZone(now.zone).toInstant())
    private fun move(target:CanonicalEntity,date:LocalDate,time:LocalTime?,now:ZonedDateTime):Step? {
        val next=field(date,time,now)
        if(next.instant?.let{it<=now.toInstant()}==true||next.instant==null&&date<now.toLocalDate())return null
        return if(differs(next,target))Step.Move(target,next)else null
    }
    /** What the user's own sentence changes, or null when it is simply something new. A null time means: take it off. */
    fun spoken(text:String,known:List<CanonicalEntity>,now:ZonedDateTime):SpokenChange? {
        val at=now.toInstant();val said=EverydayExtractor().recognize(AnalysisInput("typed","typed","local.input",ai.tasksense.core.SourceKind.USER_INPUT,at,at,now.zone.id,text))
        val recent=KnownEvents.touched(known,now,NAMED)
        val before=recent.firstOrNull{names(it.first,text)}?:recent.firstOrNull{it.second>=at.minus(RECENT)}
        when(val step=before?.let{follow(text.trim(),it.first,now,said.event,false)}) {
            is Step.Move->return SpokenChange(step.target,step.time)
            is Step.AskCancel->return SpokenChange(step.target,null)
            else->Unit
        }
        return KnownEvents.spoken(said,known,now)
    }
}
