package com.z2846852.mysoul

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import java.time.LocalDate
import java.util.TimeZone

/** Real production home, dialogs and Activity callbacks; only this QA process's time zone is
 * changed. No emulator clock writes, reflection, real task mutation or private accounts. */
internal object HomeDayRolloverCheck {
    fun run(runner:Instrumentation,activity:Activity) {
        val zone=TimeZone.getDefault()
        fun views(v:View):Sequence<View> = sequence {
            yield(v)
            if(v is ViewGroup) for(i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
        }
        fun main(op:()->Unit) {
            var error:Throwable?=null
            runner.runOnMainSync { try { op() } catch(t:Throwable) { error=t } }
            error?.let { throw it }
            runner.waitForIdleSync()
        }
        fun control(desc:String)=views(activity.window.decorView).first{it.contentDescription?.toString()==desc}
        fun accessibility(label:String):AccessibilityNodeInfo {
            repeat(75) {
                val root=runner.uiAutomation.rootInActiveWindow
                val found=root?.findAccessibilityNodeInfosByText(label)?.firstOrNull {
                    it.text?.toString()==label || it.contentDescription?.toString()==label }
                if(found!=null) return found
                Thread.sleep(40)
            }
            error("Missing accessibility control: "+label)
        }
        try {
            main {
                TimeZone.setDefault(TimeZone.getTimeZone("GMT-12:00"))
                check(control("待办筛选：以后").performClick())
            }
            main { check(control("搜索待办").performClick()) }
            val term="synthetic-rollover"
            check(accessibility("搜索关键词").performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,term)
            }))
            check(accessibility("查找").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            accessibility("清除待办搜索")
            main {
                val original=LocalDate.now()
                check(control("待办筛选：以后").isSelected)
                runner.callActivityOnPause(activity)
                TimeZone.setDefault(TimeZone.getTimeZone("GMT+14:00"))
                check(LocalDate.now().isAfter(original))
                runner.callActivityOnResume(activity)
            }
            accessibility("清除待办搜索")
            main {
                check(control("待办筛选：以后").isSelected) { "Day change reset the lane" }
                check(control("清除待办搜索").isShown) { "Day change discarded search" }
            }
        } finally {
            main { TimeZone.setDefault(zone) }
        }
    }
}
