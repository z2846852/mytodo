package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject

internal enum class HorizonKind(val label:String,val description:String,val prompt:String){
    FACT("外部事实","用可查证的新事实打破旧判断，也可记录已有但没看见的资源。","来源、日期，以及它挑战了什么判断"),
    TRIAL("还没做过","把盲区变成能试一次的新行动，不把建议当成待办。","最小的一步，以及用什么结果判断值不值得继续"),
    SCENARIO("可能发生","先记决策和假设，之后拿真实结果复盘。","什么条件下可能发生、观察什么、何时回看")
}

internal data class HorizonNote(val id:String,val kind:HorizonKind,val title:String,val detail:String)

internal object HorizonNotes{
    fun encode(notes:List<HorizonNote>):String=JSONArray().apply{
        notes.forEach{n->put(JSONObject().put("id",n.id).put("kind",n.kind.name)
            .put("title",n.title).put("detail",n.detail))}
    }.toString()

    fun decode(raw:String):List<HorizonNote>{
        val arr=JSONArray(raw)
        return (0 until arr.length()).map{i->
            val row=arr.getJSONObject(i)
            HorizonNote(row.getString("id"),HorizonKind.valueOf(row.getString("kind")),
                row.getString("title"),row.getString("detail"))
        }.also{notes->require(notes.map{it.id}.distinct().size==notes.size)}
    }

    fun upsert(old:List<HorizonNote>,note:HorizonNote):List<HorizonNote>{
        require(note.id.isNotBlank()&&note.title.isNotBlank()&&note.detail.isNotBlank())
        return if(old.any{it.id==note.id})old.map{if(it.id==note.id)note else it} else listOf(note)+old
    }
}

/** Public, sourced starter facts; unrelated to a user's private notes or ratings. */
internal object HorizonFacts {
    data class Entry(val id:String,val keyword:String,val title:String,val detail:String,val source:String,val extraSource:String?=null,val topic:String="金钱与制度"){
        fun asNote()=HorizonNote(id,HorizonKind.FACT,title,detail)
    }
    val entries=listOf(
        Entry("fact-pension-deposit","养老抵税","个人养老金抵税看缴费，不看是否购买产品",
            "按现行全国政策，个人养老金实际缴费可在年度限额内扣除。缴费和选产品可以分开；以后领取金额单独按 3% 计税。",
            "https://app.www.gov.cn/govdata/gov/202412/13/522679/articleNew.html"),
        Entry("fact-gold-drawdown-2026","黄金破千","交易所金价破千以后，也能跌回八百以内",
            "上金所 Au99.99 在 2026 年 1 月 23 日收于 1,110.30 元/克，12 月 4 日收于 782.49 元/克。这是同一产品的成交行情，不是首饰挂牌价。",
            "https://www.sge.com.cn/sjzx/quotation_daily_new?end_date=2026-12-04&start_date=2026-12-04",
            "https://www.sge.com.cn/sjzx/quotation_daily_new?end_date=2026-01-23&start_date=2026-01-23"),
        Entry("fact-hk-deposit-price","香港利率","香港银行的定存报价并不是金管局统一规定的",
            "香港金管局说明，定期存款等零售利率由市场决定，并受银行间资金成本影响。联系汇率会影响货币市场，不等于所有银行必须报同样的定存利率。",
            "https://www.hkma.gov.hk/eng/smart-consumers/frequently-asked-questions/")
    )
    fun parse(text:String):List<Entry>{
        val doc=JSONObject(text);require(doc.getInt("schema")==1)
        val rows=doc.getJSONArray("facts");require(rows.length() in 1..500)
        fun url(input:String):String {
            val uri=java.net.URI(input)
            require(uri.scheme=="https"&&!uri.host.isNullOrBlank()&&uri.userInfo==null)
            return input
        }
        return List(rows.length()){i->
            val x=rows.getJSONObject(i)
            Entry(x.getString("id"),x.getString("keyword"),x.getString("title"),x.getString("detail"),
                url(x.getString("source")),x.optString("extraSource").takeIf{it.isNotBlank()}?.let(::url),x.getString("topic")).also{
                require(it.id.matches(Regex("fact-[a-z0-9-]{1,80}"))&&it.keyword.length in 1..8&&
                    it.title.length in 1..120&&it.detail.length in 1..2000&&it.topic.length in 1..20)
            }
        }.also{list->require(list.map{it.id}.distinct().size==list.size)}
    }
    fun find(id:String)=entries.firstOrNull{it.id==id}
    fun allWith(notes:List<HorizonNote>)=entries.map{it.asNote()}+notes
}

internal data class HorizonMarks(val known:Boolean=false,val tried:Boolean=false){
    fun encode()=(if(known)1 else 0)+(if(tried)2 else 0)
    companion object{
        fun decode(value:Int)=HorizonMarks(value and 1!=0,value and 2!=0)
    }
}
