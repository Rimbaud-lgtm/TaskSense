package ai.tasksense.core.recognition

import ai.tasksense.core.PrivacyGuard
import ai.tasksense.core.SourceKind
import ai.tasksense.core.quick.QuickAdd
import java.time.*

/**
 * Reads messages the way people write them: a time, something to do, and a hint that it concerns the reader.
 * It leans towards finding an event. A wrong one costs a tap, a missed one is never seen.
 */
class EverydayExtractor(private val rules:UnderstandingEngine=RuleBasedExtractor()):UnderstandingEngine {
    override fun recognize(input:AnalysisInput):RecognitionResult {
        val base=rules.recognize(input)
        if(base.reasons.any{it in setOf(RecognitionReason.PRIVACY_EXCLUDED,RecognitionReason.UNTRUSTED_INSTRUCTION,
                RecognitionReason.GROUP_SUMMARY,RecognitionReason.UNSUPPORTED_FORMAT,RecognitionReason.NO_BODY)})return base
        // Written with explicit numbers or links: the older rules keep those exactly.
        if(!base.externalIds.isNullOrEmpty()||base.event?.parcel?.trackingNumber!=null||base.event?.type==EntityType.ORDER)return base
        val found=EverydayReader.read(input)
        // What the older rules find for certain is kept.
        if(found==null&&base.event!=null&&(base.event.intent!=EventIntent.CREATE||base.event.type==EntityType.PARCEL||
                (base.event.task?.deadline?:base.event.meeting?.scheduledTime)?.instant!=null))return base
        return base.copy(parserVersion=EverydayReader.VERSION,classification=found?.first?:Classification.CHAT,event=found?.second,
            reasons=if(found==null)listOf(RecognitionReason.CHAT_CONTEXT)else emptyList(),
            evidence=if(found==null)emptyList()else listOf(Evidence("action",found.second.title.take(64)))+found.third)
    }
}

object EverydayReader {
    const val VERSION="everyday-1.0"
    /** The message named a clock but no day, so a changed event keeps its own day. */
    const val CLOCK_ONLY="clock-only"
    /** "算了不去了", "改成四点吧": what is meant was said just before, in the same chat. */
    const val REFERS_BACK="refers-back"
    /** "推迟半小时": minutes to move by, negative for earlier. */
    const val SHIFT="shift"
    private const val DAY="今天|明天|后天|大后天|今早|今晚|今晨|明早|明晚|明儿|今儿|(?:下下|下|这个?|本)?(?:周|星期|礼拜)[一二三四五六日天末](?![次直共期般个些])|\\d{1,2}月\\d{1,2}|\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}|\\d{1,2}[号日](?!线|楼|门|院|机|厅|库|车|航|柜|店)|月底|元旦|除夕|中午|早上|上午|下午|傍晚|晚上"
    private val day=Regex(DAY)
    /** A real day. "下午" alone is not one. */
    private val dayName=Regex(DAY.removeSuffix("|中午|早上|上午|下午|傍晚|晚上"))
    private val clock=Regex("(?<!\\d)\\d{1,2}[:：]\\d{2}(?!\\d)|(?<![\\d第])(?!(?<=[早晚快有差大小])[一两]点)(?:\\d{1,2}|[一二两三四五六七八九十]{1,3})(?:点|點)(?!建议|意见|要求|注意|想法|说明|原因|内容|需要|评|赞|击|菜|单|名|儿|都|也)|早[八九十]")
    private val later=Regex("(?:\\d+|[一二两三四五六七八九十半]+)\\s*个?半?\\s*(?:小时|分钟|钟头|天|周|星期)(?:之后|以后|后)")
    private val question=Regex("(?:有空|有时间|在吗|在不在|干嘛|干什么|什么时候|几点|哪天|谁|为什么|怎么(?!样)|啥|是不是|有没有|来着|多少|哪里|哪儿|([\u4e00-\u9fa5])不\\1)")
    private val advert=Regex("特惠|优惠|全场|折扣|\\d折|秒杀|抢购|领券|红包|福利|开播|直播(?!课)|主播|新品|爆款|低至|抢票|退订|回复TD|下单立|满减|促销|会员日|点击链接|戳链接|订阅|公众号|关注我们|抽奖|元起")
    private val hours=Regex("(?:营业|关门|开门|闭馆|开馆|末班|首班|打烊|闭店)")
    private val past=Regex("昨天|昨晚|昨日|前天|上周[一二三四五六日天末]?|上个?星期[一二三四五六日天]?|上个?月|上次|刚才|刚刚")
    private val finished=Regex("(?:已经|早就|刚(?!好|要|需))[^，。,!！]{0,12}|(?:就|才)[^，。,]{0,8}(?:了|床|睡|到)|[交发传写做弄买取拿考吃开看忙]完(?:了|饭|会|啦)|到的|了吗")
    private val hypothetical=Regex("要是|如果|假如|假设|就好了|梦|想躺平|天气预报|(?<!数)据说|去年|历史通知|旧通知|说[“\"「]|(?<!要)看[到见]你|换个角度")
    private val lines=Regex("撤回了一条消息|^\\[(?:图片|语音|视频|表情|动画表情|位置|链接)]|剩余流量|话费")

    private const val DELIVER="提交|上交|交给|交到|交一下|交了|交(?=[\u4e00-\u9fa5]{0,6}(?:$|[，。！]))|发给|发我|发到|发群|发(?=.{0,4}(?:邮箱|我|群|过来))|传到|传给|传我|上传|报到|报一下|填一下|填写|填好|填(?=.{0,6}(?:表|问卷))|签字|盖章|签到|打卡|打印|整理|准备|完成|写完|改一下|修改|补一下|补交|归还|还我|还书|还给|缴|交费|还款|报修|报名|预约|投(?=$|稿|[，。])|买|带来|带给|捎|领取|领表|换(?=$|水|液|药|证|[，。])|喂|浇|打扫|打电话|回电|回个|回复|回一下|续|充值|push|review|选课|看好"
    private const val MEET="开会|有个?会(?=$|[，。])|还有个会|拍.{0,4}照|会议|组会|例会|班会|年会|短会|晨会|对一下|对进度|过一下|碰一下|碰头|碰面|见面|见(?=$|[，。])|等你|等一下|讨论|聊|来我|找我|找他|找她|过来|过去|来玩|一起|一块|吃饭|吃个|午饭|晚饭|早饭|吃|聚餐|聚会|聚一聚|火锅|烤肉|喝|电影|唱歌|KTV|密室|桌游|剧本杀|打球|[羽毛篮足网排乒乓台]{1,3}球|跑步|健身|游泳|爬山|徒步|露营|逛|考试|测验|考(?=$|[，。])|体测|上课|补课|调课|讲座|宣讲|答辩|面试|笔试|汇报|培训|访谈|体检|看病|挂号|就诊|到诊|复诊|洁牙|看牙|手术|理发|航班|起飞|看房|看展|高铁|火车|车次|[GDCKTZ]\\d{1,4}次|发车|登机|入住|退房|生日|婚礼|晚会|演出|音乐会|演唱会|比赛|决赛|活动|典礼|仪式|报到|值班|值日|出发|集合|接(?=你|我|人|机|站)|送(?=你|我|机|站)|来装|上门|维修|检修|停水|停电|断网|采样|研讨会"
    private val deliver=Regex(DELIVER);private val meet=Regex(MEET)
    private val limit=Regex("(?:之前|以前|(?<![提目面])前(?!台|门|面|排|往|天|提|期))|截止|截稿|到期|最晚|最迟|逾期|过期|关闭|该交")
    private val ask=Regex("(?<!还)记得|别忘|不要忘|麻烦|劳烦|劳驾|帮我|帮忙|务必|必须|尽快|抓紧|赶紧|请(?!假|客|问)|有空.{0,2}(?:给|把|去)|得(?=交|去|把)|要(?=交|去|把|在|带)|你.{0,6}(?:一下|给我)|自己去")
    private val toReader=Regex("你|您|咱|大家|各位|同学们|全体|一起|一块|来我|找我|给我|发我|还我|来玩|来啊|一定要来|我们")
    private val cancel=Regex("取消|撤销|撤掉|停掉|搁置|先别交|不(?:用|需要|必)(?:再)?(?:提交|参加|交|来|去|开|写|带)|不开了|不去了|不来了|不办了|不搞了|不聚了|不约了|不考了|不上了|不打了|停课|停开|约不成|去不成|去不了|来不了|开不了|作废|黄了|泡汤")
    private val change=Regex("(?:改|挪|换|调|推|延|顺延|延期|推迟|延后|提前|调整|变更|更改)(?:到(?!站|场|诊|校|达|店|岗)|至|为|成|在)|(?:改|推)(?=[早中下晚上一二两三四五六七八九十\\d明后周])|晚点(?:交|给|发)|推迟|延期")
    private val parcelWord=Regex("包裹|快递|快件|邮件已|驿站|丰巢|货号|货架号|取件")
    private val arrived=Regex("取件码|提货码|取货码|货号|货架号|凭.{0,8}\\d|已到|到了|到达|放在|放至|放到|放.{0,8}(?:了|上)|代收|待取|领取|来取|取走|去拿|自取|到站|存放|在楼下")
    private val onTheWay=Regex("派送|配送|送达|运输|揽收|已发货|预计")

    /** Classification, the event, and whether only a clock was named. */
    fun read(input:AnalysisInput):Triple<Classification,RecognizedEvent,List<Evidence>>? {
        val zone=runCatching{ZoneId.of(input.timezone)}.getOrNull()?:return null
        val now=input.anchor.atZone(zone);val self=input.sourceKind==SourceKind.USER_INPUT
        val body=input.text?.trim()?.replace(Regex("^\\[\\d+条]\\s*"),"")?:return null
        if(hypothetical.containsMatchIn(body)&&!clock.containsMatchIn(body))return null
        parcel(body)?.let{return it}
        val rows=body.lines().map{it.trim()}.filter{it.isNotEmpty()}
        labelled(body,now,input)?.let{return it}
        // A chat notice may hold several messages. The newest one that says something wins.
        return if(rows.size in 2..6)rows.asReversed().firstNotNullOfOrNull{one(it,now,input,self)}?:one(rows.joinToString("，"),now,input,self)
            else one(rows.joinToString("，"),now,input,self)
    }
    private fun parcel(text:String):Triple<Classification,RecognizedEvent,List<Evidence>>? {
        if(!parcelWord.containsMatchIn(text)||Regex("碎了|坏了|退了|到哪|小哥|寄(?:个|一个)|没到|还没").containsMatchIn(text)&&!Regex("取件码|凭").containsMatchIn(text))return null
        if(Regex("已签收|已取件|已领取|已取走").containsMatchIn(text)&&!text.contains("代收"))return null
        val here=arrived.containsMatchIn(text);if(!here&&!onTheWay.containsMatchIn(text))return null
        val ready=here&&!Regex("预计|即将").containsMatchIn(text)
        val code=Regex("(?:取件码|提货码|取货码|货架号|货号|凭)\\s*(?:取件码|货号|码)?[为是:： ]*([A-Za-z0-9]+(?:-[A-Za-z0-9]+)*)").findAll(text).map{it.groupValues[1]}.firstOrNull{it.any(Char::isDigit)&&it.length>=3}
        val carrier=Regex("顺丰|中通|圆通|韵达|申通|京东|邮政|EMS|极兔|德邦|菜鸟").find(text)?.value
        val place=(Regex("(?:放在|放至|放到|已到达?|到达|放|至|在)\\s*([^，。,；;！!\\d]{0,8}\\d{0,3}[^，。,；;！!\\d]{0,8}?(?:店|柜|站|处|室|楼下|前台|架子|门口|门卫|超市))").find(text)?.groupValues?.get(1)
            ?:Regex("【([^】]*(?:驿站|丰巢)[^】]*)】").find(text)?.groupValues?.get(1))?.trim()?.take(30)
        return Triple(Classification.PARCEL,RecognizedEvent(EntityType.PARCEL,EventIntent.CREATE,(carrier?.takeIf{it!="菜鸟"}?:"")+"包裹",
            parcel=ParcelFields(carrier,status=if(ready)LogisticsStatus.READY_FOR_PICKUP else LogisticsStatus.OUT_FOR_DELIVERY,pickupCode=code,pickupLocation=place)),emptyList())
    }
    /** "时间：… 地点：…" */
    private fun labelled(text:String,now:ZonedDateTime,input:AnalysisInput):Triple<Classification,RecognizedEvent,List<Evidence>>? {
        val at=Regex("(\\S{0,14}?)时间\\s*[:：]\\s*([^，。；;\\n]{2,40}?)(?=\\s*(?:地点|会议|主题|[，。；;\\n]|$))").find(text)?:return null
        val time=QuickAdd.parse(at.groupValues[2],now)?.takeIf{it.date!=null}?:return null
        val place=Regex("地[点址]\\s*[:：]\\s*([^，。；;\\n]{1,40})").find(text)?.groupValues?.get(1)?.trim()
        val name=Regex("(?:主题|内容|事项|名称|活动)\\s*[:：]\\s*([^，。；;\\n]{1,40})").find(text)?.groupValues?.get(1)
            ?:at.groupValues[1].takeIf{it.length>=2&&it !in setOf("会议","活动","考试")}?:Regex("【([^】]{2,20})】").find(text)?.groupValues?.get(1)
            ?:text.lines().first().take(20).substringBefore("时间")
        return build(EventIntent.CREATE,neat(name).ifEmpty{"安排"},time.date!!,time.time,place,null,false,input.timezone,false)
    }
    private fun one(raw:String,now:ZonedDateTime,input:AnalysisInput,self:Boolean):Triple<Classification,RecognizedEvent,List<Evidence>>? {
        // "张三: 明天开会" in a group. The name is not part of the sentence.
        val spoken=raw.replace(Regex("^[^\\s：:，。]{1,12}[:：]\\s*(?=\\S)")){if(clock.containsMatchIn(it.value+"00")&&it.value.any(Char::isDigit))it.value else ""}
        if(lines.containsMatchIn(spoken)||advert.containsMatchIn(spoken)||hours.containsMatchIn(spoken)&&!Regex("取消|改|停").containsMatchIn(spoken))return null
        val text=spoken.replace(Regex("【[^】]*】"),"").replace(past,"").trim()
        if(text.isEmpty()||hypothetical.containsMatchIn(text))return null
        val timed=day.containsMatchIn(text)||clock.containsMatchIn(text)||later.containsMatchIn(text)
        if(Regex("^收到[，,。!！]").containsMatchIn(text)&&!clock.containsMatchIn(text))return null
        val offer=clock.containsMatchIn(text)&&Regex("([来去约])不\\1|要不要").containsMatchIn(text)
        val asked=Regex("吗[？?呀啊]*$|[？?]$").containsMatchIn(text)
        if(asked&&(cancel.containsMatchIn(text)||change.containsMatchIn(text)))return null
        followUp(text,now,input)?.let{return it}
        if(cancel.containsMatchIn(text))return changed(text,EventIntent.CANCEL,now,input)
        if(change.containsMatchIn(text)&&(timed||Regex("改到|推迟|延期").containsMatchIn(text))&&!Regex("改一下|修改").containsMatchIn(text))changed(text,EventIntent.UPDATE,now,input)?.let{return it}
        val asks=ask.containsMatchIn(text);val gives=deliver.containsMatchIn(text);val meets=meet.containsMatchIn(text)||clock.containsMatchIn(text)&&day.containsMatchIn(text)&&Regex("去[\u4e00-\u9fa5]{1,8}").containsMatchIn(text);val limited=limit.containsMatchIn(text)
        if(finished.containsMatchIn(text)&&!(asks||limited&&gives))return null
        if(question.containsMatchIn(text)&&!asks&&!offer)return null
        // "明天中午吃饭吗" is a proposal. "你去过吗" is not.
        if(asked&&!asks&&!(clock.containsMatchIn(text)&&(meets||gives)))return null
        if(!timed) {
            if(!(asks&&(gives||Regex("记得|别忘|务必|尽快|抓紧|赶紧|关|擦|洗|收|锁").containsMatchIn(text))||Regex("你.{0,8}(?:$DELIVER)|给我(?:$|[，。])").containsMatchIn(text)))return null
            if(Regex("哈哈|早点睡|多穿|注意安全|注意身体|保重").containsMatchIn(text))return null
        } else {
            // A day, a clock and a few words are a plan even when the words are unknown: "周三上午九点面谈".
            val plan=dayName.containsMatchIn(text)&&clock.containsMatchIn(text)&&text.length<=30&&rest(text).length in 2..12&&!Regex("了$|还没|待定|有课|没空|没时间|有事|睡|醒|起床|到家|下班|放假|天气|雨").containsMatchIn(text)
            if(!(meets||gives||limited||asks||plan)||Regex("^[^，。]{0,4}[，, ]?(?:明天|周.|后天|晚上|下周)见[!！~]*$").containsMatchIn(text)&&!clock.containsMatchIn(text))return null
            // "我明天要回家了" is about the writer only.
            if(!self&&!limited&&!asks&&Regex("(?:^|[，。\\s])(?:我|他|她|我妈|我爸|他们)(?!们)").containsMatchIn(text)&&!toReader.containsMatchIn(text)&&
                !Regex("生日|婚礼|导师|老师").containsMatchIn(text))return null
            if(Regex("想吃|想喝|想去|想睡").containsMatchIn(text)&&!clock.containsMatchIn(text)&&!Regex("一起|你").containsMatchIn(text))return null
            if(Regex("哈哈|多穿点|降温").containsMatchIn(text)&&!clock.containsMatchIn(text))return null
            if(Regex("还不睡|没睡|睡不着|[起到]的").containsMatchIn(text))return null
        }
        val quick=quick(text,now)?:return null
        if(!timed&&(quick.title.length<4||Regex("那个(?:$|交|给)|之前提|不清楚").containsMatchIn(text)))return null
        val task=limited&&(gives||!meets)||gives&&!Regex("开会|组会|班会|会议|考试|体测|答辩|面试|就诊|到诊|洁牙|集合|航班|[GDCKTZ]\\d{1,4}次|讲座|宣讲|聚餐|来我|等一下").containsMatchIn(text)||!timed
        return build(EventIntent.CREATE,title(text,quick,input),quick.date,quick.time,quick.place,quick.bring,task,input.timezone,quick.time!=null&&!dayName.containsMatchIn(text)&&!later.containsMatchIn(text))
    }
    private const val COUNT="\\d+|[一二两三四五六七八九十]+"
    private val shift=Regex("(推迟|延后|延迟|延|往后推|晚(?!到|上|饭|会|安|点)|提前|提早|早(?!上|饭|点|退|八|九|十))\\s*(?:个)?(?:($COUNT)\\s*个?(半)?\\s*(小时|钟头|分钟)|(半)个?(?:小时|钟头))(?!\\s*(?:到|来|进|值机|入|集合|出门|出发|提醒))")
    private val dropped=Regex("不去了?|别去了?|不想去了?|去不了了?|不来了?|来不了了?|不吃了|不约了|不搞了|不开了|不看了|不见了|不玩了|不打了|不用去了?|取消了?|改天(?:再说|再约)?|下次(?:再说|再约)?|(?<!打|计)算了")
    /** What is left of a sentence once small words, days and clocks are gone. Nothing left means it only points back. */
    private fun rest(text:String)=text.replace(later,"").replace(Regex("(?:早上|上午|中午|下午|傍晚|晚上)?(?:\\d{1,2}[:：]\\d{2}|(?:\\d{1,2}|[一二两三四五六七八九十]{1,3})[点點](?:半|一刻|三刻|整|钟|[\\d一二三四五六七八九十]{1,3}分?)?)"),"").replace(day,"")
        .replace(Regex("那就?|要不|还是|不如|干脆|感觉|突然|今|明|我们?|咱们?|你们?|大家|就|都|也|先|再|改|换|到|成|为|在|吧|呀|啊|哈|哦|了|的|好|行|不好意思|抱歉|对不起|时间|统一|[\\s，。,.!！~～、？?]"),"")
    private fun followUp(text:String,now:ZonedDateTime,input:AnalysisInput):Triple<Classification,RecognizedEvent,List<Evidence>>? {
        if(text.length>40)return null
        val back=Evidence(REFERS_BACK,"")
        fun nameless(intent:EventIntent,at:ai.tasksense.core.quick.QuickEvent?,vararg marks:Evidence)=build(intent,"刚才说的事",at?.date,at?.time,null,null,false,input.timezone,at?.time!=null&&!dayName.containsMatchIn(text)).let{it.copy(third=it.third+back+marks)}
        shift.find(text)?.takeIf{!Regex("我|迟到|堵车").containsMatchIn(text)}?.let{m->
            val half=m.groupValues[5].isNotEmpty();val count=if(half)0 else QuickAdd.parse("${m.groupValues[2]}分钟后x",now)?.let{Duration.between(now.withSecond(0).withNano(0),it.date!!.atTime(it.time).atZone(now.zone)).toMinutes().toInt()}?:return null
            val minutes=if(half)30 else if(m.groupValues[4]=="分钟")count else count*60+(if(m.groupValues[3].isNotEmpty())30 else 0)
            val mark=Evidence(SHIFT,"${if(m.groupValues[1] in setOf("提前","提早","早"))-minutes else minutes}")
            val subject=rest(text.replaceRange(m.range,""))
            if(subject.length<2)return nameless(EventIntent.UPDATE,null,mark)
            val name=name(text.substring(0,m.range.first),now).ifEmpty{subject}
            return build(EventIntent.UPDATE,name,null,null,null,null,false,input.timezone,false).let{it.copy(third=it.third+mark)}
        }
        if(dropped.containsMatchIn(text)&&rest(text.replace(dropped,"")).length<2)return nameless(EventIntent.CANCEL,if(day.containsMatchIn(text))quick(day.find(text)!!.value,now)else null)
        if(clock.containsMatchIn(text)&&Regex("^(?:那|要不|还是|不如|干脆|改|换)").containsMatchIn(text)&&rest(text).isEmpty())return nameless(EventIntent.UPDATE,quick(clocked(text),now))
        return null
    }
    private fun clocked(text:String)=text.replace(Regex("^(?:那就?|要不|还是|不如|干脆|改|换|到|成|为|在)+"),"")
    private fun changed(text:String,intent:EventIntent,now:ZonedDateTime,input:AnalysisInput):Triple<Classification,RecognizedEvent,List<Evidence>>? {
        val cue=(if(intent==EventIntent.CANCEL)cancel else change).find(text)?:return null
        val before=text.substring(0,cue.range.first);val after=text.substring(cue.range.last+1)
        val when_=if(intent==EventIntent.CANCEL)quick(before,now)else quick(after,now)?.let{if(day.containsMatchIn(after)||!day.containsMatchIn(before))it else quick((day.find(before)?.value?:"")+after,now)?:it}
        // The name is what stands before the cue, without the old time.
        val clauses=before.split(Regex("[，。,；;！!]")).map{name(it,now)}.filter{it.isNotEmpty()&&!Regex("^(?:因|由于|我|今天|通知|临时)").containsMatchIn(it)||it.length in 2..12&&meet.containsMatchIn(it)}
        val name=clauses.lastOrNull()?:Regex("([\u4e00-\u9fa5]{0,3}球)").find(before)?.value?:name(after.substringBefore("，"),now)
        if(name.isEmpty()||name.length<2&&name!="球"||intent==EventIntent.UPDATE&&when_?.date==null&&when_?.time==null)return null
        val task=!meet.containsMatchIn(name)&&(Regex("交|给|发|作业|报告|材料|论文|截止").containsMatchIn(text))
        return build(intent,name,when_?.date,when_?.time,if(intent==EventIntent.UPDATE)when_?.place else null,null,task,input.timezone,
            when_?.time!=null&&!dayName.containsMatchIn(text))
    }
    private fun name(part:String,now:ZonedDateTime):String {
        val value=part.replace(Regex("^(?:通知|提醒|温馨提示)[:：]?|^因.{0,4}(?=下|周|明|今)|原定|原来的?|那个|咱们?的?|我们的?|您的|你的|可以|可能|时间|^把|原先布置的?|的?截止|(?:这一项)?整个$|暂且$|不用.*$|的$"),"").trim()
        return neat((quick(value,now)?.let{q->listOfNotNull(q.title.takeIf(String::isNotBlank)).joinToString()}?:value).removePrefix("的").removeSuffix("已").removeSuffix("时间"))
    }
    /** Words that the sentence reader would take for something else. */
    private fun quick(text:String,now:ZonedDateTime)=QuickAdd.parse(text.replace(Regex("提前\\s*\\d+\\s*分钟"),"提前").replace(Regex("过[去来](?=找|见|拿|取|开|聊)"),"").replace("帮我带","帮我捎").replace("给我带","给我捎").replace(Regex("带(?=来|给)"),"捎")
        .replace(Regex("(?:学分|第|¥|￥)\\s*[\\d.]+"),"").replace(Regex("\\d{3}[- ]\\d{3}[- ]\\d{3,}|\\d{9,}"),"").replace("下班前","今天前").replace(Regex("号(?=晚|早|上|下|中)"),"号 ")
        .replace(Regex("\\d+(?:\\.\\d+)?元"),""),now)
    private val chatter=Regex("^(?:同学们?|各位(?:同学|老师|家长)?|大家|全体.{0,4}|师弟|师妹|师兄|师姐|亲|亲爱的.{0,4}|您好|你好|好的|嗯|那个|通知|提醒|温馨提示|老师|宝|哥|姐|辛苦了?|谢谢|收到请回复|逾期不(?:收|候)|不要迟到|别迟到|不得缺席|全体到场|请知悉|请及时归还|请保持电话畅通|需要的.*|四缺一.*|别来早了|哈|老地方|需要.*找.*|别错过|可以吗.*|要不就.*|别忘了?投?|下来拿一下|一定要来啊?|来玩啊?|场地.*好了|大家提前.*|请提前.*|提前到.*)[!！~～]*$")
    private fun title(text:String,quick:ai.tasksense.core.quick.QuickEvent,input:AnalysisInput):String {
        // The clause that says what happens gives the name, with whatever it is about standing before the time: "回执…前交学习委员".
        val clauses=text.split(Regex("[，。,；;！!？?\\n]")).map{it.trim()}.filter{it.isNotEmpty()&&!chatter.containsMatchIn(it)}
        fun says(clause:String)=neat(quick(clause,input.anchor.atZone(ZoneId.of(input.timezone)))?.title?.split('，')?.joinToString(""){it.trim()}.orEmpty())
        val main=clauses.firstOrNull{(meet.containsMatchIn(it)||deliver.containsMatchIn(it)||limit.containsMatchIn(it))&&says(it).length>=2}?:clauses.firstOrNull().orEmpty()
        val at=clauses.indexOf(main);var value=says(main)
        if(value.length<=4) {
            val before=clauses.getOrNull(at-1)?.let(::says).orEmpty();val after=clauses.getOrNull(at+1)?.let(::says).orEmpty()
            value=if(before.length in 2..14)"$before，$value"else if(after.length in 2..14)"$value，$after"else value
        }
        value=value.trim('，')
        if(value.isEmpty())value=neat(quick.title).ifEmpty{quick.place?.let{"去$it"}?:quick.bring?.let{"带$it"}?:neat(text).take(20)}
        if(quick.bring!=null&&value.length<=4&&!value.contains(quick.bring))value="$value，带${quick.bring}"
        val sender=input.title?.trim()?.takeIf{it.length in 2..8&&input.sourceKind==SourceKind.SYSTEM_NOTIFICATION&&!it.any(Char::isDigit)&&!it.contains("群")}
        if(sender!=null&&value.contains('我'))value="$value（$sender）"
        return safe(value)
    }
    private fun safe(value:String)=PrivacyGuard.redactFixture(value).orEmpty().take(40)
    private fun neat(value:String):String {
        var v=value.replace('捎','带').trim().replace(Regex("^[早晚](?=把|给|交|去|来)"),"")
        v=v.replace(Regex("^(?:(?:同学们|各位|大家|你们?|您们?|咱们?|我们|师弟|师妹|老师|那|就|请|麻烦|劳驾|务必|记得|别忘了?|抽空|有空|尽快|抓紧|赶紧|需要|得|该|要|会|统一|及时|已经?成功|已购?(?=预约|[GDCKTZ]\\d)|预约的?(?=.{2})|预订的?|购买的?|已购|于|将|在|去(?=[\u4e00-\u9fa5]{2,}(?:盖|取|拿|找))|的)[，,\\s]*)+"),"")
        v=v.replace(Regex("^把(.{1,15}?)(交|发|传|给|还|捎|带|寄|送|填|写|改|整理|打印|拿|准备)"),"$1$2")
        v=v.replace(Regex("(?:哈|啊|吧|呀|哦|啦|呗|嘛|哟|喔|了哈|一下|就行|就好|可以吗|行吗|好吗|怎么样)+[？?!！~～]*$"),"").replace(Regex("(?<=[交到取换缴])了$"),"").replace(Regex("一下(?=这个|那个)"),"")
        return v.trim(' ','，',',','。','、','；','！','!','~','～','？','?')
    }
    private fun build(intent:EventIntent,title:String,date:LocalDate?,time:LocalTime?,place:String?,bring:String?,task:Boolean,timezone:String,clockOnly:Boolean):Triple<Classification,RecognizedEvent,List<Evidence>> {
        val zone=ZoneId.of(timezone);val at=if(date!=null&&time!=null)date.atTime(time).atZone(zone)else null
        val field=if(date==null)null else TemporalField(date,at?.toLocalTime(),timezone,if(at!=null)TimePrecision.EXACT else TimePrecision.DATE_ONLY,at?.toInstant())
        val name=if(task&&place!=null&&!title.contains(place))"$title（$place）"else title
        val event=RecognizedEvent(if(task)EntityType.TASK else EntityType.MEETING,intent,name.ifBlank{"安排"}.take(60),
            task=if(task)TaskFields(name,field,"你",listOfNotNull(bring))else null,meeting=if(task)null else MeetingFields(field,place))
        return Triple(when(intent){EventIntent.CANCEL->Classification.CANCEL;EventIntent.UPDATE->Classification.UPDATE;else->Classification.valueOf(event.type.name)},event,if(clockOnly)listOf(Evidence(CLOCK_ONLY,""))else emptyList())
    }
}
