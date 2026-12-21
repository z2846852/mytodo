package com.z2846852.mysoul

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File

internal fun Context.reviewFingerprint(observation: MediaObservation, active: () -> Unit): PhonePhoto {
    val uri = Uri.parse(observation.uri)
    val source = if (Build.VERSION.SDK_INT >= 29 &&
        checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED)
        MediaStore.setRequireOriginal(uri) else uri
    return checkNotNull(contentResolver.openInputStream(source)).use {
        PhoneReview.fingerprint(it, observation.size, active)
    }
}

internal fun Activity.phoneReviewForm(photos: Map<String, PhonePhoto>, existing: Map<String, PhoneMark>,
                                      save: (ReviewBatchChange) -> Unit) {
    val count = photos.size
    val names = PhoneReview.names
    val unique = photos.values.distinctBy { it.id }
    val previous = unique.mapNotNull { existing[it.id] }
    showReviewBatchForm(this, names, count, previous.size != unique.size) { change ->
        fun tags(ids: Set<String>) = ids.joinToString("、") { names.getValue(it) }
        val summary = buildString {
            append("所选 $count 张，按原图合并为 ${unique.size} 项。")
            if (previous.isNotEmpty()) append("\n其中 ${previous.size} 项已有手机记录，同内容的副本一起更新。")
            append("\n分类：").append(change.group?.title ?: "保留原分类")
            if (change.add.isNotEmpty()) append("\n添加：").append(tags(change.add))
            if (change.remove.isNotEmpty()) append("\n移除：").append(tags(change.remove))
            append("\n其余细标签保留。只存手机，不自动发送。")
        }
        showSecureReviewDialog(AlertDialog.Builder(this).setTitle("加入手机复核箱？")
            .setMessage(summary).setNegativeButton("取消", null)
            .setPositiveButton("仅存手机") { _, _ -> save(change) })
    }
}

internal data class PhoneOffer(val rows: List<PhoneMark>, val unavailable: Int) {
    fun message(): String = buildString {
        append("本次选发 ${rows.size} 项")
        if (unavailable > 0) append("\n$unavailable 项已隐藏、已归档、变更或不可见，保留在手机。")
        if (rows.isEmpty()) {
            append("\n在手机相册长按多选 → 复核。要重发，可再次保存所选照片。")
        } else {
            append("\n只发照片内容指纹、字节数、分类和细标签，不传照片、文件名或位置。")
            append("\n标签包会存到已配对电脑的接收目录，需在 Window 手动确认导入。")
        }
    }
}

internal fun Activity.choosePhoneBatches(batches: List<List<PhoneMark>>, next: (List<PhoneMark>) -> Unit) {
    val checked = BooleanArray(batches.size)
    val time = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.CHINA)
    val titles = batches.mapIndexed { index, group ->
        val stamp = group.first().version.substringBefore('-').toLongOrNull()?.let { time.format(java.util.Date(it)) }
        val categories = group.mapNotNull { it.choice.group?.title }.distinct().joinToString("、")
        val tags = group.flatMap { it.choice.labels }.distinct().map { PhoneReview.names.getValue(it) }
        val detail = tags.take(2).joinToString("、") + (if (tags.size > 2) "…" else "")
        "#${index + 1}  ${stamp.orEmpty()} · ${group.size} 项\n" + listOf(categories, detail).filter { it.isNotBlank() }.joinToString(" · ")
    }.toTypedArray()
    var dialog: AlertDialog? = null
    fun redraw() {
        val count = checked.indices.sumOf { if (checked[it]) batches[it].size else 0 }
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            isEnabled = count in 1..PhoneReview.PACKET_LIMIT
            text = if (count > PhoneReview.PACKET_LIMIT) "最多 ${PhoneReview.PACKET_LIMIT} 项" else "核对 $count 项"
        }
        dialog?.getButton(AlertDialog.BUTTON_NEUTRAL)?.text = if (checked.all { it }) "清空" else "全选"
    }
    val box = showSecureReviewDialog(AlertDialog.Builder(this)
        .setTitle("选择待发批次 · ${batches.size} 批")
        .setMultiChoiceItems(titles, checked) { _, i, value -> checked[i] = value; redraw() }
        .setNeutralButton("全选", null)
        .setNegativeButton("取消", null)
        .setPositiveButton("核对", null))
    dialog = box
    box.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
        val value = !checked.all { it }
        checked.indices.forEach { checked[it] = value; box.listView.setItemChecked(it, value) }
        redraw()
    }
    box.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val chosen = batches.filterIndexed { i, _ -> checked[i] }.flatten()
        if (chosen.size in 1..PhoneReview.PACKET_LIMIT) {
            box.dismiss()
            next(chosen)
        }
    }
    redraw()
}

internal fun Context.pendingReviewBatches(): List<List<PhoneMark>> =
    PhoneReviewDb(this).use { it.marks() }.values.filter { it.pending }.distinctBy { it.photo.id }
        .groupBy { it.version }.values.toList().asReversed().flatMap { it.chunked(PhoneReview.PACKET_LIMIT) }

internal fun Context.preparePhoneOffer(task: AlbumTransfer, chosen: List<PhoneMark>): PhoneOffer {
    require(chosen.size in 1..PhoneReview.PACKET_LIMIT)
    val copies = PhoneReviewDb(this).use { it.marks() }.entries.groupBy { it.value.photo.id }
    val gallery = GalleryJournal(this).use { it.marks() }
    val ready = chosen.filter { expected ->
        task.check()
        expected.pending && copies[expected.photo.id].orEmpty().any { (key, row) ->
            row == expected && GalleryActions.active(gallery[key] ?: GalleryMark()) &&
                GalleryExternalAccess.check(contentResolver, key) == GalleryExternalAccess.Outcome.MATCH
        }
    }
    return PhoneOffer(ready, chosen.size - ready.size)
}

internal fun Context.sendPhoneOffer(offer: PhoneOffer, task: AlbumTransfer, limit: Long): String {
    require(preparePhoneOffer(task, offer.rows).rows == offer.rows) { "待发标签或权限已变化，请重新核对。" }
    val payload = PhoneReview.packet(offer.rows)
    require(payload.size <= limit) { "标签包超过电脑接收限制。" }
    val temp = File.createTempFile("review-", ".tmp", cacheDir)
    try {
        temp.writeBytes(payload)
        val name = task.upload(temp, "MyThink-review.json", payload.size.toLong()) {}
        PhoneReviewDb(this).use { it.received(offer.rows) }
        return name
    } finally {
        temp.delete()
    }
}
