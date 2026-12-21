package com.z2846852.mysoul

import org.json.JSONObject

internal data class CognitionEvidence(
    val id:String,val book:String,val revision:String,val lineStart:Int,val lineEnd:Int,
    val recorded:String?,val event:String?,val kind:String,val observation:String
)
internal data class CognitionHypothesis(val claim:String,val status:String,val test:String)
internal data class CognitionEvolution(val event:String,val claim:String,val evidence:List<String>)
internal data class CognitionLegacyClue(val id:Int,val label:String,val summary:String,val status:String,val period:String,val evidence:List<GraphEvidence>)
internal data class CognitionModelRelation(val from:String,val to:String,val kind:String,val reasons:List<String>)
internal data class CognitionEvidenceModel(
    val id:String,val title:String,val status:String,val observations:List<String>,
    val support:List<String>,val counterevidence:List<String>,
    val hypotheses:List<CognitionHypothesis>,val evolution:List<CognitionEvolution>,
    val theme:String="未分类",val legacyClues:List<CognitionLegacyClue> = emptyList(),val internalRelations:List<String> = emptyList()
)
internal data class CognitionChapterCoverage(
    val indexed:Int,val closeRead:Int,val excerptReviewed:Int,val headingTriaged:Int,val indexedOnly:Int
){
    companion object {
        fun parse(source:JSONObject?):CognitionChapterCoverage?{
            if(source==null)return null
            val counts=source.optJSONObject("chapter_review_counts")?:return null
            val indexed=source.optInt("indexed_chapters",-1)
            val read=counts.optInt("close_read",-1)
            val excerpts=counts.optInt("excerpt_reviewed",-1)
            val headings=counts.optInt("heading_triaged",-1)
            val only=counts.optInt("indexed_only",-1)
            if(indexed<0||listOf(read,excerpts,headings,only).any{it<0}||
                read.toLong()+excerpts+headings+only!=indexed.toLong())return null
            return CognitionChapterCoverage(indexed,read,excerpts,headings,only)
        }
    }
}

internal object CognitionRefreshPolicy {
    private const val MAX_CACHE_AGE_MS=10*60*1000L
    fun shouldRefresh(version:Int,lastSuccessMs:Long,nowMs:Long):Boolean =
        version<3||lastSuccessMs<=0L||lastSuccessMs>nowMs||nowMs-lastSuccessMs>=MAX_CACHE_AGE_MS
}

internal data class CognitionEvidenceDocument(
    val version:Int,val coverage:String,val remaining:String,
    val evidence:Map<String,CognitionEvidence>,val models:List<CognitionEvidenceModel>,
    val relations:List<CognitionModelRelation> = emptyList(),
    val chapterCoverage:CognitionChapterCoverage?=null
){
    companion object {
        const val PATH="data/cognition/model-v2-pilot.json"
        private val books=setOf("回忆录.txt","杂记.txt","梦.txt")
        private val revisionPattern=Regex("[a-f0-9]{40}")
        private fun JSONObject.readOptional(name:String):String? =
            if(isNull(name)) null else getString(name).trim().takeIf{it.isNotEmpty()}
        private fun <T> JSONObject.read(name:String,limit:Int,required:Boolean=true,get:(org.json.JSONArray,Int)->T):List<T>{
            val arr=if(required)getJSONArray(name) else optJSONArray(name)?:return emptyList()
            require(arr.length()<=limit)
            return List(arr.length()){get(arr,it)}
        }
        private fun JSONObject.strings(name:String,limit:Int,required:Boolean=true)=
            read(name,limit,required){arr,i->arr.getString(i).also{require(it.isNotBlank())}}
        fun parse(raw:String):CognitionEvidenceDocument{
            require(raw.toByteArray(Charsets.UTF_8).size<=400_000)
            val doc=JSONObject(raw)
            require(doc.getInt("schema_version")==2)
            val version=doc.getInt("version");require(version>0)
            val evidenceRows=doc.read("evidence",1000){arr,i->
                val row=arr.getJSONObject(i);val id=row.getString("id");val book=row.getString("book")
                val revision=row.getString("revision")
                val first=row.getInt("line_start");val last=row.getInt("line_end");val time=row.optJSONObject("time")
                val observation=row.getString("observation")
                require(id.isNotBlank()&&book in books&&revisionPattern.matches(revision)&&first in 1..1_000_000&&last in first..1_000_000&&observation.isNotBlank())
                CognitionEvidence(id,book,revision,first,last,time?.readOptional("recorded"),
                    time?.readOptional("event"),row.getString("kind"),observation)
            }
            val evidence=evidenceRows.associateBy{it.id}
            require(evidence.size==evidenceRows.size)
            val models=doc.read("models",150){arr,i->
                val row=arr.getJSONObject(i);val id=row.getString("id");val title=row.getString("title")
                require(id.isNotBlank()&&title.isNotBlank())
                val support=row.strings("support",300)
                val counters=row.strings("counterevidence",300)
                val hypotheses=row.read("hypotheses",30,false){a,j->
                    val h=a.getJSONObject(j)
                    CognitionHypothesis(h.getString("claim"),h.getString("status"),h.optString("test"))
                }
                val evolution=row.read("evolution",150,false){a,j->
                    val e=a.getJSONObject(j)
                    CognitionEvolution(e.getString("event"),e.getString("claim"),e.strings("evidence",100,false))
                }
                require((support+counters+evolution.flatMap{it.evidence}).all{it in evidence})
                val legacy=row.read("legacy_clues",150,false){a,j->
                    val c=a.getJSONObject(j)
                    val refs=c.read("evidence",30){b,k->
                        val e=b.getJSONObject(k)
                        val book=e.getString("book")
                        val line=if(e.isNull("line"))null else e.getInt("line")
                        val revision=e.readOptional("revision")
                        if(book in books)require(line!=null&&line>0&&revision!=null&&revisionPattern.matches(revision))
                        else require(book=="与小v的对话"&&line==null&&revision==null)
                        GraphEvidence(book,line,e.readOptional("date"),e.optString("event"),e.optString("kind"),revision)
                    }
                    CognitionLegacyClue(c.getInt("id"),c.getString("label"),c.getString("summary"),c.getString("status"),c.getString("period"),refs)
                }
                val internal=row.read("internal_legacy_relations",900,false){a,j->
                    val e=a.getJSONObject(j)
                    e.getString("kind")+" · "+e.getString("reason")
                }
                CognitionEvidenceModel(id,title,row.getString("status"),row.strings("observations",100),support,counters,hypotheses,evolution,
                    row.optString("theme","未分类"),legacy,internal)
            }
            require(models.isNotEmpty()&&models.map{it.id}.distinct().size==models.size)
            val modelIds=models.map{it.id}.toSet()
            val relations=doc.read("relations",900,false){a,i->
                val e=a.getJSONObject(i);val from=e.getString("from");val to=e.getString("to")
                require(from in modelIds&&to in modelIds&&from!=to)
                val reasons=e.read("reasons",150,false){b,j->
                    val x=b.getJSONObject(j);x.getString("kind")+" · "+x.getString("reason")
                }
                CognitionModelRelation(from,to,e.getString("kind"),reasons)
            }
            require(relations.map{listOf(it.from,it.to).sorted()}.distinct().size==relations.size)
            val coverage=doc.optJSONObject("coverage")
            return CognitionEvidenceDocument(version,coverage?.optString("method").orEmpty(),
                coverage?.optString("remaining").orEmpty(),evidence,models,relations,CognitionChapterCoverage.parse(coverage))
        }
    }
}
