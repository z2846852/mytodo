package com.z2846852.mysoul

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/** Optional runner for an emulator's separate QA install. No credentials, IO service or private books. */
class ReadingJourneyInstrumentation : Instrumentation() {
    override fun onCreate(args: Bundle?) { super.onCreate(args); start() }
    private fun <T> ui(op:()->T): T {
        val value=AtomicReference<Result<T>>()
        runOnMainSync { value.set(runCatching(op)) }
        return value.get().getOrThrow()
    }
    private fun descendants(v:View):Sequence<View> = sequence {
        yield(v)
        if(v is ViewGroup) for(i in 0 until v.childCount) yieldAll(descendants(v.getChildAt(i)))
    }
    override fun onStart() {
        val result=Bundle()
        val executor=Executors.newSingleThreadExecutor()
        var close:(()->Unit)?=null
        try {
            check(targetContext.packageName.endsWith(".qa") && (Build.FINGERPRINT.contains("generic") ||
                Build.MODEL.contains("sdk",true) || Build.HARDWARE in setOf("goldfish","ranchu"))) {
                "Synthetic emulator with .qa application required"
            }
            val activity=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(ThinkTabChrome.MAIN_EXTRA,ThinkLastTab.main(0)))
            val names=listOf("开篇","远方")
            val chapters=names.mapIndexed{i,n->TxtChapter(n,"txt/qa-example-reading/$i.txt")}
            val fixture=TxtBook("qa-example-reading","合成书甲","合成简介：树林",chapters,TxtOutline.File("txt/qa-example-reading/outline.txt"))
            val shelf=TxtShelf("0".repeat(40),listOf(fixture,TxtBook("qa-empty","合成书乙","无章节",emptyList())))
            val source=object:TxtSource {
                override fun peekCachedShelf()=shelf
                override fun loadShelf()=shelf
                override fun loadChapter(shelf:TxtShelf,chapter:TxtChapter)=chapter.title+"\n"+(1..220).joinToString("\n"){ "合成段落 $it" }
                override fun loadOutline(shelf:TxtShelf,book:TxtBook)="合成大纲：第二幕"
            }
            val prefs=targetContext.getSharedPreferences("txt_reading_positions_v1",0)
            // Unique fixture ID only, and refuse to overwrite an unrelated reading position.
            check(!prefs.contains(fixture.id)){"Existing fixture mark: use fresh emulator QA data"}
            lateinit var body:LinearLayout
            lateinit var page:TxtShelfPage
            fun mount()=ui {
                val root=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
                body=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
                val nav=View(activity);root.addView(body,LinearLayout.LayoutParams(-1,0,1f));root.addView(nav,LinearLayout.LayoutParams(-1,0))
                activity.setContentView(root)
                page=TxtShelfPage(activity,body,nav,source,executor,{error("unexpected auth")})
                page.open()
            }
            close={ui { page.close();prefs.edit().remove(fixture.id).commit();activity.finish() };Unit}
            fun await(label:String,condition:()->Boolean) {
                repeat(200){ if(ui(condition))return;Thread.sleep(40) }
                val diagnostics=ui {
                    val stack=descendants(body).filterIsInstance<TextView>().take(24)
                        .joinToString(" | "){ v -> v.text.toString().take(80)+" [shown="+v.isShown+",h="+v.height+"]" }
                    "focused="+activity.hasWindowFocus()+", visible="+body.isShown+", viewport="+body.width+"x"+body.height+", nodes="+stack
                }
                error("Timed out: "+label+"; "+diagnostics)
            }
            fun element(title:String):View?=descendants(body).firstOrNull{
                it.contentDescription?.toString()==title || it is TextView && it.text.toString()==title }
            fun tap(label:String){
                await(label){element(label)?.isShown==true}
                ui { var node=element(label)!!
                    while(!node.isClickable && node.parent is View) node=node.parent as View
                    check(node.performClick()){ label }
                }
            }
            await("foreground activity"){activity.hasWindowFocus()}
            QuickCaptureImeCheck.run(this,activity)
            HomeDayRolloverCheck.run(this,activity)
            mount()
            await("books"){element("合成书乙")!=null}
            ui { descendants(body).filterIsInstance<EditText>().single().setText("树林") }
            await("search"){element("合成书甲")!=null && element("合成书乙")==null}
            tap("合成书甲");tap("大纲")
            await("independent outline"){element("合成大纲：第二幕")!=null && element("合成简介：树林")==null}
            tap("简介");tap("开始阅读")
            await("chapter"){element("下一章")!=null}
            tap("下一章")
            await("last chapter"){element("标记读完")!=null}
            await("reader measured"){ descendants(body).filterIsInstance<ScrollView>().first().getChildAt(0).height>2000 }
            Thread.sleep(150)
            ui { val sc=descendants(body).filterIsInstance<ScrollView>().first();sc.scrollTo(0,sc.getChildAt(0).height/2) }
            await("position written"){ (ReadingMarks(prefs).load(fixture.id)?.fraction ?: 0)>0 }
            ui { page.close() };mount()
            tap("继续阅读 合成书甲")
            await("restored scroll"){ element("标记读完")!=null && descendants(body).filterIsInstance<ScrollView>().first().scrollY>0 }
            tap("标记读完");tap("读完书籍")
            await("explicit completion"){element("读完 · 1 本")!=null && element("合成书乙")==null}
            result.putString("stream","PASS: query, synopsis, outline, next chapter, scroll, restart, finish, resume across days without losing the chosen filter/search, and IME Done saves exactly once.")
        } catch (e:Throwable) {
            result.putString("stream","FAIL: "+e.stackTraceToString())
        } finally { runCatching { close?.invoke() };executor.shutdownNow() }
        finish(if(result.getString("stream")?.startsWith("PASS")==true)Activity.RESULT_OK else Activity.RESULT_CANCELED,result)
    }
}
