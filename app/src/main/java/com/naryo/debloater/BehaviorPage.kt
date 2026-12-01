package com.naryo.debloater

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.*
import java.util.Calendar
import java.util.Date
import java.util.concurrent.Executors
import android.text.format.DateFormat

internal class BehaviorPage(private val activity: Activity,
    private val header: (String, () -> Unit) -> LinearLayout,
    private val fit: (Window, View) -> Unit, private val canRoot: Boolean) {
    private val db = BehaviorStore(activity)
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val dark = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val ink = if(dark) 0xFFE3F2E9.toInt() else 0xFF173229.toInt()
    private val muted = if(dark) 0xFFB1C4BA.toInt() else 0xFF50685B.toInt()
    private val accent = if(dark) 0xFF9FE0BC.toInt() else 0xFF24744D.toInt()
    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun text(value: String, size: Float = 14f) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(ink); setPadding(dp(12),dp(8),dp(12),dp(8))
    }
    private fun s(id: Int, vararg args: Any) = activity.getString(id, *args)

    fun show(name: String) {
        val dialog = Dialog(activity, if(dark) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        val layout = column().apply { setBackgroundColor(if(dark) 0xFF121B17.toInt() else 0xFFF2F6F3.toInt()) }
        layout.addView(header(s(R.string.behavior_title)) { dialog.dismiss() })
        val list = ListView(activity).apply { dividerHeight = dp(1) }
        val top = column()
        val appRow = LinearLayout(activity).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        appRow.addView(ImageView(activity).apply {
            setImageDrawable(runCatching { activity.packageManager.getApplicationIcon(name) }.getOrNull())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        val appLabel = runCatching { activity.packageManager.getApplicationLabel(activity.packageManager.getApplicationInfo(name, 0)).toString() }.getOrDefault(name)
        appRow.addView(text(appLabel + "\n" + name, 16f), LinearLayout.LayoutParams(0,-2,1f))
        top.addView(appRow)
        val status = text("").apply {
            background = GradientDrawable().apply {
                setColor(if(dark) 0xFF233D30.toInt() else 0xFFE1F1E8.toInt())
                cornerRadius = dp(16).toFloat()
            }
            minimumHeight = dp(64)
        }
        fun stateCode(): String = if(BehaviorMonitorService.running && name in BehaviorMonitorService.targets(activity))
            BehaviorMonitorService.preferences(activity).getString("state_$name","connecting").orEmpty() else "stopped"
        fun stateTitle(code: String): String = s(when(code) {
            "live" -> R.string.behavior_state_live
            "snapshot" -> R.string.behavior_state_snapshot
            "connecting" -> R.string.behavior_state_connecting
            "disconnected" -> R.string.behavior_state_disconnected
            "unsupported" -> R.string.behavior_state_unsupported
            "error" -> R.string.behavior_state_error
            "limited" -> R.string.behavior_state_limited
            else -> R.string.behavior_stopped
        })
        top.addView(status)
        top.addView(text(s(R.string.behavior_source_hint)).apply { setTextColor(muted) })
        top.addView(Button(activity).apply {
            text = s(R.string.behavior_source_details)
            setOnClickListener {
                AlertDialog.Builder(activity).setTitle(R.string.behavior_source_details)
                    .setMessage(s(R.string.behavior_limitations) + "\n\n" + stateTitle(stateCode()) + "\n" +
                        BehaviorMonitorService.preferences(activity).getString("detail_$name","").orEmpty().let { detail ->
                            when { detail == "root_snapshot" -> s(R.string.behavior_root_sampling)
                                detail.isNotBlank() -> (if(stateCode() == "snapshot") s(R.string.behavior_fallback_hint) + "\n" else "") + detail
                                else -> "" }
                        })
                    .setPositiveButton(R.string.close,null).show()
            }
        })
        val toggle = Button(activity)
        top.addView(toggle)
        val ranges = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item,
                listOf(s(R.string.behavior_session), s(R.string.behavior_today), s(R.string.behavior_week), s(R.string.behavior_month)))
            setSelection(1)
        }
        top.addView(ranges)
        val summary = text("", 18f)
        top.addView(summary)
        val chart = BehaviorChart(activity, accent, muted)
        top.addView(chart, LinearLayout.LayoutParams(-1,dp(140)))
        val categories = column()
        top.addView(categories)
        val clear = Button(activity).apply { text = s(R.string.behavior_clear) }
        top.addView(clear)
        val categoryExplanation = text("").apply { setTextColor(muted) }
        top.addView(categoryExplanation)
        val timelineTitle = text(s(R.string.behavior_timeline), 18f)
        top.addView(timelineTitle)
        list.addHeaderView(top, null, false)
        layout.addView(list, LinearLayout.LayoutParams(-1,0,1f))
        var all = emptyList<BehaviorEvent>()
        var visible = emptyList<BehaviorEvent>()
        var category: String? = null
        var limit = 30
        var generation = 0
        var closed = false
        var loading = false
        val adapter = object : BaseAdapter() {
            override fun getCount() = minOf(limit, visible.size)
            override fun getItem(position: Int) = visible[position]
            override fun getItemId(position: Int) = visible[position].id
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView as? TextView ?: text("")
                val e = getItem(position)
                view.text = BehaviorCategories.title(activity, BehaviorCategories.key(e.op)) + " · " +
                    DateFormat.getDateFormat(activity).format(Date(e.at)) + " " + DateFormat.getTimeFormat(activity).format(Date(e.at)) +
                    "\n" + s(if(e.denied) R.string.behavior_denied else if(!e.stateKnown) R.string.behavior_unknown_state else if(e.background) R.string.behavior_background else R.string.behavior_foreground) +
                    " · " + s(if(e.source == "live") R.string.behavior_source_live else R.string.behavior_source_snapshot) +
                    if(e.retained) " · " + s(R.string.behavior_retained) else ""
                return view
            }
        }
        list.adapter = adapter
        fun render() {
            visible = all.filter { category == null || BehaviorCategories.key(it.op) == category }
            summary.text = s(R.string.behavior_summary, visible.size, visible.count { it.stateKnown && it.background && !it.denied }, visible.count { it.denied })
            chart.update(visible, when(ranges.selectedItemPosition) { 2 -> 7; 3 -> 30; else -> 1 })
            chart.contentDescription = summary.text
            timelineTitle.text = s(if(visible.isEmpty()) R.string.behavior_empty else R.string.behavior_timeline)
            categoryExplanation.text = category?.let { BehaviorCategories.description(activity, it) }.orEmpty()
            adapter.notifyDataSetChanged()
        }
        fun read() {
            if(closed || loading) return
            if(activity.isDestroyed || activity.isFinishing) { dialog.dismiss(); return }
            loading = true
            val token = ++generation
            val range = ranges.selectedItemPosition
            val from = when(range) {
                0 -> BehaviorMonitorService.preferences(activity).getLong("started", System.currentTimeMillis())
                1 -> Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY,0); set(Calendar.MINUTE,0); set(Calendar.SECOND,0); set(Calendar.MILLISECOND,0) }.timeInMillis
                2 -> System.currentTimeMillis() - 7L*86400000
                else -> System.currentTimeMillis() - BehaviorStore.RETENTION
            }
            io.execute {
                val result = runCatching { db.events(name, from) to db.coverage(name, from) }
                main.post {
                    loading = false
                    if(closed || token != generation) return@post
                    if(range != ranges.selectedItemPosition) { read(); return@post }
                    result.onSuccess { (rows, samples) ->
                        all = rows
                        val enabled = BehaviorMonitorService.running && name in BehaviorMonitorService.targets(activity)
                        toggle.text = s(if(enabled) R.string.behavior_stop else R.string.behavior_start)
                        val prefs = BehaviorMonitorService.preferences(activity)
                        val code = stateCode()
                        val at = prefs.getLong("last_$name",0)
                        val last = if(at > 0) s(R.string.behavior_last_success,
                            DateFormat.getDateFormat(activity).format(Date(at)) + " " + DateFormat.getTimeFormat(activity).format(Date(at)))
                            else s(R.string.behavior_waiting_first)
                        val help = when(code) {
                            "disconnected" -> s(R.string.behavior_connect_help)
                            "unsupported" -> s(R.string.behavior_unsupported_help)
                            "error" -> s(R.string.behavior_failed_help)
                            else -> ""
                        }
                        status.text = stateTitle(code) + "\n" + last + if(help.isBlank()) "" else "\n" + help
                        status.contentDescription = status.text
                        categories.removeAllViews()
                        categories.addView(Button(activity).apply { text = s(R.string.behavior_all); setOnClickListener { category=null; limit=30; render() } })
                        rows.groupBy { BehaviorCategories.key(it.op) }.entries.sortedByDescending { it.value.size }.forEach { (key, entries) ->
                            categories.addView(Button(activity).apply {
                                text = BehaviorCategories.title(activity,key) + " · " + entries.size + "  ›"
                                setOnClickListener { category=key; limit=30; render() }
                            })
                        }
                        render()
                        if(rows.isEmpty() && code in setOf("live","snapshot","limited")) timelineTitle.text = s(R.string.behavior_empty_explanation)
                    }.onFailure { status.text = it.message }
                }
            }
        }
        toggle.setOnClickListener {
            val current = BehaviorMonitorService.targets(activity).toMutableSet()
            if(BehaviorMonitorService.running && name in current) {
                current.remove(name)
                BehaviorMonitorService.preferences(activity).edit().putStringSet("targets",current).apply()
                if(current.isEmpty()) activity.stopService(Intent(activity,BehaviorMonitorService::class.java))
                read()
            } else {
                if(current.size >= 8 && name !in current) { status.text = s(R.string.behavior_target_limit); return@setOnClickListener }
                val options = if(canRoot) arrayOf("Shizuku", "Root") else arrayOf("Shizuku")
                AlertDialog.Builder(activity).setTitle(R.string.behavior_choose_route)
                    .setItems(options) { _, which ->
                        val route = if(which == 1) "root" else "shizuku"
                        val prefs = BehaviorMonitorService.preferences(activity)
                        if(BehaviorMonitorService.running && prefs.getString("route", "shizuku") != route) {
                            status.text = s(R.string.behavior_route_locked)
                            return@setItems
                        }
                        if(!BehaviorMonitorService.running) current.clear()
                        current.add(name)
                        val edit = prefs.edit().putStringSet("targets", current).putString("route", route).putString("state_$name","connecting")
                        if(!BehaviorMonitorService.running) edit.putLong("started",System.currentTimeMillis())
                        edit.apply()
                        if(Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                            activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),1093)
                        runCatching { activity.startForegroundService(Intent(activity, BehaviorMonitorService::class.java)) }
                            .onFailure { status.text = it.message }
                        main.postDelayed({ read() },1500)
                    }.setNegativeButton(R.string.cancel,null).show()
            }
        }
        clear.setOnClickListener {
            AlertDialog.Builder(activity).setTitle(R.string.behavior_clear).setMessage(R.string.behavior_clear_confirm)
                .setPositiveButton(R.string.behavior_clear) { _, _ ->
                    io.execute { db.clear(name); main.post { read() } }
                }.setNegativeButton(R.string.cancel,null).show()
        }
        ranges.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { category=null; limit=30; read() }
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val e = visible.getOrNull(position - list.headerViewsCount) ?: return@setOnItemClickListener
            val body = column()
            body.addView(text(BehaviorCategories.description(activity, BehaviorCategories.key(e.op))))
            body.addView(text(s(if(e.kind == "active_start") R.string.behavior_active_start else R.string.behavior_access_attempt)))
            val detail = text(
                e.op + "\n" + name + "\n" +
                DateFormat.getDateFormat(activity).format(Date(e.at)) + " " + DateFormat.getTimeFormat(activity).format(Date(e.at)) + "\n" +
                s(if(e.source == "live") R.string.behavior_source_live else R.string.behavior_source_snapshot) + "\n" +
                s(if(e.denied) R.string.behavior_denied else if(!e.stateKnown) R.string.behavior_unknown_state else if(e.background) R.string.behavior_background else R.string.behavior_foreground)
            ).apply { visibility = View.GONE; setTextIsSelectable(true) }
            body.addView(Button(activity).apply {
                text = s(R.string.behavior_technical_details)
                setOnClickListener {
                    detail.visibility = if(detail.visibility == View.GONE) View.VISIBLE else View.GONE
                    text = s(if(detail.visibility == View.GONE) R.string.behavior_technical_details else R.string.behavior_hide_details)
                }
            })
            body.addView(detail)
            AlertDialog.Builder(activity).setTitle(BehaviorCategories.title(activity,BehaviorCategories.key(e.op)))
                .setView(ScrollView(activity).apply { addView(body) }).setPositiveButton(R.string.close,null).show()
        }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) = Unit
            override fun onScroll(view: AbsListView?, first: Int, count: Int, total: Int) {
                if(total > 0 && first+count >= total-4 && limit < visible.size) { limit += 30; adapter.notifyDataSetChanged() }
            }
        })
        val refresh = object : Runnable { override fun run() { read(); main.postDelayed(this,5000) } }
        dialog.setOnDismissListener {
            closed = true
            main.removeCallbacksAndMessages(null)
            io.execute { db.close() }
            io.shutdown()
        }
        dialog.setContentView(layout)
        dialog.show()
        dialog.window?.let { it.setLayout(-1,-1); fit(it,layout) }
        main.post(refresh)
    }
}

/** Buckets are counts of retained observations, never interpolated into unseen activity. */
internal class BehaviorChart(context: android.content.Context, private val accent: Int, private val muted: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var bars = IntArray(24)
    fun update(events: List<BehaviorEvent>, days: Int) {
        bars = IntArray(if(days == 1) 24 else days)
        val now = System.currentTimeMillis()
        if(days == 1) {
            for(e in events) { val c=Calendar.getInstance().apply { timeInMillis=e.at }; bars[c.get(Calendar.HOUR_OF_DAY)]++ }
        } else {
            for(e in events) { val i=((now-e.at)/86400000).toInt(); if(i in bars.indices) bars[bars.lastIndex-i]++ }
        }
        invalidate()
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad=16f*resources.displayMetrics.density
        val base=height-pad*2
        val max=bars.maxOrNull()?.coerceAtLeast(1) ?: 1
        paint.color=muted; paint.strokeWidth=resources.displayMetrics.density
        canvas.drawLine(pad,base,width-pad,base,paint)
        val step=(width-pad*2)/bars.size
        paint.color=accent
        bars.forEachIndexed { i,n -> if(n>0) canvas.drawRoundRect(pad+i*step+step*.15f,base-(base-pad)*n/max,pad+(i+1)*step-step*.15f,base,3f,3f,paint) }
        paint.color=muted; paint.textSize=11f*resources.displayMetrics.scaledDensity
        canvas.drawText(context.getString(R.string.behavior_chart_note),pad,height-pad/2,paint)
    }
}
