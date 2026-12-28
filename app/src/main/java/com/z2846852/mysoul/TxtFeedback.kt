package com.z2846852.mysoul

import android.content.Context
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/** Append-only feedback identifies the exact source revision; never edits the book itself. */
internal data class TxtFeedback(
    val id:String, val bookId:String, val title:String, val revision:String,
    val chapterPath:String?, val chapterTitle:String?, val score:Int,
    val liked:String, val improve:String, val at:Long
) {
    init {
        require(id.matches(Regex("[0-9a-f-]{36}")) && UUID.fromString(id).toString()==id)
        require(bookId.matches(Regex("[A-Za-z0-9_-]{1,80}")) && revision.matches(Regex("[0-9a-f]{40}")))
        require(title.length in 1..120 && score in 0..10 && liked.length<=1000 && improve.length<=1000 && at>0)
        require((chapterPath==null)==(chapterTitle==null))
        require(chapterPath==null || (chapterPath.startsWith("txt/$bookId/") &&
            chapterPath.substringAfter("txt/$bookId/").matches(Regex("""[\p{L}\p{N}_-]{1,100}\.txt""")) &&
            chapterTitle!!.length in 1..180))
    }
    val path get()="data/mytodo/txt-feedback/v1/$bookId/$id.json"
    fun wire()=JSONObject().put("schema",1).put("type","mytodo_txt_feedback")
        .put("id",id).put("book_id",bookId).put("title",title).put("source_revision",revision)
        .put("chapter_path",chapterPath?:JSONObject.NULL).put("chapter_title",chapterTitle?:JSONObject.NULL)
        .put("score",score).put("scale_max",10).put("liked",liked).put("improve",improve)
        .put("created_at",Instant.ofEpochMilli(at).toString()).put("created_at_ms",at)
        .put("include_in_diary_analysis",false).toString()
    companion object {
        fun create(shelf:TxtShelf, book:TxtBook, chapter:TxtChapter?, score:Int, liked:String, improve:String):TxtFeedback {
            require(book in shelf.books)
            if(chapter!=null){require(chapter in book.chapters);TxtLibrary.pathFor(shelf,chapter)}
            return TxtFeedback(UUID.randomUUID().toString(),book.id,book.title,shelf.revision,
                chapter?.path,chapter?.title,score,liked.trim(),improve.trim(),System.currentTimeMillis())
        }
        fun parse(raw:String):TxtFeedback {
            val j=JSONObject(raw)
            require(j.getInt("schema")==1 && j.getString("type")=="mytodo_txt_feedback" && j.getInt("scale_max")==10)
            return TxtFeedback(j.getString("id"),j.getString("book_id"),j.getString("title"),j.getString("source_revision"),
                j.optString("chapter_path").takeUnless{j.isNull("chapter_path")},j.optString("chapter_title").takeUnless{j.isNull("chapter_title")},
                j.getInt("score"),j.getString("liked"),j.getString("improve"),j.getLong("created_at_ms"))
        }
    }
}

internal class TxtFeedbackStore(context:Context) {
    private val prefs=context.getSharedPreferences("txt_feedback_v1",Context.MODE_PRIVATE)
    fun save(event:TxtFeedback):Boolean = prefs.edit().putString("event:"+event.id,event.wire()).commit()
    private fun events()=prefs.all.filterKeys{it.startsWith("event:")}.values.mapNotNull{
        runCatching{TxtFeedback.parse(it as String)}.getOrNull()
    }
    fun latest(book:String,chapter:String?)=events().filter{it.bookId==book && it.chapterPath==chapter}
        .maxWithOrNull(compareBy<TxtFeedback>{it.at}.thenBy{it.id})
    fun pending()=events().filter{!prefs.getBoolean("sent:"+it.id,false)}.sortedBy{it.at}
    fun sent(event:TxtFeedback):Boolean=prefs.edit().putBoolean("sent:"+event.id,true).commit()
}
