package com.z2846852.mysoul

/**
 * UI-owned attempt state. Only [Attempt.valid] is read across the worker boundary.
 * An expired attempt must never update the next attempt's UI, even if HTTP returns late.
 * The actual cloud jobs still run serially, preventing overlapping writes.
 */
internal class TodoSyncRun {
    companion object {
        const val SLOW_MS=8_000L
        const val TIMEOUT_MS=60_000L
    }
    class Attempt {
        @Volatile var valid=true
            private set
        internal fun invalidate(){valid=false}
    }
    data class Completion(val repeat:Boolean)
    private var current:Attempt?=null
    private var again=false
    val isBusy get()=current!=null
    fun isCurrent(attempt:Attempt)=current===attempt
    fun begin(repeatIfBusy:Boolean):Attempt?{
        if(current!=null){
            if(repeatIfBusy)again=true
            return null
        }
        again=false
        return Attempt().also{current=it}
    }
    fun finish(attempt:Attempt):Completion?{
        if(!isCurrent(attempt))return null
        val completed=Completion(again)
        cancel()
        return completed
    }
    fun cancel(){
        current?.invalidate()
        current=null
        again=false
    }
}
