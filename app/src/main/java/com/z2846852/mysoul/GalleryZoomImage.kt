package com.z2846852.mysoul

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView

/** Fit original image, zoom around fingers and clamp panning to image edges. */
@android.annotation.SuppressLint("AppCompatCustomView") // This screen uses the platform Activity theme.
internal class GalleryZoomImage(context:Context):ImageView(context){
    private val transform=Matrix()
    private var bitmapWidth=0f
    private var bitmapHeight=0f
    private var fit=1f
    private var zoom=1f
    var onNavigate:((Int)->Unit)?=null
    private val scale=ScaleGestureDetector(context,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
        override fun onScale(detector:ScaleGestureDetector):Boolean{
            val next=(zoom*detector.scaleFactor).coerceIn(1f,8f)
            transform.postScale(next/zoom,next/zoom,detector.focusX,detector.focusY);zoom=next
            clamp();return true
        }
    })
    private val gestures=GestureDetector(context,object:GestureDetector.SimpleOnGestureListener(){
        override fun onDown(e:MotionEvent)=true
        override fun onScroll(e1:MotionEvent?,e2:MotionEvent,distanceX:Float,distanceY:Float):Boolean{
            if(!scale.isInProgress&&e2.pointerCount==1&&zoom>1f){transform.postTranslate(-distanceX,-distanceY);clamp()}
            return true
        }
        override fun onFling(e1:MotionEvent?,e2:MotionEvent,velocityX:Float,velocityY:Float):Boolean{
            if(e1!=null&&zoom<=1.01f&&!scale.isInProgress&&kotlin.math.abs(e2.x-e1.x)>80*resources.displayMetrics.density&&kotlin.math.abs(velocityX)>kotlin.math.abs(velocityY)*1.5f){
                onNavigate?.invoke(if(velocityX<0)1 else -1);return true
            }
            return false
        }
        override fun onDoubleTap(e:MotionEvent):Boolean{
            if(zoom>1f)reset() else{transform.postScale(2f,2f,e.x,e.y);zoom=2f;clamp()}
            return true
        }
        override fun onSingleTapConfirmed(e:MotionEvent):Boolean{performClick();return true}
    })
    init{scaleType=ScaleType.MATRIX;isClickable=true;isFocusable=true}
    override fun setImageBitmap(bm:Bitmap?){
        super.setImageBitmap(bm)
        bitmapWidth=bm?.width?.toFloat()?:0f;bitmapHeight=bm?.height?.toFloat()?:0f
        reset()
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){super.onSizeChanged(w,h,oldw,oldh);reset()}
    private fun reset(){
        if(bitmapWidth<=0f||bitmapHeight<=0f||width<=0||height<=0)return
        fit=minOf(width/bitmapWidth,height/bitmapHeight);zoom=1f
        transform.setScale(fit,fit)
        transform.postTranslate((width-bitmapWidth*fit)/2,(height-bitmapHeight*fit)/2)
        imageMatrix=transform
    }
    private fun clamp(){
        if(bitmapWidth<=0f||bitmapHeight<=0f)return
        val box=RectF(0f,0f,bitmapWidth,bitmapHeight);transform.mapRect(box)
        val dx=if(box.width()<=width)(width-box.width())/2-box.left else when{box.left>0->-box.left;box.right<width->width-box.right;else->0f}
        val dy=if(box.height()<=height)(height-box.height())/2-box.top else when{box.top>0->-box.top;box.bottom<height->height-box.bottom;else->0f}
        transform.postTranslate(dx,dy);imageMatrix=transform
    }
    override fun onTouchEvent(event:MotionEvent):Boolean{
        scale.onTouchEvent(event);gestures.onTouchEvent(event);return true
    }
    override fun performClick():Boolean{super.performClick();return true}
}
