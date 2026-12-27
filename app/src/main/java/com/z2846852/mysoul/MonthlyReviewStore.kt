package com.z2846852.mysoul

import android.content.Context
import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONObject

internal class MonthlyReviewStore(private val context:Context){
    private val prefs=context.getSharedPreferences("monthly_review_v1",Context.MODE_PRIVATE)
    var day:Int
        get()=prefs.getInt("day",1).coerceIn(1,28)
        set(value){require(value in 1..28);check(prefs.edit().putInt("day",value).commit())}
    fun due()=MonthlyReview.due(LocalDate.now(),day)
    fun read(month:YearMonth):JSONObject?=prefs.getString("month_"+month,null)?.let{JSONObject(it)}
    fun write(month:YearMonth,state:JSONObject){
        check(prefs.edit().putString("month_"+month,state.toString()).commit()){"本机保存失败"}
    }
    fun open(month:YearMonth):JSONObject{
        read(month)?.let{return it}
        val previous=read(month.minusMonths(1))?.optJSONObject("comparison")
        return MonthlyReview.state(MonthlyReview.request(month,previous)).also{write(month,it)}
    }
    fun months():List<YearMonth> = (prefs.all.keys.filter{it.startsWith("month_")}
        .mapNotNull{runCatching{YearMonth.parse(it.removePrefix("month_"))}.getOrNull()}+due()).distinct().sortedDescending()
    fun pending():List<YearMonth> = months().filter{it<=due() && read(it)?.let(MonthlyReview::complete)!=true}
    fun firstReminder():Boolean{
        val key="shown_"+due()
        if(pending().isEmpty()||prefs.getBoolean(key,false))return false
        return prefs.edit().putBoolean(key,true).commit()
    }
}
