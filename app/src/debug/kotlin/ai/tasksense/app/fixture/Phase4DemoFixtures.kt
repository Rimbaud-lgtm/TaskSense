package ai.tasksense.app.fixture

import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Fictional, current-session scenarios for one concentrated experience. No real app or account is accessed. */
object Phase4DemoFixtures {
    private var session=UUID.randomUUID().toString().take(8).uppercase()
    private var anchor=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
    fun newSession(){session=UUID.randomUUID().toString().take(8).uppercase();anchor=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES)}
    val samples:List<FixtureSpec> get(){
        val zone=ZoneId.systemDefault()
        fun time(seconds:Long)=DateTimeFormatter.ofPattern("yyyy年M月d日HH:mm").format(anchor.plusSeconds(seconds).atZone(zone))
        val tracking="SF"+(990000000000L+(session.hashCode().toLong().and(0x7fffffff)%999999)).toString()
        val task="DEMO4-T$session";val meeting="DEMO4-M$session"
        fun item(id:String,label:String,source:String,text:String)=FixtureSpec(id,"集中体验 · 模拟$label",RawNotification(
            "fixture.phase4.$source","phase4-$session-$id",anchor,anchor,zone.id,text=text,kind=SourceKind.DEBUG_FIXTURE,fixtureLabel="模拟$label"))
        return listOf(
            item("chat","普通聊天","chat","哈哈，今晚吃什么？实验室窗外的晚霞真好看。"),
            item("task","明确任务（确认后提醒）","task","请于${time(120)}提交模拟课程报告；任务ID：$task；负责人：虚构同学"),
            item("parcel-jd","京东发货（首条确认）","jd","顺丰包裹已发货；运单号：$tracking；商品：虚构课程文具"),
            item("parcel-cainiao","菜鸟到站（同包裹）","cainiao","顺丰包裹到达驿站；运单号：$tracking；取件码：D-0001"),
            item("parcel-alipay","支付宝待取（同包裹）","alipay","支付宝物流：顺丰包裹待取件；运单号：$tracking；取件码：D-0001"),
            item("meeting","会议邀请（首条确认）","mail","会议通知；主题：模拟课程走查；${time(480)}；会议ID：$meeting；地点：虚构A室"),
            item("meeting-change","会议改期（需审核）","chat","会议改期；主题：模拟课程走查；改为${time(1080)}；会议ID：$meeting；地点：虚构B室"),
            item("meeting-cancel","会议取消（需审核）","mail","会议取消；主题：模拟课程走查；会议ID：$meeting"),
            item("oral-task","口语任务与明晚半点","oral","劳驾把实验说明补齐，明晚七点半发给助教；任务ID：DEMO45-O$session"),
            item("preparation-task","答辩材料是任务","oral","记得准备答辩材料，时刻等教务确认；任务ID：DEMO45-P$session"),
            item("question-chat","询问不等于任务","oral","明天是不是还要交报告呀？我只是确认一下。"),
            item("vague-task","下周不猜时刻","oral","请整理文献清单，下周提交，具体日期时刻未定；任务ID：DEMO45-V$session"),
            item("p5-incoming","incoming · 5分钟交付（需开启模拟自动创建）","p5","5分钟后要看见你的汇报表格").let{
                it.copy(input=it.input.copy(messageContext=MessageContext(MessageDirection.INCOMING,RecipientScope.DIRECT_CURRENT_USER,true)))},
            item("p5-outgoing","outgoing · 指派他人，保留审核","p5","5分钟后要看见你的汇报表格").let{
                it.copy(input=it.input.copy(messageContext=MessageContext(MessageDirection.OUTGOING,RecipientScope.DIRECT_CURRENT_USER,true)))},
            item("p5-unknown","unknown · 身份不明，保留审核","p5","5分钟后要看见你的汇报表格"),
            item("p5-meeting","incoming · 明确参加日程","p5-meeting","请你参加${time(900)}组会；主题：模拟计划复核").let{
                it.copy(input=it.input.copy(messageContext=MessageContext(MessageDirection.INCOMING,RecipientScope.DIRECT_CURRENT_USER,true)))},
        )
    }
    fun inject(id:String,sink:ObservationSink):Boolean=samples.firstOrNull{it.id==id}?.let{
        val now=Instant.now();sink.enqueue(it.input.copy(postedAt=now,receivedAt=now))
    }?:false
}
