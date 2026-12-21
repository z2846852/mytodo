# 月度认知复盘协议（v1）

Android 认知页新增月度复盘，不替换既有 AI 问卷。提醒日默认每月 1 日（1–28 可选），使用设备本地日期，复盘上一自然月。首次打开提醒、未完成导航红点，允许正常使用其余功能。授予 Android 通知权限后由持久化日任务提醒，系统可能延迟，非精确闹钟。

本人答案先本机保存，提交后冻结。上传仅允许经过私有性核验的 z2846852/mydiary；每期文件分别创建，不覆盖不同内容。默认不在公开源仓提交个人数据。AI 由本人主动复制指令到独立会话触发，不内置 API key，也不自动调用模型。回答与比较通过刷新读取。下月动态题在首次生成该期时从上一期已完成对照读取，已生成题目不追溯修改。

## 私有数据路径

data/cognition/monthly-review/YYYY-MM/ 下：

- request.json：schema_version: 1, month: YYYY-MM, questions: [{id,question}]；仅题目，无本人答案。
- self.json：schema_version: 1, month, answers: {F1: "本人原文", ...}。
- independent.json：schema_version: 1, month, answers: {F1: {answer: "...", certainty: "FACT|INFERENCE|UNKNOWN", evidence: ["原始证据路径/时间/引用"]}, ...}。每题都必须存在。UNKNOWN 可用空证据列表；其他类型至少一个来源。
- comparison.json：schema_version: 1, month, differences: {F1: "共识、分歧、证据及未知", ...}, next_questions: ["1–3 道可验证追问"], action: "下月行动", verification: "下月可观察验收标准"。

## AI 操作顺序（重要）

1. 核实仓库为 private，不使用公共仓库存放实际答案。仅读取该期 request.json 和对应月份的原始日记、日志、测试、实际使用记录等获授权证据。不要读取 self.json、历史 AI 人格结论或同一目录其他答案。若当前对话已看到本人答案，明确无法保证独立，改用未见过答案的新会话。
2. 每题独立作答；事实、推断、不确定分别标记，缺证据直接写 UNKNOWN。先创建 independent.json，确认写入成功；已有文件不得覆盖，按已保存结果继续。
3. 此后才读取 self.json 与已保存的 independent.json，对照具体差异并给出 1–3 个下一期问题及一个可验证行动。创建 comparison.json，核验成功后通知用户刷新。不得用 AI 的判断替换原始本人答案，不以两人观点相同冒充事实。
4. 不自动读取超出授权范围的个人信息；实际可访问证据不足时明确覆盖范围。每期保留原始文件及 Git 历史。

## 验收

- 1 日与跨年、可配置提醒日边界正确；未完成导航持续提示，通知权限拒绝不崩溃。
- 本人答案重开可恢复，提交冻结；上传重试幂等，远端冲突不覆盖。
- request 不包含本人答案；AI 两阶段文件分离并校验月份、题号、可信度及证据格式。
- 动态题只加入未生成的下一期，旧题与双方答案保留；AI 缺失或异常 JSON 不覆盖本机记录。
- 真机通知、GitHub PAT 联调、独立会话过程仍需实际验收。
