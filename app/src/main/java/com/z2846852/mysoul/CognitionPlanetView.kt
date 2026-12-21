package com.z2846852.mysoul

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/** Decorative only. The adjacent native label and count are the accessible touch target. */
internal class CognitionPlanetView(
    context:Context, private val color:Int, private val variant:Int
):View(context){
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbit=RectF()
    private var shine:RadialGradient?=null
    private fun tone(alpha:Int)=Color.argb(alpha,Color.red(color),Color.green(color),Color.blue(color))
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        if(w>0&&h>0){
            val d=h/64f
            shine=RadialGradient(w*.50f-5*d,27*d,21*d,intArrayOf(0xfff3f7ff.toInt(),color,tone(135)),floatArrayOf(0f,.38f,1f),Shader.TileMode.CLAMP)
        }
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val d=height/64f
        val x=width/2f
        val y=32*d
        brush.color=tone(26);canvas.drawCircle(x,y,25*d,brush)
        brush.color=tone(26);canvas.drawCircle(x,y,19*d,brush)
        brush.shader=shine
        canvas.drawCircle(x,y,13.5f*d,brush)
        brush.shader=null
        orbit.set(x-29*d,y-8*d,x+29*d,y+8*d)
        canvas.save()
        canvas.rotate(if(variant%2==0)-23f else 19f,x,y)
        brush.style=Paint.Style.STROKE;brush.strokeWidth=d
        brush.color=tone(105);canvas.drawOval(orbit,brush)
        brush.color=tone(195);canvas.drawArc(orbit,10f,142f,false,brush)
        brush.style=Paint.Style.FILL
        canvas.drawCircle(x+23*d,y-4.7f*d,2*d,brush)
        canvas.restore()
        brush.color=tone(170);canvas.drawCircle(x-33*d,y-15*d,1.6f*d,brush)
        brush.color=tone(95);canvas.drawCircle(x+34*d,y+14*d,1.1f*d,brush)
    }
}
