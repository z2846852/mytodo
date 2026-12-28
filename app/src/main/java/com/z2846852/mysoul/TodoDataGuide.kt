package com.z2846852.mysoul

import android.app.Activity
import android.app.AlertDialog
import android.os.Build
import android.graphics.Typeface
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Reference only: opening this page cannot request permission, connect an account or start a job. */
internal object TodoDataGuide {
    fun show(activity: Activity) {
        val sections = listOf(
            "随手记，不用登录" to
                "想到要买冰柜，直接在「今天」输入就能保存。事后可补备注，标为已完成或不做了；结果在行动历史里。",
            "待办何时上云？" to
                "默认只在手机保存。设置中独立开启待办双向同步后，清单、备注、计划日期和状态与私有 My Diary 合并；首页下拉可刷新。冲突需要你选择，不写入日记正文。",
            "行动历史何时上云？" to
                "只有在设置里主动开通行动历史同步，才会把结果写入私有 My Diary 的行动档案。它不会混进日记正文。离线先记，未发送的记录留在本机。",
            "照片和视频分别怎么选？" to
                "照片按系统授予的范围备份。视频默认不选文件夹；勾选并保存后会一直记住，新增文件夹默认不传。备份复制到配对的电脑，不删除手机原件。",
            "手机权限什么时候需要？" to
                "记行动不需要读取相册。备份时才需要授权照片和视频；盘点更多目录时才可能需要额外的文件访问权限。",
            "书架为什么可能是空的？" to
                "书架读取你自己连接的私有 TXT 目录，不附送示例书籍。没连接书架不会影响记待办，也不会影响配对电脑。",
            "旧知识和待办怎么分？" to
                "知识在 My Think 图谱里查看。要保留旧资料，到设置打开「茧房资料迁移」；导出不会删除原文，也不会把旧判断当成已确认事实。以前建的行动仍可在这里回填。"
        )
        fun dp(v:Int) = ThinkTabChrome.dp(activity,v)
        val content=LinearLayout(activity).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(24),dp(4),dp(24),dp(16))
        }
        sections.forEach { (title,body) ->
            val heading=TextView(activity).apply {
                text=title; textSize=16f; setTypeface(typeface,Typeface.BOLD)
                setPadding(0,dp(16),0,dp(3))
                if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.P) isAccessibilityHeading=true
            }
            val detail=TextView(activity).apply {
                text=body; textSize=15f
                setLineSpacing(dp(2).toFloat(),1f)
            }
            content.addView(heading,ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT)
            content.addView(detail,ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        AlertDialog.Builder(activity).setTitle("数据与权限说明")
            .setView(ScrollView(activity).apply { addView(content) })
            .setPositiveButton("关闭",null).show()
    }
}