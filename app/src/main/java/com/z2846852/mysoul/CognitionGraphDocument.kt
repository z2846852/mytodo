package com.z2846852.mysoul

import org.json.JSONObject

internal data class GraphEvidence(val book:String,val line:Int?,val date:String?,val event:String,val kind:String,val revision:String?)
internal data class GraphNode(val id:Int,val period:String,val theme:String,val label:String,val status:String,val summary:String,val evidence:List<GraphEvidence>)
internal data class GraphEdge(val from:Int,val to:Int,val kind:String,val reason:String)
internal data class CognitionGraphDocument(val version:Int,val coverage:String,val dateRule:String,val periods:List<Pair<String,String>>,val nodes:List<GraphNode>,val edges:List<GraphEdge>){
    companion object {
        const val PATH="data/cognition/graph.json"
        private val books=setOf("回忆录.txt","杂记.txt","梦.txt")
        private fun JSONObject.nullable(name:String)=if(isNull(name))null else getString(name)
        private fun <T> JSONObject.readEach(name:String, limit:Int, read:(JSONObject)->T):List<T>{
            val array=getJSONArray(name)
            require(array.length()<=limit)
            return (0 until array.length()).map{read(array.getJSONObject(it))}
        }
        fun parse(raw:String):CognitionGraphDocument{
            require(raw.toByteArray(Charsets.UTF_8).size<=400_000)
            val j=JSONObject(raw)
            require(j.getInt("schema_version")==1)
            val version=j.getInt("version");require(version>0)
            val periods=j.readEach("periods",30){it.getString("id") to it.getString("label")}
            val periodIds=periods.map{it.first}.toSet()
            require(periodIds.size==periods.size && periods.isNotEmpty() && periods.none{it.first.isBlank()||it.second.isBlank()})
            val nodes=j.readEach("nodes",150){x->
                val status=x.getString("status");require(status in setOf("SELF","HYP","DREAM"))
                val refs=x.readEach("evidence",20){r->
                    val book=r.getString("book")
                    val line=if(r.isNull("line"))null else r.getInt("line")
                    val date=r.nullable("date")?.also{java.time.LocalDate.parse(it)}
                    val revision=r.nullable("revision")
                    if(book in books)require(line!=null&&line>0&&revision?.matches(Regex("[a-f0-9]{40}"))==true)
                    else require(book=="与小v的对话"&&line==null&&revision==null)
                    if(status=="DREAM")require(book=="梦.txt")
                    GraphEvidence(book,line,date,r.getString("event"),r.getString("kind"),revision)
                }
                val id=x.getInt("id");val period=x.getString("period");val theme=x.getString("theme")
                val label=x.getString("label");val summary=x.getString("summary")
                require(id>0&&period in periodIds&&refs.isNotEmpty()&&theme.isNotBlank()&&label.isNotBlank()&&summary.isNotBlank())
                GraphNode(id,period,theme,label,status,summary,refs)
            }
            val ids=nodes.map{it.id}.toSet()
            require(ids.isNotEmpty()&&ids.size==nodes.size)
            val edges=j.readEach("edges",900){x->
                val a=x.getInt("from");val b=x.getInt("to")
                val kind=x.getString("kind");val reason=x.getString("reason")
                require(a in ids&&b in ids&&a!=b&&kind.isNotBlank()&&reason.isNotBlank())
                GraphEdge(a,b,kind,reason)
            }
            require(edges.map{minOf(it.from,it.to) to maxOf(it.from,it.to)}.distinct().size==edges.size)
            return CognitionGraphDocument(version,j.getString("coverage"),j.getString("date_rule"),periods,nodes,edges)
        }
    }
}
