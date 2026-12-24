package com.z2846852.mysoul

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Original 24-unit stroke illustrations; no bundled icon font or third-party graphics. */
internal class TodoGlyph(private val a:Activity, private val key:String, private val tint:Int):View(a) {
    private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=tint; style=Paint.Style.STROKE; strokeWidth=1.65f; strokeJoin=Paint.Join.ROUND; strokeCap=Paint.Cap.ROUND }
    init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(c:Canvas) {
        super.onDraw(c)
        val size=minOf(width,height)*.8f
        val save=c.save();c.translate((width-size)/2,(height-size)/2);c.scale(size/24f,size/24f)
        fun line(x:Int,y:Int,x1:Int,y1:Int)=c.drawLine(x.toFloat(),y.toFloat(),x1.toFloat(),y1.toFloat(),p)
        fun rect(x:Int,y:Int,x1:Int,y1:Int,r:Float)=c.drawRoundRect(RectF(x.toFloat(),y.toFloat(),x1.toFloat(),y1.toFloat()),r,r,p)
        fun circle(x:Int,y:Int,r:Float)=c.drawCircle(x.toFloat(),y.toFloat(),r,p)
        fun path(vararg pts:Int){ val q=Path();q.moveTo(pts[0].toFloat(),pts[1].toFloat());var i=2;while(i<pts.size){q.lineTo(pts[i].toFloat(),pts[i+1].toFloat());i+=2};c.drawPath(q,p) }
        when(key) {
            "TODAY"->{rect(3,5,21,21,4f);line(3,10,21,10);line(8,3,8,7);line(16,3,16,7);path(8,15,11,18,16,13)}
            "BACKUP"->{path(3,15,3,20,21,20,21,15);line(12,16,12,3);path(7,8,12,3,17,8)}
            "COCOON"->{path(12,2,15,9,22,12,15,15,12,22,9,15,2,12,9,9,12,2)}
            "BOOKS"->{rect(3,4,8,20,1f);rect(8,4,13,20,1f);path(14,6,18,5,22,19,18,20,14,6)}
            "TOOLS"->{rect(3,3,10,10,2f);rect(14,3,21,10,2f);rect(3,14,10,21,2f);rect(14,14,21,21,2f)}
            "HISTORY"->{circle(12,12,8.5f);path(12,7,12,12,16,14)}
            "WISHES","WANTS"->{path(12,20,4,12,3,8,5,5,8,4,12,7,16,4,19,5,21,8,20,12,12,20)}
            "EXPERIMENTS","EXPERIMENT_LOG"->{path(8,3,16,3);path(10,3,10,10,4,19,5,21,19,21,20,19,14,10,14,3);line(7,15,17,15)}
            "COMPUTER"->{rect(2,4,22,17,2f);path(12,17,12,21);line(7,21,17,21)}
            "STORAGE"->{rect(3,5,21,19,3f);line(3,13,21,13);circle(17,16,0.6f)}
            "IMPORT"->{path(3,15,3,20,21,20,21,15);line(12,3,12,15);path(7,10,12,15,17,10)}
            "SETTINGS"->{line(3,8,9,8);line(15,8,21,8);circle(12,8,3f);line(3,16,5,16);line(11,16,21,16);circle(8,16,3f)}
            "PIN"->{path(8,3,17,3,15,10,19,14,5,14,9,10,8,3);line(12,14,12,21)}
            else->{circle(10,10,6f);line(15,15,21,21)}
        }
        c.restoreToCount(save)
    }
}

internal object TodoDesign {
    fun d(a:Activity,n:Int)=ThinkTabChrome.dp(a,n)
    fun panel(a:Activity,fill:Int,stroke:Int=SoulColors.line,r:Int=18)=GradientDrawable().apply {
        setColor(fill);cornerRadius=d(a,r).toFloat();setStroke(d(a,1),stroke)
    }
    fun touch(a:Activity,fill:Int,stroke:Int=SoulColors.line,r:Int=16)=RippleDrawable(
        ColorStateList.valueOf(0x3363d7b7),panel(a,fill,stroke,r),null)
    fun type(a:Activity,text:String,size:Float,color:Int=SoulColors.text,bold:Boolean=false)=
        TextView(a).apply{this.text=text;textSize=size;setTextColor(color);if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)}
    fun kicker(a:Activity,text:String)=type(a,text,11f,SoulColors.green,true).apply{letterSpacing=.12f}
    fun emblem(a:Activity,key:String,color:Int)=TodoGlyph(a,key,color).apply{
        background=panel(a,(color and 0x00ffffff) or 0x19000000,(color and 0x00ffffff) or 0x33000000,12)
        val pad=d(a,5);setPadding(pad,pad,pad,pad)
    }
    fun inset(a:Activity,v:View,top:Int=0,bottom:Int=0)=LinearLayout.LayoutParams(-1,-2).apply{
        topMargin=d(a,top);bottomMargin=d(a,bottom)
    }.also {v.layoutParams=it}
    fun mast(a:Activity,parent:LinearLayout,kicker:String,title:String,detail:String){
        val block=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(d(a,3),d(a,10),d(a,3),d(a,13))}
        block.addView(TodoDesign.kicker(a,kicker));block.addView(type(a,title,29f,SoulColors.text,true))
        if(detail.isNotBlank())block.addView(type(a,detail,14f,SoulColors.muted).apply{setPadding(0,d(a,3),0,0)})
        parent.addView(block)
    }
}
