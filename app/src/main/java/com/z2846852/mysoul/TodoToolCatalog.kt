package com.z2846852.mysoul

/** Feature labels and search terms, never sample tasks, user records or credentials. */
internal object TodoToolCatalog {
    enum class Group(val label:String) { PLAN("行动与探索"), MEDIA("文件与备份"), APP("资料与设置") }
    enum class Target { TODAY, HISTORY, WISHES, WANTS, EXPERIMENTS, EXPERIMENT_LOG, COCOON, BOOKS, BACKUP, COMPUTER, STORAGE, IMPORT, SETTINGS }
    data class Tool(val id:Target,val group:Group,val title:String,val detail:String,val words:String)
    private fun entry(id:Target,g:Group,t:String,d:String,w:String) = Tool(id,g,t,d,w)
    val tools = listOf(
        entry(Target.TODAY,Group.PLAN,"今天的行动","随手记一件事，做完或决定不做时回填结果。","待办 添加 任务 计划 inbox task"),
        entry(Target.HISTORY,Group.PLAN,"行动历史","找已经处理的行动，查看结果和当时的备注。","已完成 未完成 归档 回填 history"),
        entry(Target.WANTS,Group.PLAN,"我的心愿","回到自己留过的心愿，决定下一件想试什么。","心愿待做列表 想要尝试 收藏"),
        entry(Target.WISHES,Group.PLAN,"心愿星图","换个角度浏览心愿，从图里挑选想尝试的事。","心愿单 愿望 福利"),
        entry(Target.EXPERIMENTS,Group.PLAN,"研究与实验","把一次尝试的过程和实际感受记下来。","研究 实验记录 心愿"),
        entry(Target.EXPERIMENT_LOG,Group.PLAN,"实验同步记录","查看本机与已核验的记录，需要时再上传。","上传 私有 日记 归档"),
        entry(Target.COCOON,Group.PLAN,"茧房","留下认知线索，把值得实践的一条变成行动。","知识盲区 信息茧房 卡片 假设"),
        entry(Target.BOOKS,Group.MEDIA,"TXT 书架","打开文本、接着上次的位置阅读。","小说 图书 阅读 进度 shelf"),
        entry(Target.BACKUP,Group.MEDIA,"手机备份","选要备份的视频文件夹，再续传到配对电脑。","手机相册 照片 视频 重复 Windows"),
        entry(Target.COMPUTER,Group.MEDIA,"电脑相册","连接已配对的 Windows，检查电脑上的相册。","照片 视频 整理 相册 文件夹"),
        entry(Target.STORAGE,Group.MEDIA,"本机存储盘点","查看手机存储占用，找出值得整理的文件。","空间 容量 大文件 媒体"),
        entry(Target.IMPORT,Group.APP,"导入旧资料","选择自己的导出文件，仅合并到本机。","迁移 恢复 My Think JSON"),
        entry(Target.SETTINGS,Group.APP,"设置与更新","管理私有资料连接、行动归档和应用更新。","凭据 授权 更新 OTA 日志 版本"))
    fun match(query:String,group:Group?=null,pins:Set<Target>?=null):List<Tool> {
        val terms=query.trim().lowercase().split(Regex("\\s+")).filter(String::isNotBlank)
        return tools.filter { t -> (group==null||t.group==group) && (pins==null||t.id in pins) &&
            terms.all { it in "${t.title} ${t.detail} ${t.words} ${t.group.label}".lowercase() } }
    }
    fun decodePins(ids:Set<String>)=Target.values().filterTo(linkedSetOf()){it.name in ids}
}
