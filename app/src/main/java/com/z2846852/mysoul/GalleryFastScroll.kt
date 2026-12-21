package com.z2846852.mysoul

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/** Right edge drag handle; transparent area outside the handle does not intercept the grid. */
internal class GalleryFastScroll(context:Context):View(context){
    var onSeek:((Float,Boolean)->Unit)?=null
    var hint=""
    private var fraction=0f
    private var dragging=false
    private var lastY=0f
    private var sensitivity=1f
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private fun dp(v:Int)=v*resources.displayMetrics.density
    private fun center()=dp(18)+(height-dp(36)).coerceAtLeast(1f)*fraction
    fun update(value:Float,label:String){if(!dragging){fraction=value.coerceIn(0f,1f);hint=label;invalidate()}}
    override fun onDraw(canvas:Canvas){
        val x=width-dp(6);val y=center()
        paint.color=0x335da3db
        canvas.drawRoundRect(x-dp(1),dp(12),x+dp(1),height-dp(12),dp(1),dp(1),paint)
        paint.color=0xdd82b8f3.toInt()
        canvas.drawRoundRect(x-dp(4),y-dp(17),x+dp(4),y+dp(17),dp(4),dp(4),paint)
        if(dragging){
            paint.color=0xee253c56.toInt()
            val top=(y-dp(18)).coerceIn(0f,(height-dp(36)).coerceAtLeast(0f))
            canvas.drawRoundRect(0f,top,width-dp(14),top+dp(36),dp(5),dp(5),paint)
            paint.color=Color.WHITE;paint.textSize=dp(11);paint.textAlign=Paint.Align.CENTER
            canvas.drawText(hint.substringBefore(" · "),(width-dp(14))/2,top+dp(14),paint)
            val sub=hint.substringAfter(" · ","")+(if(sensitivity<1f)" · 微调" else "")
            canvas.drawText(sub,(width-dp(14))/2,top+dp(28),paint)
        }
    }
    override fun onTouchEvent(event:MotionEvent):Boolean{
        val track=(height-dp(36)).coerceAtLeast(1f)
        when(event.actionMasked){
            MotionEvent.ACTION_DOWN->{
                if(event.x<width-dp(24))return false
                dragging=true;lastY=event.y;sensitivity=1f
                parent.requestDisallowInterceptTouchEvent(true)
                if(kotlin.math.abs(event.y-center())>dp(24))fraction=((event.y-dp(18))/track).coerceIn(0f,1f)
            }
            MotionEvent.ACTION_MOVE->{
                if(!dragging)return false
                sensitivity=GalleryBrowseLayout.scrubSensitivity((width-event.x)/resources.displayMetrics.density)
                fraction=GalleryBrowseLayout.scrub(fraction,event.y-lastY,track,sensitivity)
                lastY=event.y
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->if(!dragging)return false
            else->return dragging
        }
        val finished=event.actionMasked==MotionEvent.ACTION_UP||event.actionMasked==MotionEvent.ACTION_CANCEL
        onSeek?.invoke(fraction,finished)
        if(finished){dragging=false;parent.requestDisallowInterceptTouchEvent(false);performClick()}
        invalidate();return true
    }
    override fun performClick():Boolean{super.performClick();return true}
}
