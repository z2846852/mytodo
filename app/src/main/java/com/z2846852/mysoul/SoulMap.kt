package com.z2846852.mysoul

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

object SoulColors {
    val bg=Color.rgb(13,19,32)
    val panel=Color.rgb(25,35,54)
    val selected=Color.rgb(43,42,73)
    val line=Color.rgb(49,65,89)
    val text=Color.rgb(239,243,252)
    val muted=Color.rgb(174,188,209)
    val blue=Color.rgb(125,174,255)
    val purple=Color.rgb(191,163,255)
    val green=Color.rgb(105,217,181)
    val amber=Color.rgb(243,195,113)
    val red=Color.rgb(255,132,142)
}
data class SoulNode(val title:String,val subtitle:String,val detail:String,val accent:Int,val target:Int)

/** Real accessible views, measured as a radial dashboard: four module cards around the central circle. */
class SoulMap(context:Context,private val nodes:List<SoulNode>,private val onSelect:(Int)->Unit):ViewGroup(context){
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun bg(fill:Int,stroke:Int,radius:Float)=GradientDrawable().apply{
        setColor(fill);setStroke(dp(1),stroke);cornerRadius=radius
    }
    private fun line(text:String,size:Float,color:Int,bold:Boolean=false)=TextView(context).apply{
        this.text=text;textSize=size;setTextColor(color);gravity=Gravity.CENTER;maxLines=2
        if(bold)setTypeface(typeface,Typeface.BOLD)
    }
    init{
        require(nodes.size==4);setWillNotDraw(false)
        nodes.forEach{node->
            val item=LinearLayout(context).apply{
                orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(dp(5),dp(4),dp(5),dp(4))
                background=bg(SoulColors.panel,node.accent,dp(18).toFloat())
                isClickable=true;isFocusable=true;contentDescription=node.title+" "+node.subtitle+" "+node.detail
                setOnClickListener{onSelect(node.target)}
                addView(line(node.title,14f,node.accent,true))
                addView(line(node.subtitle,12f,SoulColors.text))
                addView(line(node.detail,11f,SoulColors.muted))
            }
            addView(item)
        }
        val hub=LinearLayout(context).apply{
            orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
            background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(Color.rgb(64,52,101),Color.rgb(28,41,68))).apply{
                shape=GradientDrawable.OVAL;setStroke(dp(2),SoulColors.purple)
            }
            addView(line("My Soul",20f,SoulColors.text,true));addView(line("个人认知中心",11f,SoulColors.muted))
            contentDescription="My Soul 个人认知中心"
        }
        addView(hub)
    }
    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
        val w=MeasureSpec.getSize(widthMeasureSpec);val h=resolveSize(dp(332),heightMeasureSpec)
        setMeasuredDimension(w,h)
        val cardW=((w-dp(12))/2).coerceAtLeast(1).coerceAtMost(dp(170))
        val cardH=dp(87).coerceAtMost(h/3).coerceAtLeast(1)
        val hub=dp(114).coerceAtMost((h-2*cardH-dp(12)).coerceAtLeast(1)).coerceAtMost(w)
        for(i in 0..3)getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cardW,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(cardH,MeasureSpec.EXACTLY))
        getChildAt(4).measure(MeasureSpec.makeMeasureSpec(hub,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(hub,MeasureSpec.EXACTLY))
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        val w=r-l;val h=b-t
        for(i in 0..3){
            val c=getChildAt(i);val cw=c.measuredWidth;val ch=c.measuredHeight
            val x=if(i%2==0)(w/4-cw/2).coerceAtLeast(0) else (3*w/4-cw/2).coerceAtMost(w-cw)
            val y=if(i<2)dp(6) else h-ch-dp(6)
            c.layout(x,y,x+cw,y+ch)
        }
        val hub=getChildAt(4);val x=(w-hub.measuredWidth)/2;val y=(h-hub.measuredHeight)/2
        hub.layout(x,y,x+hub.measuredWidth,y+hub.measuredHeight)
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val cx=width/2f;val cy=height/2f
        paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(1).toFloat();paint.color=SoulColors.line
        canvas.drawCircle(cx,cy,dp(69).toFloat(),paint)
        for(i in 0..3){
            val c=getChildAt(i);paint.color=nodes[i].accent;paint.alpha=115
            canvas.drawLine(cx,cy,(c.left+c.right)/2f,(c.top+c.bottom)/2f,paint)
        }
        paint.alpha=255
    }
}
