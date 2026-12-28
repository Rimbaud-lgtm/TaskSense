package ai.tasksense.app.ui

import ai.tasksense.app.diagnostics.*
import ai.tasksense.app.fixture.DiagnosticFixtures
import ai.tasksense.app.fixture.Phase4DemoFixtures
import ai.tasksense.app.fusion.FusionScreen
import ai.tasksense.app.recognition.RecognitionScreen
import ai.tasksense.app.reminder.ReminderScreen
import ai.tasksense.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Diagnostic and experimental pages kept from earlier versions. Reached only through 关于 → 开发者选项. */
internal val ToolNames=linkedMapOf(4 to "识别记录",5 to "事件合并与拆分",6 to "提醒与试验功能",1 to "监听诊断",2 to "最近的通知观察",3 to "模拟通知",7 to "模拟体验")
@Composable internal fun ToolPage(home:HomeController,page:Int,host:HostState,actions:HostActions) {
    val app=home.app;val permission=host.permissions;val unlocked=host.unlocked;val onReconnect=actions.reconnect
    val observations by app.observations.observations.collectAsStateWithLifecycle()
    val diagnostics by app.observations.diagnostics.collectAsStateWithLifecycle()
    val wechat by app.observations.wechat.collectAsStateWithLifecycle()
    val latest = observations.distinctByLastSourceMessage()
    var demoVersion by remember{mutableIntStateOf(0)}
    val experienceSamples=remember(demoVersion){Phase4DemoFixtures.samples}
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){PageFrame(ToolNames[page].orEmpty(),{home.nav.back()}) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            if(page==4)RecognitionScreen(app,unlocked,Modifier.fillMaxSize())
            else if(page==5)FusionScreen(app,unlocked,Modifier.fillMaxSize())
            else if(page==6)ReminderScreen(app,unlocked,permission.appNotificationsEnabled&&app.reminderScheduler.canNotify(),actions.requestNotifications,Modifier.fillMaxSize())
            else LazyColumn(Modifier.fillMaxSize().testTag("home-list"), verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)) {
                when (page) {
                    1 -> {
                        item { InfoCard("服务连接", when(diagnostics.listener) {
                            ListenerState.CONNECTED -> "系统监听服务已连接"
                            ListenerState.DISCONNECTED -> "服务已断连；不保证后台持续存活"
                            ListenerState.NOT_CONNECTED -> "尚未连接"
                        }) {
                            OutlinedButton(onClick = onReconnect, enabled = permission.notificationAccess) { Text("请求系统重连") }
                        } }
                        item { InfoCard("捕获计数",
                            "真实观察：${diagnostics.acceptedReal}   模拟观察：${diagnostics.acceptedFixture}\n" +
                                "重复投递：${diagnostics.duplicate}   排除：${diagnostics.excluded}\n" +
                                "队列丢弃：${diagnostics.queueDropped}   字段读取失败：${diagnostics.mappingErrors}\n" +
                                "计数不等于微信捕获率，未建立可访问通知分母。") }
                        item { InfoCard("权限区分",
                            "通知访问：" + (if(permission.notificationAccess) "已授权" else "未授权") +
                                "\n本应用系统通知：" + (if(permission.appNotificationsEnabled) "系统允许" else "系统关闭") +
                                "\n手机日历只在你开启“写进手机日历”后使用。联网、悬浮窗、无障碍、录屏：未申请。") }
                        item { InfoCard("微信接入分环节统计",
                            "系统发布次数须独立核对，不能用回调计数替代。\n" +
                            "发布回调：${wechat.postedCallbacks}，可读正文：${wechat.readablePosts}/${wechat.mappedPosts}\n" +
                            "新增：${wechat.added}，更新：${wechat.updated}，撤销：${wechat.removed}，重复：${wechat.duplicates}\n" +
                            "暂停拦截：${wechat.pausedCallbacks}，来源关闭拦截：${wechat.sourceOffCallbacks}\n" +
                            "隐私排除：${wechat.sensitiveFiltered}，超限：${wechat.oversizedFiltered}，失效队列：${wechat.invalidatedQueued}\n" +
                            "连上：${diagnostics.listenerConnects}，断连：${diagnostics.listenerDisconnects}，撤权：${diagnostics.accessRevocations}") }
                        item { InfoCard("内存与隐私", "通知诊断最多100条元数据、64条临时输入。单独同意后的识别结构和短证据在本地加密保存；原始全文不保存、不写日志、不进诊断。") }
                    }
                    2 -> {
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("通知 ${latest.size} · 版本 ${observations.size}", style = MaterialTheme.typography.titleLarge)
                                TextButton(onClick = app.observations::clear, modifier = Modifier.testTag("clear")) { Text("立即清空") }
                            }
                        }
                        if (!unlocked) item { InfoCard("内容已隐藏", "解锁并返回应用后查看观察。") }
                        else if (observations.isEmpty()) item { InfoCard("还没有观察", "授权来源后等待新通知，或到“模拟输入”注入示例。") }
                        else items(latest, key = { it.sourceMessageId }) { observation ->
                            ObservationCard(observation)
                        }
                    }
                    3 -> {
                        item { InfoCard("模拟输入 · 规则识别演示", "示例为人工编写的脱敏数据。注入后到“智能识别结果”查看本地分类与字段；全部默认待确认，不代表真实微信AI识别成绩。") }
                        if (DiagnosticFixtures.enabled) {
                            items(DiagnosticFixtures.samples, key = { it.id }) { sample ->
                                InfoCard(sample.label, PrivacyGuard.redactFixture(sample.input.text).orEmpty()) {
                                    Button(onClick = { DiagnosticFixtures.inject(sample.id, app.observations) },
                                        modifier = Modifier.testTag("inject-${sample.id}")) { Text("注入模拟观察") }
                                }
                            }
                            item{InfoCard("跨来源融合模拟", "先注入并确认首条包裹/会议/任务，随后逐条注入其他来源。到统一事件中心查看自动物流关联或审核更新取消；缺失标识只提供候选。")}
                            items(DiagnosticFixtures.fusionSamples,key={"fusion-"+it.id}){sample->
                                InfoCard(sample.label,PrivacyGuard.redactFixture(sample.input.text).orEmpty()){
                                    Button(onClick={DiagnosticFixtures.injectFusion(sample.id,app.observations)},modifier=Modifier.testTag("inject-fusion-${sample.id}")){Text("注入融合样例")}
                                }
                            }
                        } else item { Text("Release 构建不包含模拟数据或注入能力。") }
                    }
                    7->{
                        item{InfoCard("本次集中体验 · 全部为虚构数据","使用当前会话时间和独立编号。先确认首条任务/包裹/会议，再注入更新。无需通知访问或正文同意即可模拟；提醒会标为模拟，非精确调度可能延迟。"){
                            TextButton(onClick={Phase4DemoFixtures.newSession();demoVersion++}){Text("新一轮模拟（保留已有数据）")}
                        }}
                        if(DiagnosticFixtures.enabled)items(experienceSamples,key={"phase4-"+it.id}){sample->
                            InfoCard(sample.label,PrivacyGuard.redactFixture(sample.input.text).orEmpty()){
                                Button(onClick={Phase4DemoFixtures.inject(sample.id,app.observations)},modifier=Modifier.testTag("inject-phase4-${sample.id}")){Text("注入集中体验样例")}
                            }
                        }else item{Text("正式版不包含模拟输入。")}
                    }
                }
            }
        }
    }}
}
@Composable
private fun InfoCard(title: String, body: String, content: @Composable ColumnScope.() -> Unit = {}) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium)
            content()
        }
    }
}
@Composable
private fun ObservationCard(observation: SourceObservation) {
    val real = observation.sourceKind == SourceKind.SYSTEM_NOTIFICATION
    val fields = observation.fieldAvailability
    val time = remember(observation.receivedAt) {
        DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(observation.receivedAt)
    }
    InfoCard(if (real) "真实系统通知 · 仅元数据" else observation.fixtureLabel ?: "模拟观察",
        observation.sourcePackage + "\n" + when(observation.change) {
            ObservationChange.ADDED -> "新增观察"
            ObservationChange.UPDATED -> "内容更新"
            ObservationChange.REMOVED -> "通知已撤销（不表示任务完成）"
        } + " · v${observation.revision} · $time\n" +
            "内容状态：${observation.contentState}\n" +
            if (real) "标题字段：${fields.title}，正文：${fields.text}，长正文：${fields.bigText}\n" +
                "消息字段数：${fields.messageCount}，可读字符数：${fields.readableCharacters}；文本未保留。"
            else observation.bodyPreview.orEmpty())
}
