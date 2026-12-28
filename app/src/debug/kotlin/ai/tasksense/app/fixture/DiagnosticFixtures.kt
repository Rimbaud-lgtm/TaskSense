package ai.tasksense.app.fixture

import ai.tasksense.core.*
import java.time.Instant

data class FixtureSpec(val id: String, val label: String, val input: RawNotification)
object DiagnosticFixtures : SourceAdapter {
    const val enabled = true
    override val kind = SourceKind.DEBUG_FIXTURE
    private val anchor = Instant.parse("2026-10-08T02:00:00Z")
    val samples: List<FixtureSpec> = listOf(
        sample("wechat_task", "模拟 · 微信作业任务", "示例课程群", "请全体同学周五17:00前提交开题报告。"),
        sample("chat", "模拟 · 普通闲聊", "示例讨论群", "哈哈，明天还得写论文，晚饭吃什么？"),
        sample("jd_ship", "模拟 · 京东发货", "示例物流", "包裹已发货，物流公司示例快递，运单号 DEMO123456789012。"),
        sample("cainiao_arrival", "模拟 · 菜鸟到站", "示例驿站", "包裹已到站，运单号 DEMO123456789012，取件码 8-1234。"),
        sample("alipay_pickup", "模拟 · 支付宝待取", "示例生活服务", "包裹待取件，运单号 DEMO123456789012，取件码 8-1234。"),
        sample("mail_update", "模拟 · 邮箱组会延期", "示例组会邮件", "原定今天15:00的组会延期至明天16:00，地点示例会议室。"),
        sample("meeting", "模拟 · 会议日程", "示例会议", "明天上午10:30组会，主题：示例实验汇报，地点：示例会议室，发起人：示例老师。"),
        sample("order", "模拟 · 购物订单", "示例订单", "订单已创建，订单号 DEMOORDER20261008，商品：示例台灯。"),
        sample("cancel", "模拟 · 任务取消", "示例任务", "原提交报告安排取消，不需要提交。"),
        sample("unknown", "模拟 · 无法确定", "示例不完整消息", "请尽快处理那个事情。"),
    )
    private fun sample(id: String, label: String, title: String, text: String): FixtureSpec =
        FixtureSpec(id, label, RawNotification(
            packageName = "fixture.$id", notificationKey = "fixture-key-$id",
            postedAt = anchor, receivedAt = anchor, timezone = "Asia/Shanghai",
            title = title, text = text, kind = kind, fixtureLabel = label, sourceVersion = "synthetic-v1",
        ))
    fun inject(id: String, sink: ObservationSink): Boolean =
        samples.firstOrNull { it.id == id }?.let { sink.enqueue(it.input.copy(receivedAt = Instant.now())) } ?: false
    val fusionSamples:List<FixtureSpec> = listOf(
        fusion("parcel-jd","京东发货（首条需确认）","jd","顺丰包裹已发货；运单号：SF123456789012；订单平台：JD；关联订单：DEMO-O001；物流时间：2026年10月8日09:00"),
        fusion("parcel-cainiao","菜鸟到站","cainiao","顺丰包裹到达驿站；运单号：SF123456789012；取件码：8-1234；物流时间：2026年10月8日12:00"),
        fusion("parcel-taobao","淘宝乱序运输通知","taobao","顺丰包裹运输中；运单号：SF123456789012；物流时间：2026年10月8日10:00"),
        fusion("parcel-alipay","支付宝本人取件","alipay","顺丰包裹本人已取件；运单号：SF123456789012；物流时间：2026年10月8日14:00"),
        fusion("parcel-tail","仅尾号，必须审核","cainiao","顺丰包裹待取件；运单尾号：9012；物流时间：2026年10月8日13:00"),
        fusion("parcel-other","同尾号的另一包裹","jd","顺丰包裹已发货；运单号：SF999999789012；订单平台：JD；关联订单：DEMO-O001；物流时间：2026年10月8日09:00"),
        fusion("order-jd","京东订单，多包裹关联","jd","订单已创建；订单号：DEMO-O001；商品：模拟文具；订单平台：JD"),
        fusion("meeting-wechat","微信会议（首条需确认）","wechat","会议通知；主题：模拟工程评审；明天14点；地点：示例A室；会议ID：DEMO-M001；发起人：示例团队"),
        fusion("meeting-mail","邮件同一会议","mail","会议通知；主题：模拟工程评审；明天14点；地点：示例A室；会议ID：DEMO-M001；发起人：示例团队"),
        fusion("meeting-change","会议改期改地点，需审核","mail","会议更新；主题：模拟工程评审；改期至后天16点；地点：示例B室；会议ID：DEMO-M001"),
        fusion("meeting-cancel","会议取消，需审核","wechat","会议取消；主题：模拟工程评审；会议ID：DEMO-M001"),
        fusion("meeting-other","同标题不同会议","mail","会议通知；主题：模拟工程评审；后天10点；地点：示例C室；会议ID：DEMO-M002"),
        fusion("task-wechat","微信任务（首条需确认）","wechat","请明天17点提交示例报告；任务ID：DEMO-T001；负责人：示例同学；所需材料：电子版"),
        fusion("task-material","任务补充材料","mail","请补充示例报告材料；任务ID：DEMO-T001；所需材料：签字页"),
        fusion("task-change","任务截止修改，需审核","mail","请提交示例报告；截止改为后天17点；任务ID：DEMO-T001"),
    )
    private fun fusion(id:String,label:String,source:String,text:String)=FixtureSpec(id,"模拟 · $label",RawNotification(
        "fixture.fusion.$source","synthetic-$id",anchor,anchor,"Asia/Shanghai",text=text,kind=kind,fixtureLabel="模拟 · $label"))
    fun injectFusion(id:String,sink:ObservationSink):Boolean=fusionSamples.firstOrNull{it.id==id}
        ?.let{sink.enqueue(it.input.copy(receivedAt=Instant.now()))}?:false
}
