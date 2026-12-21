package com.z2846852.mysoul

import java.time.LocalDate

/** Ranges refer to the unmodified source, including all whitespace and line endings. */
internal object DiaryFormat {
    val books=listOf("回忆录","梦","杂记")
    data class Section(val title:String,val volume:Int,val start:Int,val end:Int,val chapter:Boolean,
        val date:String="未知",val bodyStart:Int=start,val kind:String=if(chapter)"日记" else "旧")
    data class Volume(val id:Int,val title:String)
    data class Parsed(val volumes:List<Volume>,val sections:List<Section>)
    private val heading=Regex("(?m)^[\\t \\u3000\\uFEFF]*第\\s*(\\d+)\\s*([卷章])[^\\r\\n]*")
    fun parse(text:String):Parsed {
        if(isStructured(text))return parseStructured(text)
        val hits=heading.findAll(text).toList()
        val volumes=mutableListOf(Volume(0,"未分卷 / 卷前内容"))
        val sections=mutableListOf<Section>()
        if(hits.isEmpty()||hits.first().range.first>0)
            sections.add(Section("卷前内容",0,0,hits.firstOrNull()?.range?.first?:text.length,false))
        var volume=0
        hits.forEachIndexed{i,h->
            val chapter=h.groupValues[2]=="章"
            if(!chapter){volume++;volumes.add(Volume(volume,h.value.trim().trimStart('\uFEFF')))}
            sections.add(Section(h.value.trim().trimStart('\uFEFF'),volume,h.range.first,
                hits.getOrNull(i+1)?.range?.first?:text.length,chapter))
        }
        return Parsed(volumes.filter{v->sections.any{it.volume==v.id}},sections)
    }

    private val marker=Regex("(?m)^【(?:(卷|序)｜([^｜\\r\\n]*)|日记｜(无|未知|\\d{8}|\\d{4}-\\d{2}-\\d{2})｜([^｜\\r\\n]*))】(?:\\r?\\n|$)")
    private val literalMarker=Regex("(?m)^([\\\\]*)(【(?:(?:卷|序)｜[^｜\\r\\n]*|日记｜(?:无|未知|\\d{8}|\\d{4}-\\d{2}-\\d{2})｜[^｜\\r\\n]*)】)(?=\\r?$)")
    fun isStructured(text:String)=marker.find(text)?.let{it.range.first==0&&it.groupValues[1]=="卷"}==true
    private fun parseStructured(text:String):Parsed{
        val hits=marker.findAll(text).toList()
        val volumes=mutableListOf<Volume>()
        val sections=mutableListOf<Section>()
        var volume=0
        hits.forEachIndexed{i,h->
            val kind=h.groupValues[1].ifEmpty{"日记"}
            if(kind=="卷"){volume++;volumes.add(Volume(volume,h.groupValues[2]))}
            val end=hits.getOrNull(i+1)?.range?.first?:text.length
            val title=when(kind){"卷"->"卷说明";"序"->h.groupValues[2];else->h.groupValues[4]}
            sections.add(Section(title,volume,h.range.first,end,kind=="日记",
                h.groupValues[3].ifEmpty{"未知"},h.range.last+1,kind))
        }
        return Parsed(volumes,sections)
    }
    private fun field(s:String):String{
        require(s.none{it=='\r'||it=='\n'||it=='｜'||it=='】'}){"标题不能包含换行、｜或】"}
        return s
    }
    /** Canonical disk date is the user's YYYYMMDD or 无; legacy markers remain readable. */
    fun dateField(s:String):String{
        val value=s.trim()
        if(value=="未知"||value=="无"||value.isEmpty())return "无"
        val date=if(value.matches(Regex("\\d{8}")))LocalDate.parse(value,java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
            else LocalDate.parse(value)
        require(date.year in 1..9999){"日期使用 YYYYMMDD"}
        return date.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
    }
    const val INDENT="\u3000\u3000"
    private val leading=Regex("^[ \\t\\u3000\\u00a0]+")
    private val oldHeading=Regex("^第\\s*\\d+\\s*[卷章].*$")
    private val bracketHeading=Regex("^【[^】\\r\\n]+】[ \\t\\u3000]*$")
    /** Normalize internal paragraph gaps; keep boundary whitespace and non-indent text. */
    fun formatBody(body:String):String{
        var firstNonblank=true
        val out=StringBuilder()
        val pending=StringBuilder()
        var previousEol=""
        for(m in Regex("[^\\n]*\\n|[^\\n]+$").findAll(body)){
            val raw=m.value
            val eol=when{raw.endsWith("\r\n")->"\r\n";raw.endsWith("\n")->"\n";else->""}
            val line=raw.dropLast(eol.length)
            val bare=line.replaceFirst(leading,"")
            if(bare.isEmpty()){
                pending.append(eol)
                continue
            }
            if(firstNonblank)out.append(pending)
            else out.append(previousEol.ifEmpty{newline(body)})
            pending.setLength(0)
            val result=when{
                literalMarker.matches(bare)->line
                firstNonblank&&oldHeading.matches(bare)->bare
                bracketHeading.matches(bare)->bare
                else->INDENT+bare
            }
            out.append(result).append(eol)
            previousEol=eol
            firstNonblank=false
        }
        // Do not add or remove blank lines at the boundary of a chapter or volume.
        out.append(pending)
        return out.toString()
    }
    fun formatBook(text:String):String{
        require(isStructured(text)){"旧格式只读，请先同步新版结构"}
        val p=parse(text)
        val result=buildString{
            for(s in p.sections){
                append(text.substring(s.start,s.bodyStart))
                append(formatBody(text.substring(s.bodyStart,s.end)))
            }
        }
        // Never allow a formatter to create/delete/change a structural marker.
        val before=marker.findAll(text).map{it.value}.toList()
        val after=marker.findAll(result).map{it.value}.toList()
        check(before==after){"格式化改变章节结构，已取消"}
        fun content(s:String)=s.lineSequence().map{it.replaceFirst(leading,"")}.filter{it.isNotEmpty()}.toList()
        check(content(text)==content(result)){"格式化改变正文内容，已取消"}
        return result
    }
    /** A single Enter starts a new paragraph with one blank line and two full-width spaces. */
    fun autoIndent(text:CharSequence,at:Int):String{
        if(at !in 1..text.length||text[at-1]!='\n')return ""
        val start=(at-2 downTo 0).firstOrNull{text[it]=='\n'}?.plus(1)?:0
        val previous=text.subSequence(start,at-1).toString().trimEnd('\r')
        val nextIndented=at<text.length&&text[at] in listOf(' ','\t','\u3000','\u00a0')
        // On an already empty line do not keep adding paragraph separators.
        val gap=if(previous.isNotBlank()&&(at==text.length||text[at]!='\n'&&text[at]!='\r')){
            if(at>=2&&text[at-2]=='\r')"\r\n" else "\n"
        }else ""
        return gap+if(nextIndented)"" else INDENT
    }
    /** Local correction after a typed newline; never changes non-whitespace content. */
    data class ParagraphBreak(val start:Int,val end:Int,val replacement:String){
        val cursor get()=start+replacement.length
    }
    fun paragraphBreak(text:CharSequence,at:Int):ParagraphBreak?{
        if(at !in 1..text.length||text[at-1]!='\n')return null
        fun blank(c:Char)=c==' '||c=='\t'||c=='\u3000'||c=='\u00a0'||c=='\r'||c=='\n'
        var start=at-1
        while(start>0&&blank(text[start-1]))start--
        var end=at
        while(end<text.length&&blank(text[end]))end++
        if(start==0){
            // Preserve leading empty lines, but never multiply indentation.
            return ParagraphBreak(at,end,INDENT)
        }
        val eol=if((at>=2&&text[at-2]=='\r')||text.toString().contains("\r\n"))"\r\n" else "\n"
        return ParagraphBreak(start,end,eol+eol+INDENT)
    }
    /** Calculate a single replacement before committing Enter, so the IME does not reset the caret. */
    fun enterParagraph(text:CharSequence,selectionStart:Int,selectionEnd:Int):ParagraphBreak?{
        if(selectionStart !in 0..text.length||selectionEnd !in 0..text.length)return null
        val lo=minOf(selectionStart,selectionEnd);val hi=maxOf(selectionStart,selectionEnd)
        val raw=text.toString()
        val eol=if(raw.contains("\r\n"))"\r\n" else "\n"
        val inserted=raw.substring(0,lo)+eol+raw.substring(hi)
        val at=lo+eol.length
        val corrected=paragraphBreak(inserted,at)?:return null
        val start=minOf(lo,corrected.start)
        val end=hi+(corrected.end-at).coerceAtLeast(0)
        return ParagraphBreak(start,end,inserted.substring(start,corrected.start)+corrected.replacement)
    }
    fun displayBody(text:String,s:Section):String{
        val body=text.substring(s.bodyStart,s.end)
        return if(!isStructured(text))body else literalMarker.replace(body){m->
            val slashes=m.groupValues[1]
            if(slashes.isEmpty())m.value else slashes.drop(1)+m.groupValues[2]
        }
    }
    private fun escapeBody(body:String)=literalMarker.replace(body){m->"\\"+m.value}
    fun editBody(text:String,s:Section,body:String):String{
        require(isStructured(text))
        if(body==displayBody(text,s))return text
        var escaped=escapeBody(body)
        if(s.end<text.length&&escaped.isNotEmpty()&&!escaped.endsWith("\n"))escaped+=newline(text)
        val prefix=text.substring(0,s.bodyStart)
        return prefix+(if(escaped.isNotEmpty()&&!prefix.endsWith("\n"))newline(text) else "")+escaped+text.substring(s.end)
    }
    fun insertChapter(text:String,volume:Int,after:Section?,title:String="",date:String=LocalDate.now().toString()):String{
        require(isStructured(text))
        val sections=parse(text).sections.filter{it.volume==volume}
        require(sections.isNotEmpty())
        val at=if(after==null)sections.last().end else {require(after in sections);after.end}
        return insert(text,at,"【日记｜"+dateField(date)+"｜"+field(title)+"】")
    }
    fun renameChapter(text:String,s:Section,date:String,title:String):String{
        require(isStructured(text)&&s.chapter&&s in parse(text).sections)
        if(s.date==date&&s.title==title)return text
        return text.substring(0,s.start)+"【日记｜"+dateField(date)+"｜"+field(title)+"】"+newline(text)+text.substring(s.bodyStart)
    }
    fun renameVolume(text:String,volume:Int,title:String):String{
        require(isStructured(text)&&title.isNotBlank())
        val p=parse(text)
        val s=p.sections.first{it.volume==volume&&it.kind=="卷"}
        if(p.volumes.first{it.id==volume}.title==title)return text
        return text.substring(0,s.start)+"【卷｜"+field(title)+"】"+newline(text)+text.substring(s.bodyStart)
    }
    fun deleteChapter(text:String,s:Section):String{
        require(isStructured(text)&&s.chapter&&s in parse(text).sections)
        return replace(text,s,"")
    }
    private fun joinBlocks(a:String,b:String,nl:String):String =
        a+(if(a.isNotEmpty()&&b.isNotEmpty()&&!a.endsWith("\n"))nl else "")+b
    fun moveChapter(text:String,s:Section,targetVolume:Int,targetIndex:Int):String{
        require(isStructured(text)&&s.chapter&&s in parse(text).sections)
        val p=parse(text)
        val target=p.sections.filter{it.volume==targetVolume&&it.chapter&&it!=s}
        require(p.volumes.any{it.id==targetVolume}&&targetIndex in 0..target.size)
        if(s.volume==targetVolume&&p.sections.filter{it.volume==s.volume&&it.chapter}.indexOf(s)==targetIndex)return text
        val block=text.substring(s.start,s.end)
        val remaining=deleteChapter(text,s)
        val rest=parse(remaining).sections.filter{it.volume==targetVolume}
        val chapters=rest.filter{it.chapter}
        val at=if(targetIndex<chapters.size)chapters[targetIndex].start else rest.last().end
        return joinBlocks(joinBlocks(remaining.substring(0,at),block,newline(text)),remaining.substring(at),newline(text))
    }
    fun moveVolume(text:String,volume:Int,targetIndex:Int):String{
        require(isStructured(text))
        val p=parse(text);val ordered=p.volumes
        require(targetIndex in ordered.indices)
        val ranges=ordered.map{v->
            val sections=p.sections.filter{it.volume==v.id}
            text.substring(sections.first().start,sections.last().end)
        }.toMutableList()
        val index=ordered.indexOfFirst{it.id==volume}
        require(index>=0)
        if(index==targetIndex)return text
        val block=ranges.removeAt(index);ranges.add(targetIndex,block)
        return ranges.fold(""){a,b->joinBlocks(a,b,newline(text))}
    }
    fun deleteVolume(text:String,volume:Int):String{
        require(isStructured(text))
        val p=parse(text);require(p.volumes.size>1){"至少保留一个卷"}
        val ss=p.sections.filter{it.volume==volume};require(ss.isNotEmpty())
        return text.substring(0,ss.first().start)+text.substring(ss.last().end)
    }


    fun restoreBlock(text:String,volume:Int,block:String,wholeVolume:Boolean=false):String{
        require(isStructured(text))
        val first=marker.find(block)?:error("无有效结构")
        require(first.range.first==0)
        if(wholeVolume){
            require(first.groupValues[1]=="卷")
            return joinBlocks(text,block,newline(text))
        }
        require(first.groupValues[1].isEmpty()&&marker.findAll(block).count()==1)
        val sections=parse(text).sections.filter{it.volume==volume}
        require(sections.isNotEmpty())
        val at=sections.last().end
        return joinBlocks(joinBlocks(text.substring(0,at),block,newline(text)),text.substring(at),newline(text))
    }
    fun splitChapter(text:String,s:Section,offset:Int,title:String=s.title+"（续）"):String{
        require(isStructured(text)&&s.chapter&&s in parse(text).sections)
        val body=displayBody(text,s)
        require(offset in 1 until body.length){"请将光标放在正文中间"}
        require(!(body[offset-1].isHighSurrogate()&&body[offset].isLowSurrogate())){"光标不能分割一个字符"}
        val nl=newline(text)
        val a=escapeBody(body.substring(0,offset))
        val b=escapeBody(body.substring(offset))
        val first=text.substring(s.start,s.bodyStart)
        val next="【日记｜"+dateField(s.date)+"｜"+field(title)+"】"+nl+b
        return replace(text,s,joinBlocks(joinBlocks(first,a,nl),next,nl).let{if(s.end<text.length&&!it.endsWith("\n"))it+nl else it})
    }
    fun mergeNext(text:String,s:Section):String{
        require(isStructured(text)&&s.chapter)
        val sections=parse(text).sections;val index=sections.indexOf(s);require(index>=0)
        val other=sections.getOrNull(index+1)?:error("没有下一章")
        require(other.chapter&&other.volume==s.volume){"仅合并同卷相邻章节"}
        // Preserve the second heading's metadata as readable body text, not a structural marker.
        val secondHeading="【原章节："+other.date+" "+other.title+"】"+newline(text)
        val combined=joinBlocks(text.substring(s.start,s.end),secondHeading+text.substring(other.bodyStart,other.end),newline(text))
        return text.substring(0,s.start)+combined+text.substring(other.end)
    }
    fun moveAcross(source:String,s:Section,target:String,volume:Int):Pair<String,String>{
        require(isStructured(source)&&isStructured(target)&&s.chapter&&s in parse(source).sections)
        return deleteChapter(source,s) to restoreBlock(target,volume,source.substring(s.start,s.end))
    }
    fun restoreChapter(current:String,section:Section,historical:String,old:Section):String{
        require(isStructured(current)&&section.chapter&&section in parse(current).sections&&old.chapter)
        val block=if(isStructured(historical))historical.substring(old.start,old.end)
            else current.substring(section.start,section.bodyStart)+escapeBody(displayBody(historical,old))
        val safe=if(section.end<current.length&&!block.endsWith("\n"))block+newline(current)else block
        return replace(current,section,safe)
    }
    fun dateOf(s:String):LocalDate?=runCatching{
        val value=dateField(s)
        if(value=="无")null else LocalDate.parse(value,java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
    }.getOrNull()
    fun wordCount(s:String)=s.codePoints().filter{!Character.isWhitespace(it)&&!Character.isSpaceChar(it)}.count().toInt()

    fun replace(text:String,section:Section,replacement:String):String =
        text.substring(0,section.start)+replacement+text.substring(section.end)
    private fun newline(text:String)=if(text.contains("\r\n"))"\r\n" else "\n"
    private fun insert(text:String,at:Int,heading:String):String {
        val nl=newline(text)
        val before=text.substring(0,at)
        val after=text.substring(at)
        return before+(if(before.isNotEmpty()&&!before.endsWith("\n"))nl else "")+
            heading+nl+nl+after
    }
    fun addChapter(text:String,volume:Int,date:LocalDate=LocalDate.now()):String {
        if(isStructured(text))return insertChapter(text,volume,null,date=date.toString())
        val p=parse(text)
        val sections=p.sections.filter{it.volume==volume}
        require(sections.isNotEmpty())
        val max=sections.filter{it.chapter}.mapNotNull{heading.find(it.title)?.groupValues?.get(1)?.toIntOrNull()}.maxOrNull()?:0
        return insert(text,sections.last().end,"第"+(max+1)+"章"+date.toString().replace("-",""))
    }
    fun addVolume(text:String,title:String):String {
        require(title.isNotBlank()&&!title.contains('\n')&&!title.contains('\r'))
        if(isStructured(text))return insert(text,text.length,"【卷｜"+field(title)+"】")
        val max=heading.findAll(text).filter{it.groupValues[2]=="卷"}.mapNotNull{it.groupValues[1].toIntOrNull()}.maxOrNull()?:0
        return insert(text,text.length,"第"+(max+1)+"卷 "+title)
    }
    /** Exact changed interval with context. Multiple separated changes may include unchanged middle lines. */
    fun diff(before:String,after:String):String {
        if(before==after)return "无变化"
        // Keep terminators so CRLF, missing final newline and whitespace changes are detectable.
        fun lines(s:String)=Regex("[^\\n]*\\n|[^\\n]+$").findAll(s).map{it.value}.toList()
        val a=lines(before);val b=lines(after)
        var prefix=0
        while(prefix<minOf(a.size,b.size)&&a[prefix]==b[prefix])prefix++
        var suffix=0
        while(suffix<minOf(a.size-prefix,b.size-prefix)&&a[a.size-1-suffix]==b[b.size-1-suffix])suffix++
        val start=(prefix-3).coerceAtLeast(0)
        val endA=a.size-suffix;val endB=b.size-suffix
        fun StringBuilder.line(mark:String,s:String){
            append(mark);append(s.removeSuffix("\n").replace("\r","␍"));append('\n')
            if(!s.endsWith("\n"))append("\\ No newline at end of file\n")
        }
        return buildString {
            val context=minOf(3,suffix)
            append("@@ -"+(start+1)+","+(endA-start+context)+" +"+(start+1)+","+(endB-start+context)+" @@\n")
            for(i in start until prefix)line(" ",a[i])
            for(i in prefix until endA)line("-",a[i])
            for(i in prefix until endB)line("+",b[i])
            for(i in endB until minOf(b.size,endB+3))line(" ",b[i])
        }
    }
}
