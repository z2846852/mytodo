package com.z2846852.mysoul

import android.content.Context
import com.z2846852.mykit.FeatureUsage
import com.z2846852.mykit.FeatureUsageHost
import com.z2846852.mykit.FeatureUsageSync

/** A whitelist, not analytics properties: no text, page identity, or user input accepted. */
internal enum class ThinkFeature(private val id: String, val title: String) : FeatureUsage.Feature {
    DIARY("diary", "日记"),
    ALBUM("album", "相册"),
    COGNITION("cognition", "认知"),
    COGNITION_MODELS("cognition_models", "认知星图与模型"),
    WELFARE("welfare", "福利星球"),
    COCOON("cocoon", "茧房"),
    FINANCE("finance", "财务"),
    THIS_DAY("this_day", "那年今日"),
    JOTS("jots", "碎碎念");

    override fun key() = id

    companion object {
        /** Call only from a deliberate navigation action; render/show never records. */
        fun forTabEntry(current: Int, next: Int): ThinkFeature? {
            if (current == next) return null
            return when (next) {
                2 -> DIARY
                3 -> COGNITION
                5 -> FINANCE
                6 -> COCOON
                else -> null
            }
        }
    }
}

internal object ThinkFeatureUsage {
    private var host: FeatureUsageHost<ThinkFeature>? = null

    @Synchronized
    fun get(context: Context): FeatureUsageHost<ThinkFeature> =
        host ?: FeatureUsageHost(context.applicationContext, ThinkFeature::class.java, FeatureUsageSync.App.THINK)
            .also { host = it }
}
