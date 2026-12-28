package ai.tasksense.app.manual

import ai.tasksense.core.SourceKind
fun sourceLabel(kind:SourceKind?)=when(kind){
    SourceKind.MANUAL->"手动创建"
    SourceKind.IMAGE_IMPORT->"来自用户导入图片 · 已人工校对"
    SourceKind.DEBUG_FIXTURE->"模拟数据 · 不代表真实识别成绩"
    SourceKind.USER_INPUT->"用户主动输入 / 分享"
    SourceKind.SYSTEM_NOTIFICATION->"系统通知 · 本地处理"
    null->"来源未知"
}
