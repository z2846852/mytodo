package com.z2846852.mysoul

import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Append-only, human-readable ledger stored inside 杂记.txt. Amounts are integer fen. */
internal object FinanceLedger {
    const val TITLE="财务流水"
    const val SUMMARY_PATH="财务余额.md"
    val presets=listOf("招行","平安","中行","微信","支付宝","平安灵活宝","余额宝")
    private const val STATUS_PREFIX="@account-v1|"
    private const val PREFIX="@ledger-v1|"
    enum class Kind(val label:String){ ADD("入账 ＋"), SUB("出账 －"), TRANSFER("转账"), BALANCE("记余额") }
    data class Entry(val id:String,val date:LocalDate,val kind:Kind,val fen:Long,val account:String,val to:String="",val note:String="")
    data class Account(val name:String,val balance:Long?,val anchored:LocalDate?)
    private fun validField(s:String,max:Int)=s.length<=max&&s.none{it=='|'||it=='\n'||it=='\r'||it.isISOControl()}
    fun amount(raw:String):Long {
        val s=raw.trim().lowercase()
        val wan=s.endsWith("万")||s.endsWith("w")
        val digits=if(wan)s.dropLast(1).trim() else s
        require(Regex("""[0-9]{1,11}(?:\.[0-9]{1,6})?""").matches(digits)){"金额格式：例如 120.50 或 2万"}
        val fen=BigDecimal(digits).movePointRight(if(wan)6 else 2).longValueExact()
        require(fen in 0..9_999_999_999_999L){"金额超出范围"}
        return fen
    }
    fun money(fen:Long)=BigDecimal.valueOf(fen,2).stripTrailingZeros().toPlainString()+" 元"
    fun encode(e:Entry):String{
        require(UUID.fromString(e.id).toString()==e.id){"流水编号无效"}
        require(e.date.year in 1900..9999){"日期无效"}
        require(e.fen in (if(e.kind==Kind.BALANCE)0L else 1L)..9_999_999_999_999L){"金额需大于零（余额可为零）"}
        require(e.account.isNotBlank()&&e.account==e.account.trim()&&validField(e.account,32)){"请填账户名，最多 32 字"}
        require(if(e.kind==Kind.TRANSFER)e.to.isNotBlank()&&e.to!=e.account&&e.to==e.to.trim()&&validField(e.to,32) else e.to.isEmpty()){"转入与转出账户不能相同"}
        require(validField(e.note,160)){"备注不超过 160 字，不能有换行或 |"}
        return PREFIX+listOf(e.id,e.date.toString(),e.kind.name,e.fen.toString(),e.account,e.to,e.note).joinToString("|")
    }
    private fun section(text:String):DiaryFormat.Section?{
        val all=DiaryFormat.parse(text).sections.filter{it.chapter&&it.title==TITLE}
        check(all.size<=1){"发现重复的财务流水章节，未更改"}
        return all.singleOrNull()
    }
    fun read(text:String):List<Entry>{
        val chapter=section(text)?:return emptyList()
        val rows=text.substring(chapter.bodyStart,chapter.end).lineSequence()
            .map{it.trim()}.filter{it.startsWith(PREFIX)}.map{line->
                val p=line.removePrefix(PREFIX).split('|')
                check(p.size==7){"存在无法读取的财务流水，请检查杂记原文"}
                val e=Entry(p[0],LocalDate.parse(p[1]),Kind.valueOf(p[2]),p[3].toLong(),p[4],p[5],p[6])
                encode(e)
                e
            }.toList()
        val unique=rows.distinct()
        check(unique.distinctBy{it.id}.size==unique.size){"同一流水编号内容不同，请先处理冲突"}
        return unique
    }
    fun append(text:String,e:Entry):String{
        val line=encode(e)
        val rows=read(text)
        val existing=rows.firstOrNull{it.id==e.id}
        if(existing!=null){require(existing==e){"流水编号已存在"};return text}
        val chapter=section(text)?:error("请先下拉杂记，获取财务流水章")
        val nl=if(text.contains("\r\n"))"\r\n" else "\n"
        val at=chapter.end
        val before=text.substring(0,at)
        val after=text.substring(at)
        val separator=if(before.endsWith("\n"))"" else nl
        return before+separator+line+nl+nl+after
    }
    fun isDeposit(name:String)=name.contains("存单")||name.contains("定期存款")
    fun groupName(name:String)=when{
        name.startsWith("招商银行")||name.startsWith("招行")->"招行"
        name.startsWith("平安")->"平安"
        name.startsWith("中国银行")||name.startsWith("中行")->"中行"
        name.startsWith("微信")||name=="零钱通"->"微信"
        name.startsWith("支付宝")||name=="余额宝"->"支付宝"
        else->name
    }
    data class Group(val name:String,val members:List<Account>){
        val unknown=members.count{it.balance==null}
        val known=members.mapNotNull{it.balance}
        val subtotal=known.takeIf{it.isNotEmpty()}?.fold(0L){acc,n->Math.addExact(acc,n)}
        val caption=when{
            subtotal==null->"余额未核对"
            unknown>0->money(subtotal)+" 已知 · "+unknown+" 项待核对"
            else->money(subtotal)
        }
        val defaultTransfer get()=members.singleOrNull()?.name ?:
            name.takeIf{it in listOf("招行","平安","中行")&&members.any{m->m.name==name}}
    }
    fun groups(accounts:List<Account>)=accounts.groupBy{groupName(it.name)}.map{(name,members)->Group(name,members)}

    private fun statuses(text:String):Map<String,Boolean>{
        val chapter=section(text)?:return emptyMap()
        val out=linkedMapOf<String,Boolean>()
        for(line in text.substring(chapter.bodyStart,chapter.end).lineSequence().map{it.trim()}.filter{it.startsWith(STATUS_PREFIX)}){
            val p=line.removePrefix(STATUS_PREFIX).split('|')
            check(p.size==3&&p[1] in listOf("ARCHIVE","RESTORE")&&isDeposit(p[2])&&validField(p[2],32)){"账户归档标记无效"}
            LocalDate.parse(p[0])
            out[p[2]]=p[1]=="ARCHIVE"
        }
        return out
    }
    fun archived(text:String,rows:List<Entry>):Set<String>{
        val zero=accounts(rows).filter{it.balance==0L}.map{it.name}.toSet()
        return statuses(text).filterValues{it}.keys.intersect(zero)
    }
    fun setArchived(text:String,name:String,date:LocalDate,hide:Boolean):String{
        require(isDeposit(name)&&validField(name,32)){"只支持归档存单账户"}
        val rows=read(text)
        require(accounts(rows).any{it.name==name&&it.balance==0L}){"先把存单回款记为转账，余额为零后才能移除"}
        if((name in archived(text,rows))==hide)return text
        val chapter=section(text)?:error("请先下拉杂记")
        val nl=if(text.contains("\r\n"))"\r\n" else "\n"
        val before=text.substring(0,chapter.end)
        val separator=if(before.endsWith("\n"))"" else nl
        return before+separator+STATUS_PREFIX+date+"|"+(if(hide)"ARCHIVE" else "RESTORE")+"|"+name+nl+nl+text.substring(chapter.end)
    }

    fun settle(text:String,name:String,to:String,date:LocalDate,id:String):String{
        require(isDeposit(name)&&!isDeposit(to)&&groupName(name)==groupName(to)){"请选择同一家银行的回款账户"}
        val amount=accounts(read(text)).firstOrNull{it.name==name}?.balance
        require(amount!=null&&amount>0){"存单没有可结清本金"}
        return setArchived(append(text,Entry(id,date,Kind.TRANSFER,amount,name,to,"到期本金回款")),name,date,true)
    }

    fun accountCards(rows:List<Entry>):List<Account>{
        val recorded=accounts(rows).associateBy{it.name}
        return (presets+recorded.keys).distinct().map{recorded[it]?:Account(it,null,null)}
    }

    private fun md(s:String)=s.map{if(it in "\\|\u0060*_[]<>&#~!") "\\$it" else it.toString()}.joinToString("")

    /** Derived from the exact diary revision that is committed beside it. Never merge/edit this view as data. */
    fun summary(text:String):String?{
        if(section(text)==null)return null
        val rows=read(text)
        return buildString{
            append("# 财务余额\n\n")
            append("由《杂记》的财务流水生成。金额单位：人民币元。未核对不等于零；账户间转账不计作收支。\n\n")
            val hidden=archived(text,rows)
            val active=accountCards(rows).filterNot{it.name in hidden}
            append("| 银行 / 平台 | 总额 |\n| --- | --- |\n")
            for(g in groups(active))append("| ").append(md(g.name)).append(" | ").append(md(g.caption)).append(" |\n")
            append("\n## 账户明细\n\n| 账户 | 当前余额 | 最近核对日 |\n| --- | ---: | --- |\n")
            for(a in active){
                append("| ").append(md(a.name)).append(" | ")
                append(a.balance?.let(::money)?:"未核对").append(" | ").append(a.anchored?:"—").append(" |\n")
            }
            if(hidden.isNotEmpty())append("\n已归档零余额存单：").append(hidden.joinToString("、"){md(it)}).append("\n")
            append("\n## 最近流水\n\n")
            if(rows.isEmpty())append("暂无记录。\n")
            for(e in rows.asReversed().sortedByDescending{it.date}.take(20)){
                append("- ").append(e.date).append(" · ").append(e.kind.label).append(" · ").append(md(e.account))
                if(e.kind==Kind.TRANSFER)append(" → ").append(md(e.to))
                append(" · ").append(money(e.fen))
                if(e.note.isNotBlank())append(" · ").append(md(e.note))
                append('\n')
            }
        }
    }

    fun accounts(rows:List<Entry>):List<Account>{
        val accounts=linkedMapOf<String,Account>()
        fun delta(account:String,fen:Long){
            val old=accounts[account]?:Account(account,null,null)
            accounts[account]=old.copy(balance=old.balance?.let{Math.addExact(it,fen)})
        }
        for(row in rows.sortedBy{it.date}){
            when(row.kind){
                Kind.ADD->delta(row.account,row.fen)
                Kind.SUB->delta(row.account,-row.fen)
                Kind.TRANSFER->{delta(row.account,-row.fen);delta(row.to,row.fen)}
                Kind.BALANCE->accounts[row.account]=Account(row.account,row.fen,row.date)
            }
        }
        return accounts.values.sortedBy{it.name}
    }
}
