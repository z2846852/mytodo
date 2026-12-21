package com.z2846852.mysoul

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.widget.*
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.Executor
import com.z2846852.mykit.GitHubClient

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

internal object MonthlyReviewReminder {
    private const val ID=928646
    private const val CHANNEL="monthly_review"
    const val EXTRA="open_monthly_review"
    fun schedule(context:Context){
        val scheduler=context.getSystemService(JobScheduler::class.java)
        if(scheduler?.getPendingJob(ID)!=null)return
        runCatching{scheduler?.schedule(JobInfo.Builder(ID,ComponentName(context,MonthlyReviewJobService::class.java))
            .setPeriodic(24*60*60*1000L).setPersisted(true).build())}
    }
    fun allowed(context:Context):Boolean =
        (Build.VERSION.SDK_INT<33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED) &&
            context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled()==true
    fun update(context:Context){
        val manager=context.getSystemService(NotificationManager::class.java)?:return
        val pending=MonthlyReviewStore(context).pending()
        if(pending.isEmpty()){manager.cancel(ID);return}
        if(!allowed(context))return
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"月度认知复盘",NotificationManager.IMPORTANCE_DEFAULT))
        val intent=Intent(context,MainActivity::class.java).putExtra(EXTRA,true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi=PendingIntent.getActivity(context,ID,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification=Notification.Builder(context,CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("月度认知复盘待完成").setContentText(pending.first().toString()+" · "+pending.size+" 期未完成")
            .setContentIntent(pi).setAutoCancel(true).setOnlyAlertOnce(true).build()
        manager.notify(ID,notification)
    }
}

class MonthlyReviewJobService:JobService(){
    override fun onStartJob(params:JobParameters):Boolean{runCatching{MonthlyReviewReminder.update(this)};return false}
    override fun onStopJob(params:JobParameters)=false
}

internal class MonthlyReviewDialog(private val activity:Activity,private val token:String,
    private val executor:Executor,private val changed:()->Unit){
    private val store=MonthlyReviewStore(activity)
    private fun toast(text:String)=Toast.makeText(activity,text,Toast.LENGTH_LONG).show()
    private fun copy(text:String){
        activity.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("月度认知复盘",text))
        toast("已复制 AI 执行指令，请发送给 AI")
    }
    private fun alive()=!activity.isFinishing&&!activity.isDestroyed
    fun open(month:YearMonth=store.due()){
        val state=try{store.open(month)}catch(e:Exception){toast("本机复盘记录无法读取，未覆盖原数据");return}
        val request=state.getJSONObject("request")
        val answers=state.getJSONObject("answers")
        val submitted=state.optBoolean("submitted")
        val independent=state.optJSONObject("independent")
        val comparison=state.optJSONObject("comparison")
        val layout=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(12))}
        val scroll=ScrollView(activity).apply{addView(layout)}
        val dialog=AlertDialog.Builder(activity).setTitle("月度认知复盘 · "+month).setView(scroll)
            .setNegativeButton("关闭",null).create()
        fun text(value:String,size:Float=14f)=TextView(activity).apply{
            text=value;textSize=size;setPadding(0,dp(5),0,dp(5));setTextIsSelectable(true);layout.addView(this)
        }
        fun action(title:String,run:()->Unit):Button=Button(activity).apply{
            text=title;isAllCaps=false;minHeight=dp(48);setOnClickListener{run()};layout.addView(this)
        }
        fun redraw(){if(alive()){dialog.dismiss();changed();open(month)}}
        fun save():Boolean=runCatching{store.write(month,state);true}.getOrElse{toast("保存失败，请勿关闭页面后直接重试");false}
        text(when{
            MonthlyReview.complete(state)->"已完成 · 本人答案、AI 独立答案与对照均已保留"
            state.optBoolean("uploaded")->"待 AI 回答 · 请复制指令并发送给 AI"
            submitted->"本人答案已锁定 · 待上传"
            else->"待本人回答 · 先独立作答，无法确认时可写「不确定」"
        },16f)
        val q=request.getJSONArray("questions")
        for(i in 0 until q.length()){
            val row=q.getJSONObject(i);val id=row.getString("id")
            text((i+1).toString()+". "+row.getString("question"),16f)
            if(submitted){text("本人："+answers.optString(id))}
            else {
                val field=EditText(activity).apply{
                    hint="输入本人判断及证据";setText(answers.optString(id));minLines=2;maxLines=8
                    inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
                layout.addView(field)
                field.addTextChangedListener(object:TextWatcher{
                    override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                    override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){answers.put(id,s?.toString().orEmpty());save()}
                    override fun afterTextChanged(s:Editable?){}
                })
            }
            independent?.optJSONObject("answers")?.optJSONObject(id)?.let{r->
                text("AI 独立："+r.optString("answer")+"\n可信类型："+r.optString("certainty")+"\n证据："+r.optJSONArray("evidence"))
            }
            comparison?.optJSONObject("differences")?.let{text("差异："+it.optString(id))}
        }
        if(!submitted)action("提交本人答案（提交后锁定）"){
            if(!MonthlyReview.allAnswered(request,answers)){toast("请先回答全部问题");return@action}
            if(MonthlyReview.self(request,answers).toString().toByteArray(Charsets.UTF_8).size>256_000){toast("答案过长，请缩短");return@action}
            AlertDialog.Builder(activity).setTitle("锁定本月本人答案？")
                .setMessage("提交后保留原始判断，不因 AI 结论修改。")
                .setNegativeButton("返回",null).setPositiveButton("提交"){_,_->
                    state.put("submitted",true);if(save())redraw() else state.put("submitted",false)
                }.show()
        }
        if(submitted&&!state.optBoolean("uploaded")){
            lateinit var upload:Button
            upload=action("上传本人答案与独立问卷"){
                if(token.isBlank()){toast("请在设置配置私有 mydiary 的 PAT");return@action}
                upload.isEnabled=false;upload.text="正在上传…"
                val self=MonthlyReview.self(request,answers)
                executor.execute{
                    val result=runCatching{
                        val source=Source(activity.applicationContext,token)
                        val branch=source.checkArchiveTarget(MonthlyReview.REPO)
                        source.uploadMonthlyReview(month,"request",request,branch)
                        source.uploadMonthlyReview(month,"self",self,branch)
                    }
                    activity.runOnUiThread{
                        if(result.isSuccess){state.put("uploaded",true);if(save()&&dialog.isShowing)redraw()}
                        else if(alive()){upload.isEnabled=true;upload.text="上传失败 · 重试";toast("上传失败或远端已存在不同内容；本机答案保留")}
                    }
                }
            }
        }
        if(state.optBoolean("uploaded")){
            action("复制 AI 独立分析指令"){copy(MonthlyReview.prompt(month))}
            lateinit var refresh:Button
            refresh=action("刷新 AI 回答与认知差异"){
                if(token.isBlank()){toast("请在设置配置 GitHub PAT");return@action}
                refresh.isEnabled=false;refresh.text="正在读取…"
                executor.execute{
                    val result=runCatching{
                        val source=Source(activity.applicationContext,token)
                        fun read(kind:String):JSONObject?=try{JSONObject(source.readMonthlyReview(month,kind))}
                            catch(e:GitHubClient.HttpError){if(e.status==404)null else throw e}
                        val a=read("independent")
                        if(a!=null)MonthlyReview.validateIndependent(request,a)
                        val c=read("comparison")
                        if(c!=null){require(a!=null);MonthlyReview.validateComparison(request,c)}
                        a to c
                    }
                    activity.runOnUiThread{
                        if(result.isSuccess){
                            val (a,c)=result.getOrThrow()
                            if(a!=null)state.put("independent",a)
                            if(c!=null)state.put("comparison",c)
                            if(save()){runCatching{MonthlyReviewReminder.update(activity)};if(dialog.isShowing)redraw()}
                            if(a==null||c==null)toast("AI 尚未提交全部结果")
                        }else if(alive()){refresh.isEnabled=true;refresh.text="刷新失败 · 重试";toast("读取或校验失败，原记录保留")}
                    }
                }
            }
        }
        comparison?.let{
            text("下月行动："+it.optString("action"),16f)
            text("验证标准："+it.optString("verification"))
            val next=it.getJSONArray("next_questions")
            text("下月动态问题")
            for(i in 0 until next.length())text((i+1).toString()+". "+next.getString(i))
        }
        action("历史复盘"){
            val months=store.months()
            AlertDialog.Builder(activity).setTitle("历史复盘").setItems(months.map{m->
                m.toString()+" · "+if(store.read(m)?.let(MonthlyReview::complete)==true)"已完成" else "待完成"
            }.toTypedArray()){_,i->dialog.dismiss();open(months[i])}.show()
        }
        action("每月提醒日："+store.day+"日"){
            val values=(1..28).map{it.toString()+"日"}.toTypedArray()
            AlertDialog.Builder(activity).setTitle("每月复盘提醒日").setSingleChoiceItems(values,store.day-1){d,i->
                store.day=i+1;d.dismiss();dialog.dismiss();changed();open()
            }.setNegativeButton("取消",null).show()
        }
        if(!MonthlyReviewReminder.allowed(activity))action("开启系统复盘通知"){
            if(Build.VERSION.SDK_INT>=33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),9286)
            else activity.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,activity.packageName))
        }
        dialog.show()
    }
    private fun dp(n:Int)=(n*activity.resources.displayMetrics.density).toInt()
}
