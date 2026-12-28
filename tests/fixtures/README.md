# 人工模拟数据

recognition-v1.jsonl由scripts/generate_recognition_fixtures.py生成，当前213条；全部synthetic=true，不来自用户通知。
150标准样本覆盖八分类，50困难负例覆盖闲聊、玩笑、反问、历史、模糊、敏感与注入；13字段/重复边界覆盖缺时刻、尾号、代收和已完成。
类别与字段标签由模板编写者明确给定，不调用识别器自动打真值。重复组有duplicate_family标签。
此集用于开发回归，规则曾针对失败例改进，不宣称独立测试或现实微信识别率。Java/Kotlin测试实际生成混淆矩阵、precision/recall/F1与字段匹配报告。
原observations.jsonl属于Phase0的六类模拟观察，不作为Phase1识别成绩分母。
