package com.z2846852.mysoul

import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Read-only evidence extraction. No inferred cash flows or fabricated balances. */
internal object FinanceDiary {
    data class Evidence(val section:String,val date:LocalDate?,val planned:Boolean,val text:String,val source:String)
    data class Deposit(val bank:String,val principal:BigDecimal?,val annualRate:BigDecimal,val maturity:LocalDate,val source:Evidence)
    private val datePattern=Regex("""^(?:【)?(预计|预|预测)?\s*(\d{8}|\d{4}-\d{2}-\d{2})(?:】|\s|$)""")
    private val depositPattern=Regex("""(?<![\d.])(\d+(?:\.\d+)?)\s*%?\s*(?:(?:([0-9]+(?:\.[0-9]+)?)\s*[wW万]\s*[*×x]\s*(\d+))|(?:[一二三123]\s*年))?\s*((?:20\d{6})(?:\s+20\d{6})*)""")
    private fun date(raw:String):LocalDate?=runCatching{
        if(raw.length==8)LocalDate.parse(raw,DateTimeFormatter.BASIC_ISO_DATE) else LocalDate.parse(raw)
    }.getOrNull()
    private fun financial(title:String)=title.contains("现金（")||title.contains("金钱历史")||title.contains("金钱doing",ignoreCase=true)
    fun extract(text:String,source:String,jotTargets:List<DiaryJotTarget> = emptyList()):List<Evidence>{
        val out=mutableListOf<Evidence>()
        val parsed=DiaryFormat.parse(text)
        val volumes=parsed.volumes.associate{it.id to it.title}
        for(s in parsed.sections.filter{chapter->chapter.chapter&&(financial(chapter.title)||jotTargets.any{
            it.book=="杂记"&&it.title==chapter.title&&it.date==date(chapter.date)&&it.volume==volumes[chapter.volume]
        })}){
            val section=s.title.replaceFirst(Regex("""^第\s*\d+\s*章\s*"""),"")
            var day=date(s.date);var planned=false
            for(raw in text.substring(s.bodyStart,s.end).lineSequence()){
                val line=raw.trim()
                if(line.isEmpty()||line.matches(Regex("""^第\s*\d+\s*章.*""")))continue
                val m=datePattern.find(line)
                if(m!=null){day=date(m.groupValues[2]);planned=m.groupValues[1].isNotEmpty()}
                if(line.matches(Regex("""^【(?:20\d{6}|20\d{2}-\d{2}-\d{2})】$""")))continue
                val isPlan=planned||line.contains("预计")||line.contains("预测")
                if(line.any{it.isDigit()})out.add(Evidence(section,day,isPlan,line,source))
            }
        }
        return out.distinct()
    }
    fun deposits(evidence:List<Evidence>):List<Deposit>{
        val out=mutableListOf<Deposit>()
        for(e in evidence){
            if(e.planned||!e.text.contains("大额存单"))continue
            val bank=listOf("平安","招行","招商","中行","建行","工行","农行","交行").firstOrNull{e.text.contains(it)}?:"银行未知"
            val terms=e.text.substringAfter("大额存单")
            for(m in depositPattern.findAll(terms)){
                val rate=m.groupValues[1].toBigDecimalOrNull()?:continue
                if(rate<=BigDecimal.ZERO||rate>BigDecimal("10"))continue
                val dates=m.groupValues[4].split(Regex("""\s+""")).mapNotNull{date(it)}
                val count=m.groupValues[3].toIntOrNull()
                val principal=m.groupValues[2].toBigDecimalOrNull()?.multiply(BigDecimal("10000"))
                // Amounts are usable only when the explicit count agrees with the listed dates.
                for(d in dates)out.add(Deposit(bank,principal?.takeIf{count==dates.size},rate,d,e))
            }
        }
        return out
    }
    /** A historical revision is not a new transaction. Preserve current evidence and one source per identical old line. */
    fun merge(current:List<Evidence>,historical:List<Evidence>):List<Evidence> =
        (current+historical).distinctBy{listOf(it.section,it.date,it.planned,it.text)}
    fun balanceCandidates(evidence:List<Evidence>):List<Evidence>{
        val amount=Regex("""(?i)(?:\d+(?:\.\d+)?\s*[wk万]|[1-9]\d{5,})(?:[。？?！!\s]*)$""")
        return evidence.filter{it.date!=null&&!it.planned&&amount.containsMatchIn(it.text)}
            .sortedByDescending{it.date}
    }
}
