package com.z2846852.mysoul

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView

/** Local draft. Changing tabs, searching options and cancelling send no requests. */
internal class AlbumFilterDialog(
    private val host: Activity,
    folderName: String,
    private val catalog: AlbumFacets,
    initial: AlbumFilters,
    private val submit: (AlbumFilters) -> Unit
) : Dialog(host, android.R.style.Theme_Material_Dialog_NoActionBar) {
    private val colors = SoulColors
    private val draft = initial.values.toMutableMap()
    private var current = catalog.facets.first()
    private var visible = current.options

    private fun dp(n: Int) = (host.resources.displayMetrics.density * n).toInt()
    private fun bg(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(12).toFloat()
    }
    private fun label(value: String, size: Float = 14f) = TextView(host).apply {
        text = value
        textSize = size
        setTextColor(SoulColors.text)
        ellipsize = TextUtils.TruncateAt.END
        maxLines = 2
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun action(value: String, tap: () -> Unit) = Button(host).apply {
        text = value
        textSize = 14f
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(4), 0, dp(4), 0)
        setTextColor(SoulColors.text)
        background = bg(SoulColors.panel)
        setOnClickListener { tap() }
    }
    private val applyButton = action("应用") {
        val result = catalog.select(draft)
        dismiss()
        submit(result)
    }.apply {
        setTextColor(colors.bg)
        setTypeface(typeface, Typeface.BOLD)
        background = bg(colors.green)
    }
    private val tabs = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private val search = EditText(host).apply {
        setSingleLine()
        textSize = 14f
        hint = "查找选项"
        setHintTextColor(colors.muted)
        setTextColor(colors.text)
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }
    private val choices = object : BaseAdapter() {
        override fun getCount() = visible.size + 1
        override fun getItem(position: Int) = if (position == 0) null else visible[position - 1]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val item = getItem(position)
            val selected = draft[current.key] == item?.id
            val row = recycled as? LinearLayout ?: LinearLayout(host).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                addView(label(""), LayoutParams(0, -2, 1f))
                addView(label("", 12f), LayoutParams(-2, -2).apply { marginStart = dp(4) })
            }
            val title = item?.label ?: "不限"
            val count = item?.count ?: catalog.total
            row.background = if (selected) bg(colors.selected) else null
            (row.getChildAt(0) as TextView).apply {
                text = if (selected) "✓ $title" else title
                setTextColor(if (selected) colors.green else colors.text)
            }
            (row.getChildAt(1) as TextView).apply {
                text = count.toString()
                setTextColor(colors.muted)
            }
            row.contentDescription = "$title，$count 张" + if (selected) "，已选" else ""
            return row
        }
    }
    private val list = ListView(host).apply {
        adapter = choices
        divider = null
        setOnItemClickListener { _, _, position, _ ->
            val choice = choices.getItem(position)
            if (choice == null || draft[current.key] == choice.id) draft.remove(current.key)
            else draft[current.key] = choice.id
            renderSelection()
        }
    }

    init {
        val root = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(colors.bg)
            setPadding(dp(12), dp(16), dp(12), dp(12))
            isFocusableInTouchMode = true
        }
        root.addView(label("筛选 · $folderName", 18f).apply {
            maxLines = 1
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(label("本目录 " + catalog.total + " 张 · 数量按单项统计，条件同时满足", 12f).apply {
            setTextColor(colors.muted)
            setPadding(0, dp(5), 0, dp(12))
        })
        val body = LinearLayout(host)
        body.addView(ScrollView(host).apply { addView(tabs) }, LayoutParams(0, -1, .34f))
        val options = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            addView(search, LayoutParams(-1, dp(46)))
            addView(list, LayoutParams(-1, 0, 1f))
        }
        body.addView(options, LayoutParams(0, -1, .66f).apply { marginStart = dp(6) })
        root.addView(body, LayoutParams(-1, 0, 1f))
        catalog.facets.forEach { facet ->
            val tab = action(facet.label) { selectFacet(facet) }.apply {
                textSize = 13f
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                minimumHeight = dp(52)
            }
            tabs.addView(tab, LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = filterOptions(s.toString().trim())
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
        root.addView(LinearLayout(host).apply {
            addView(action("取消") { cancel() }, LayoutParams(0, -1, 1f))
            addView(action("清空") { draft.clear(); selectFacet(current) },
                LayoutParams(0, -1, 1f).apply { marginStart = dp(6) })
            addView(applyButton, LayoutParams(0, -1, 1.5f).apply { marginStart = dp(6) })
        }, LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        setContentView(root)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            val screen = host.resources.configuration
            setLayout(dp(screen.screenWidthDp.coerceAtMost(560)),
                dp((screen.screenHeightDp * .78f).toInt().coerceAtMost(590)))
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        selectFacet(current)
    }

    private fun selectFacet(facet: AlbumFacet) {
        current = facet
        search.text.clear()
        search.visibility = if (facet.options.size > 15) View.VISIBLE else View.GONE
        filterOptions("")
        renderSelection()
        val selected = visible.indexOfFirst { it.id == draft[facet.key] }
        list.setSelection((selected - 1).coerceAtLeast(0))
    }

    private fun filterOptions(query: String) {
        visible = if (query.isEmpty()) current.options else current.options.filter {
            it.label.contains(query, ignoreCase = true) || (current.key == "month" && it.id.contains(query))
        }
        choices.notifyDataSetChanged()
        list.setSelection(0)
    }

    private fun renderSelection() {
        catalog.facets.forEachIndexed { i, facet ->
            val selected = facet.key in draft
            (tabs.getChildAt(i) as Button).apply {
                text = if (selected) "✓ " + facet.label else facet.label
                setTextColor(if (selected) colors.green else if (facet == current) colors.text else colors.muted)
                background = bg(if (facet == current) colors.selected else colors.panel)
                isSelected = facet == current
            }
        }
        applyButton.text = if (draft.isEmpty()) "全部照片" else "应用 · " + draft.size
        choices.notifyDataSetChanged()
    }
}
