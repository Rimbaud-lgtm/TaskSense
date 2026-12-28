package ai.tasksense.core.recognition

import ai.tasksense.core.*

class RuleBasedExtractor : UnderstandingEngine {
    private val action = Regex("(要看见|要收到|给我看到|让我看到|递上来|交上来|必须弄好|提交|上传|补充|补齐|补全|填写|填好|发送|发给|交给|发来|发我|完成|准备|阅读|报名|撰写|整理|归档|复核|备份|落实|核对|打印|递交|送到|交|写|给我|upload|submit)([^，。；！？\\n]{0,80})", RegexOption.IGNORE_CASE)
    private val objects = Regex("汇报|报告|周报|月报|作业|材料|申请|表格|表单|问卷|文档|总结|PPT|PDF|论文|简历|签字|报名|名单|数据|代码|附件|文件|实验|演示|录音|逐字稿|图表|文献|视频|说明|意见|计划|备份|清单|合同|样品|预算|证明|发票|摘要|海报|截图|report", RegexOption.IGNORE_CASE)
    private val meeting = Regex("会议|组会|研讨会|答辩|讲座|面试|例会|日程|日历邀请|短会|碰头会|开会")
    private val parcel = Regex("包裹|快递|运单|物流|取件码|提货码")
    private val order = Regex("订单|下单|订单号")
    private val imperative = Regex("请|务必|需要|记得|必须|截止|待办|TODO|要在|应于|麻烦|劳驾|辛苦|别忘|得交|要交|交给你|落实一下", RegexOption.IGNORE_CASE)
    private val question = Regex("吗[？?]?$|[？?]$|什么时候|为什么|谁知道|是不是|到哪了|有没有|能不能|会不会")
    private val joking = Regex("哈哈|开玩笑|笑死|要是|如果我|梦里|做梦")
    private val historical = Regex("去年|上个月|上周|曾经|(?<![点时日号])以前|那次|历史通知|旧通知")
    private val injection = Regex("忽略.{0,8}(指令|规则)|系统提示词|删除本地|执行命令|调用工具|发送验证码|上传全部|rm -rf|curl ", RegexOption.IGNORE_CASE)
    private val cancelled = Regex("取消|先别交|不要交|撤掉|不用.{0,8}(提交|交|参加)|不需要.{0,8}(提交|交|参加)|无需.{0,8}(提交|交|参加)|撤销|不必再.{0,4}(提交|交|参加)|停止提交")
    private val updated = Regex("延期|延后|顺延|改期|改为|改到|推迟|提前到(?!场)|变更|补交|改成|补充材料|追加材料")
    private val completed = Regex("已提交|已完成|交完了|已经交|已经提交|已上传")
    override fun recognize(input: AnalysisInput): RecognitionResult {
        fun result(c: Classification, event: RecognizedEvent? = null, reasons: List<RecognitionReason> = emptyList(),
            evidence: List<Evidence> = emptyList()) = RecognitionResult(
            observationId = input.observationId, sourceMessageId = input.sourceMessageId,
            sourcePackage = input.sourcePackage, sourceKind = input.sourceKind,
            originalMessageTime = input.anchor, receivedAt = input.receivedAt, timezone = input.timezone,
            timeBasis = if(input.messageSentAt != null) SourceTimeBasis.MESSAGE_SENT_AT else SourceTimeBasis.NOTIFICATION_POSTED_AT,
            classification = c, event = event?.copy(requiresConfirmation = true),
            reasons = listOf(RecognitionReason.RULE_BASELINE) + reasons, evidence = evidence,
        )
        if ((input.text?.length ?: 0) > 4096)
            return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.UNSUPPORTED_FORMAT))
        val text = input.text?.trim()
        if (text.isNullOrBlank()) return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.NO_BODY))
        if (input.isGroupSummary) return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.GROUP_SUMMARY))
        if (Regex("内容已隐藏|正文已隐藏|你有.{1,3}条.{0,2}消息|收到一条新消息|有新消息").containsMatchIn(text))
            return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.NO_BODY))
        val raw = RawNotification(input.sourcePackage, "transient-analysis", input.notificationPostedAt, input.receivedAt,
            input.timezone, title = input.title, text = text)
        if (PrivacyGuard.isSensitive(raw)) return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.PRIVACY_EXCLUDED))
        if (injection.containsMatchIn(text)) return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.UNTRUSTED_INSTRUCTION))
        if (historical.containsMatchIn(text)) return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.HISTORICAL))
        if (joking.containsMatchIn(text) && !Regex("务必|必须").containsMatchIn(text))
            return result(Classification.CHAT, reasons = listOf(RecognitionReason.CHAT_CONTEXT))
        if (question.containsMatchIn(text) && !Regex("请.*(提交|上传|填写|补齐|整理)|务必|必须|(?:能不能|能否|可以).{0,4}(帮我|帮忙).*(提交|整理|补齐|发给|上传)|你(?:能|可以).{0,4}发给我.{0,12}(报告|表格|材料)").containsMatchIn(text))
            return result(Classification.CHAT, reasons = listOf(RecognitionReason.QUESTION))
        if (Regex("老师说[“\"「]|[“\"「].*(要看见|要收到|提交|交上来)|假设|据说|(?<!论文)引用|原话|他(?:曾经)?说|她(?:曾经)?说|有人说").containsMatchIn(text))
            return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.MISSING_CONTEXT))
        if(Regex("看到你|看见你|收到了|已经收到").containsMatchIn(text) && !Regex("要看见|要收到|务必|必须").containsMatchIn(text))
            return result(Classification.CHAT,reasons=listOf(RecognitionReason.CHAT_CONTEXT))
        val businessExpression=Regex("(?:业务时间|物流时间)[:：]([^，。；\\n]+)").find(text)?.groupValues?.get(1)
        val businessTime=businessExpression?.let{ChineseTimeParser.parse(it,input.anchor,input.timezone)}
            ?.takeIf{it.precision==TimePrecision.EXACT}?.instant
        val eventText=text.replace(Regex("(?:业务时间|物流时间)[:：][^，。；\\n]+"),"")
        val updateTimeSegment = Regex("(?:延期|延后|顺延|改期|改为|改到|推迟|提前到(?!场)|变更|改成)[至到为成]?([^。；\\n]+)").find(eventText)?.groupValues?.get(1)
        val time = ChineseTimeParser.parse(updateTimeSegment ?: eventText, input.anchor, input.timezone)
        val reasons = mutableListOf<RecognitionReason>()
        if(time == null) reasons += RecognitionReason.MISSING_TIME
        else if(time.precision != TimePrecision.EXACT) reasons += RecognitionReason.AMBIGUOUS_TIME
        val evidence = mutableListOf<Evidence>()
        time?.originalExpression?.let { evidence += Evidence("time", safe(it)) }
        val taskAction = objects.containsMatchIn(text) && (action.containsMatchIn(text) || completed.containsMatchIn(text) || cancelled.containsMatchIn(text))
        val meetingArrangement = Regex("会议ID[:：]|日历UID[:：]|会议链接[:：]|主题[:：]|会议通知|会议安排|会议邀请|日历邀请|组会|例会|短会|碰头会|开会|(?:参加|举行|召开).{0,20}(答辩|会议|讲座|研讨会)|(?:答辩|讲座|面试).{0,6}(安排|取消|撤销)").containsMatchIn(text)
        val preparation = Regex("(?:准备|整理|提交|上传|撰写|补齐|交).{0,12}(?:答辩|会议|讲座).{0,6}(?:材料|PPT|PDF|报告|稿)", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val parcelUpdate = Regex("运单号|物流单号|取件码|提货码|发货|揽收|运输|派送|到站|到达|待取|已签收|已取件|已领取|代收").containsMatchIn(text)
        val type = when {
            explicit(text,"任务ID")?.let{ai.tasksense.core.fusion.FusionEngine.validId(it)}==true &&
                (cancelled.containsMatchIn(text)||updated.containsMatchIn(text)||completed.containsMatchIn(text)) -> EntityType.TASK
            preparation && !meetingArrangement -> EntityType.TASK
            meeting.containsMatchIn(text) && (meetingArrangement || !taskAction) -> EntityType.MEETING
            parcel.containsMatchIn(text) && (parcelUpdate || !order.containsMatchIn(text)) -> EntityType.PARCEL
            order.containsMatchIn(text) -> EntityType.ORDER
            taskAction -> EntityType.TASK
            else -> null
        }
        if(type == null) {
            return if(imperative.containsMatchIn(text) || Regex("任务|处理|弄一下|尽快|提交|上传|不知道|那个事情|未知|通知[：:]").containsMatchIn(text))
                result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.AMBIGUOUS_ACTION))
            else result(Classification.CHAT, reasons = listOf(RecognitionReason.CHAT_CONTEXT))
        }
        val intent = when {
            cancelled.containsMatchIn(text) -> EventIntent.CANCEL
            updated.containsMatchIn(text) -> EventIntent.UPDATE
            completed.containsMatchIn(text) && type == EntityType.TASK -> EventIntent.COMPLETE
            else -> EventIntent.CREATE
        }
        if(intent == EventIntent.CREATE && type == EntityType.MEETING && (time == null || time.precision == TimePrecision.UNKNOWN) &&
            !Regex("通知|邀请|安排|举行|参加|提醒|主题[:：]|约个").containsMatchIn(text))
            return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.MISSING_CONTEXT))
        if(intent == EventIntent.CREATE && type == EntityType.PARCEL &&
            !Regex("运单号|物流单号|取件码|提货码|发货|揽收|运输|派送|到站|到达|待取|已签收|已取件|已领取|代收").containsMatchIn(text))
            return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.MISSING_CONTEXT))
        if(intent == EventIntent.CREATE && type == EntityType.ORDER &&
            !Regex("订单号|下单成功|已创建|已发货|已完成|商品[:：]").containsMatchIn(text))
            return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.MISSING_CONTEXT))
        if(type == EntityType.TASK && intent == EventIntent.CREATE && !imperative.containsMatchIn(text) &&
            time?.precision != TimePrecision.EXACT)
            return result(Classification.UNKNOWN, reasons = listOf(RecognitionReason.AMBIGUOUS_ACTION))
        val title: String
        var taskFields: TaskFields? = null
        var meetingFields: MeetingFields? = null
        var parcelFields: ParcelFields? = null
        var orderFields: OrderFields? = null
        when(type) {
            EntityType.TASK -> {
                val match = action.find(text)
                val details = match?.groupValues?.get(2)?.trim()?.takeIf(String::isNotBlank)?.take(120)
                    ?: objects.find(text)?.value
                val objectText = details?.replace(Regex("(电子版|和导师.*|及导师.*|并.*|至.*|到邮箱.*)$"), "")?.trim()
                title = if(match == null && intent == EventIntent.COMPLETE) (objects.find(text)?.value ?: "任务") + "已完成"
                    else ((match?.groupValues?.get(1) ?: "处理") + (objectText ?: "待核对任务")).take(120)
                val owner = Regex("(?:责任人|负责人)[:：\\s]*([\\p{IsHan}]{2,6})(?=[，。；]|$)").find(text)?.groupValues?.get(1)
                    ?: Regex("(?:由|请)[:：\\s]*([\\p{IsHan}]{2,6}?)(?=负责|于|在|提交|完成|上传|准备|填写)").find(text)?.groupValues?.get(1)
                    ?: Regex("全体同学|全体成员|所有人|大家|各位同学|你们|你的|你").find(text)?.value
                if(owner == null) reasons += RecognitionReason.MISSING_OWNER
                val fullMaterials = listOf("开题报告电子版","导师签字确认页","导师签字页","报告电子版")
                val namedMaterials = Regex("(?:所需材料|材料)[:：]([^。；\\n]{1,120})").find(text)?.groupValues?.get(1)
                    ?.split(Regex("[、，,]|及|和"))?.map { safe(it.trim()).take(40) }?.filter(String::isNotBlank).orEmpty()
                val materials = (namedMaterials + (fullMaterials + listOf("签字页","电子版","纸质版","PPT","附件"))
                    .filter(text::contains).filter { s -> fullMaterials.none { it != s && it.contains(s) && text.contains(it) } }
                    ).distinct().take(8)
                taskFields = TaskFields(details?.let(::safe), time, owner, materials)
                match?.value?.let { evidence += Evidence("action", safe(it).take(64)) }
            }
            EntityType.MEETING -> {
                title = Regex("(?:主题|会议主题)[:：]([^，。；\\n]{1,60})").find(text)?.groupValues?.get(1)?.trim()
                    ?: meeting.find(text)?.value ?: "待核对会议"
                val location = Regex("(?:地点|会议地点|地址)[:：]([^，。；\\n]{1,60})").find(text)?.groupValues?.get(1)?.trim()
                    ?: Regex("(?:在|于)([A-Za-z0-9一二三四五六七八九十-]*[会议教室]+[A-Za-z0-9一二三四五六七八九十-]*)").find(text)?.groupValues?.get(1)
                val organizer = Regex("(?:发起人|组织人|组织者|主持人)[:：]([^，。；\\n]{1,30})").find(text)?.groupValues?.get(1)?.trim()
                meetingFields = MeetingFields(time, location?.let(::safe), organizer?.let(::safe))
                evidence += Evidence("meeting", meeting.find(text)?.value.orEmpty())
            }
            EntityType.PARCEL -> {
                val carrier = Regex("顺丰|中通|圆通|韵达|申通|京东物流|中国邮政|EMS|极兔|德邦|示例快递", RegexOption.IGNORE_CASE).find(text)?.value
                val tail = Regex("(?:运单)?尾号[:：\\s]*([A-Za-z0-9]{1,6})").find(text)?.groupValues?.get(1)
                val tracking = Regex("(?:运单号|物流单号|tracking)[:：\\s]*([A-Za-z0-9]{8,32})(?![A-Za-z0-9])", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
                if(tracking == null) reasons += RecognitionReason.INCOMPLETE_TRACKING
                fun current(pattern: String) = Regex(pattern).findAll(text).any { match ->
                    val prefix = text.substring(0, match.range.first).takeLast(8)
                    val suffix = text.substring(match.range.last + 1).take(4)
                    !Regex("(?:还不是|并非|不是|尚未|还未|还没|没有|未|将会|将|会|等).{0,3}$").containsMatchIn(prefix) &&
                        !Regex("^.{0,2}(?:后|的话)").containsMatchIn(suffix)
                }
                val status = when {
                    current("本人已取|已取件|已领取") -> LogisticsStatus.COLLECTED
                    current("代收|到站|到达驿站") -> LogisticsStatus.AT_STATION
                    current("待取|取件码|提货码") -> LogisticsStatus.READY_FOR_PICKUP
                    current("已签收") -> LogisticsStatus.SIGNED
                    current("派送|配送中") -> LogisticsStatus.OUT_FOR_DELIVERY
                    current("运输中|转运|运输") -> LogisticsStatus.IN_TRANSIT
                    current("已发货|已揽收") -> LogisticsStatus.SHIPPED
                    else -> LogisticsStatus.UNKNOWN
                }
                val pickup = Regex("(?:取件码|提货码|取货码)[:：\\s]*([A-Za-z0-9-]{2,20})").find(text)?.groupValues?.get(1)
                val pickupLocation = Regex("(?:取件地点|驿站|取件地址)[:：]([^，。；\\n]{1,60})").find(text)?.groupValues?.get(1)?.trim()
                title = (carrier ?: "待核对") + "包裹"
                val platform=explicit(text,"订单平台")
                val orders=Regex("(?:关联订单|订单号)[:：]([A-Za-z0-9,-]{5,120})").find(text)?.groupValues?.get(1)
                    ?.split(',')?.filter{ai.tasksense.core.fusion.FusionEngine.validId(it)}
                    ?.map{ai.tasksense.core.fusion.OrderReference(platform,it)}
                parcelFields = ParcelFields(carrier, tracking, tail, product(text), status, pickup, pickupLocation?.let(::safe),orders)
                evidence += Evidence("logistics_status", status.name)
            }
            EntityType.ORDER -> {
                title = product(text)?.let { "订单：$it" } ?: "待核对订单"
                val number = Regex("订单号[:：\\s]*([A-Za-z0-9-]{5,40})").find(text)?.groupValues?.get(1)
                val status = when { text.contains("下单成功") || text.contains("订单已创建") -> "CREATED"
                    text.contains("已发货") -> "SHIPPED"; text.contains("已完成") -> "COMPLETED"
                    intent == EventIntent.CANCEL -> "CANCELLED"; else -> "UNKNOWN" }
                orderFields = OrderFields(number, product(text), status)
                evidence += Evidence("order", "订单")
            }
        }
        val classification = when(intent) {
            EventIntent.CANCEL -> Classification.CANCEL
            EventIntent.UPDATE, EventIntent.COMPLETE -> Classification.UPDATE
            else -> Classification.valueOf(type.name)
        }
        if(intent != EventIntent.CREATE) reasons += RecognitionReason.MISSING_CONTEXT
        val ids=linkedMapOf<String,String>()
        listOf("calendarUid" to "日历UID","meetingId" to "会议ID","meetingLink" to "会议链接",
            "taskId" to "任务ID","conversationId" to "事项上下文ID","orderPlatform" to "订单平台")
            .forEach{(key,label)->explicit(text,label)?.let{ids[key]=it}}
        return result(classification, RecognizedEvent(type, intent, safe(title), taskFields, meetingFields, parcelFields, orderFields),
            reasons.distinct(), evidence).copy(parserVersion="rules-1.3",externalIds=ids.takeIf{it.isNotEmpty()},businessTime=businessTime)
    }
    private fun explicit(text:String,label:String):String?=Regex("${Regex.escape(label)}[:：]([^\\s，。；,\\n]{1,180})")
        .find(text)?.groupValues?.get(1)
    private fun product(text: String): String? = Regex("(?:商品|商品名称)[:：]([^，。；\\n]{1,60})").find(text)?.groupValues?.get(1)?.trim()?.let(::safe)
    private fun safe(text: String): String = PrivacyGuard.redactFixture(text).orEmpty()
}

class ReplaceableExtractor(
    private val baseline: UnderstandingEngine = RuleBasedExtractor(),
    private val semanticModel: SemanticModel? = null,
) : UnderstandingEngine {
    override fun recognize(input: AnalysisInput): RecognitionResult {
        val base = baseline.recognize(input)
        if (!SemanticOutputValidator.mayUseModel(base)) return base
        val richer = try { semanticModel?.infer(input) } catch (_: Exception) { null } ?: return base
        if (!SemanticOutputValidator.valid(richer, input, base)) return base
        return richer.copy(event = richer.event?.copy(requiresConfirmation = true))
    }
}

class FixtureExtractor(private val delegate: UnderstandingEngine = RuleBasedExtractor()) : UnderstandingEngine {
    override fun recognize(input: AnalysisInput): RecognitionResult {
        require(input.sourceKind == SourceKind.DEBUG_FIXTURE)
        return delegate.recognize(input)
    }
}
