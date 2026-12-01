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
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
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
    private val page = color(0xFFF2F6F3.toInt(), 0xFF121B17.toInt())
    private val card = color(Color.WHITE, 0xFF1D2A24.toInt())
    private val chip = color(0xFFE8F2EC.toInt(), 0xFF2B4237.toInt())
    private val ink = color(0xFF173229.toInt(), 0xFFE3F2E9.toInt())
    private val muted = color(0xFF61756A.toInt(), 0xFFB1C4BA.toInt())
    private val accent = color(0xFF175C47.toInt(), 0xFFA5DDBF.toInt())
    private val line = color(0xFFE4EAE6.toInt(), 0xFF334139.toInt())
    private val danger = color(0xFFB34A42.toInt(), 0xFFFF9B91.toInt())
    private fun color(light: Int, night: Int) = if(dark) night else light
    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun s(id: Int, vararg args: Any) = activity.getString(id, *args)
    private fun rounded(fill: Int, radius: Int = 18) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat()
    }
    private fun text(value: String, size: Float = 14f, color: Int = ink, bold: Boolean = false) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(color); if(bold) setTypeface(null, android.graphics.Typeface.BOLD)
        setPadding(dp(12),dp(7),dp(12),dp(7))
    }
    private fun cardLayout(padding: Int = 14) = column().apply {
        setPadding(dp(padding),dp(padding),dp(padding),dp(padding)); background = rounded(card)
    }
    private fun sectionTitle(value: String) = text(value, 17f, ink, true).apply {
        setPadding(dp(2),dp(20),dp(2),dp(8))
    }
    private fun pill(value: String, selected: Boolean = false, onClick: () -> Unit) = TextView(activity).apply {
        text = value; textSize = 13f; gravity = Gravity.CENTER; isClickable = true; isFocusable = true
        setPadding(dp(14),dp(9),dp(14),dp(9))
        setTextColor(if(selected) color(Color.WHITE, 0xFF10291E.toInt()) else ink)
        background = RippleDrawable(ColorStateList.valueOf(0x24000000.toInt()), rounded(if(selected) accent else chip, 22), null)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(8) }
    }
    private fun cardButton(value: String, primary: Boolean = false) = Button(activity).apply {
        text = value; isAllCaps = false; minHeight = dp(46); gravity = Gravity.CENTER
        setPadding(dp(14),dp(5),dp(14),dp(5))
        setTextColor(if(primary) color(Color.WHITE,0xFF10291E.toInt()) else ink)
        background = RippleDrawable(ColorStateList.valueOf(0x24000000.toInt()), rounded(if(primary) accent else chip, 14), null)
    }

    fun show(name: String) {
        val dialog = Dialog(activity, if(dark) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        val layout = column().apply { setBackgroundColor(page) }
        layout.addView(header(s(R.string.behavior_title)) { dialog.dismiss() })
        val list = ListView(activity).apply {
            dividerHeight = 0; divider = null; setBackgroundColor(page); cacheColorHint = page
            clipToPadding = false; setPadding(dp(16),dp(4),dp(16),dp(20))
        }
        val top = column()
        fun gap(height: Int = 8) { top.addView(View(activity), LinearLayout.LayoutParams(1,dp(height))) }

        val identity = cardLayout(14).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        identity.addView(ImageView(activity).apply {
            setImageDrawable(runCatching { activity.packageManager.getApplicationIcon(name) }.getOrNull())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(52),dp(52)))
        val appLabel = runCatching { activity.packageManager.getApplicationLabel(activity.packageManager.getApplicationInfo(name,0)).toString() }.getOrDefault(name)
        val appTexts = column().apply { setPadding(dp(13),0,0,0) }
        appTexts.addView(text(appLabel,18f,ink,true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        appTexts.addView(text(name,12f,muted).apply { maxLines=1; ellipsize=android.text.TextUtils.TruncateAt.MIDDLE; setTextIsSelectable(true) })
        identity.addView(appTexts, LinearLayout.LayoutParams(0,-2,1f))
        top.addView(identity)
        gap()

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

        val statusCard = cardLayout(14)
        val statusLine = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val statusDot = View(activity).apply { background = rounded(accent, 20) }
        statusLine.addView(statusDot, LinearLayout.LayoutParams(dp(10),dp(10)).apply { marginEnd = dp(9) })
        val status = text("",15f,ink,true).apply { setPadding(0,dp(2),0,dp(2)) }
        statusLine.addView(status, LinearLayout.LayoutParams(0,-2,1f))
        statusCard.addView(statusLine)
        val statusHelp = text("",12f,muted).apply { setPadding(dp(19),dp(4),dp(4),0) }
        statusCard.addView(statusHelp)
        top.addView(statusCard)
        val actions = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        val toggle = cardButton("")
        val sourceButton = TextView(activity).apply {
            text = s(R.string.behavior_source_details); textSize = 13f; gravity = Gravity.CENTER
            setTextColor(accent); setPadding(dp(12),dp(12),dp(4),dp(12)); isClickable = true; isFocusable = true
        }
        actions.addView(toggle, LinearLayout.LayoutParams(0,dp(48),1f).apply { marginEnd=dp(7) })
        actions.addView(sourceButton, LinearLayout.LayoutParams(-2,dp(48)))
        statusCard.addView(actions, LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12) })
        sourceButton.setOnClickListener {
            AlertDialog.Builder(activity).setTitle(R.string.behavior_source_details)
                .setMessage(s(R.string.behavior_limitations) + "\n\n" + stateTitle(stateCode()) + "\n" +
                    BehaviorMonitorService.preferences(activity).getString("detail_$name","").orEmpty().let { detail ->
                        when { detail == "root_snapshot" -> s(R.string.behavior_root_sampling)
                            detail.isNotBlank() -> (if(stateCode() == "snapshot") s(R.string.behavior_fallback_hint) + "\n" else "") + detail
                            else -> "" }
                    })
                .setPositiveButton(R.string.close,null).show()
        }
        gap(18)

        val ranges = LinearLayout(activity).apply { orientation=LinearLayout.HORIZONTAL }
        val rangeNames = listOf(s(R.string.behavior_session),s(R.string.behavior_today),s(R.string.behavior_week),s(R.string.behavior_month))
        val rangeButtons = mutableListOf<TextView>()
        top.addView(ranges)
        gap(8)

        val metrics = LinearLayout(activity).apply { orientation=LinearLayout.HORIZONTAL }
        fun metric(title: Int, value: String): LinearLayout = column().apply {
            setPadding(dp(12),dp(11),dp(8),dp(10)); background=rounded(card)
            addView(text(value,22f,accent,true).apply { setPadding(0,0,0,dp(2)) })
            addView(text(s(title),11f,muted).apply { setPadding(0,0,0,0); maxLines=1 })
        }
        val totalValue=text("0",22f,accent,true).apply { setPadding(0,0,0,dp(2)) }
        val backgroundValue=text("0",22f,ink,true).apply { setPadding(0,0,0,dp(2)) }
        val deniedValue=text("0",22f,danger,true).apply { setPadding(0,0,0,dp(2)) }
        fun metricCard(title: Int, value: TextView) = column().apply {
            setPadding(dp(12),dp(11),dp(8),dp(10)); background=rounded(card)
            addView(value); addView(text(s(title),11f,muted).apply { setPadding(0,0,0,0); maxLines=1 })
        }
        listOf(metricCard(R.string.behavior_metric_events,totalValue),metricCard(R.string.behavior_metric_background,backgroundValue),metricCard(R.string.behavior_metric_denied,deniedValue)).forEachIndexed { i, view ->
            metrics.addView(view,LinearLayout.LayoutParams(0,-2,1f).apply { if(i>0) marginStart=dp(8) })
        }
        top.addView(metrics)
        gap()

        val chartCard=cardLayout(14)
        chartCard.addView(text(s(R.string.behavior_activity_trend),14f,ink,true).apply { setPadding(0,0,0,dp(6)) })
        val chart=BehaviorChart(activity,accent,muted)
        chartCard.addView(chart,LinearLayout.LayoutParams(-1,dp(104)))
        top.addView(chartCard)
        gap(18)

        val categoryHeading=LinearLayout(activity).apply { gravity=Gravity.CENTER_VERTICAL }
        categoryHeading.addView(text(s(R.string.behavior_categories),17f,ink,true).apply { setPadding(dp(2),0,0,dp(8)) },LinearLayout.LayoutParams(0,-2,1f))
        top.addView(categoryHeading)
        val categories=LinearLayout(activity).apply { orientation=LinearLayout.HORIZONTAL }
        val categoryScroll=HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled=false; addView(categories) }
        top.addView(categoryScroll)
        gap(18)

        val timelineHeader=LinearLayout(activity).apply { gravity=Gravity.CENTER_VERTICAL }
        val timelineTitle=text(s(R.string.behavior_timeline),17f,ink,true).apply { setPadding(dp(2),0,0,dp(8)) }
        timelineHeader.addView(timelineTitle,LinearLayout.LayoutParams(0,-2,1f))
        val clear=TextView(activity).apply {
            text=s(R.string.behavior_clear); textSize=12f; setTextColor(danger); setPadding(dp(8),dp(8),dp(2),dp(8)); isClickable=true; isFocusable=true
        }
        timelineHeader.addView(clear)
        top.addView(timelineHeader)
        val summaryHint=text("",12f,muted).apply { setPadding(dp(2),0,dp(2),dp(10)) }
        top.addView(summaryHint)
        list.addHeaderView(top,null,false)
        top.setPadding(0,0,0,dp(8))
        val listFooter=text(s(R.string.behavior_load_more),13f,accent,true).apply {
            gravity=Gravity.CENTER; setPadding(dp(8),dp(14),dp(8),dp(14)); visibility=View.GONE; isClickable=true; isFocusable=true
        }
        list.addFooterView(listFooter,null,false)
        layout.addView(list,LinearLayout.LayoutParams(-1,0,1f))

        var all=emptyList<BehaviorEvent>()
        var visible=emptyList<BehaviorEvent>()
        var category:String?=null
        var limit=30
        var generation=0
        var closed=false
        var loading=false
        val adapter=object:BaseAdapter(){
            override fun getCount()=minOf(limit,visible.size)
            override fun getItem(position:Int)=visible[position]
            override fun getItemId(position:Int)=visible[position].id
            override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
                val e=getItem(position)
                val row=(convertView as? LinearLayout) ?: LinearLayout(activity).apply {
                    gravity=Gravity.CENTER_VERTICAL; setPadding(dp(12),dp(12),dp(12),dp(12)); background=rounded(card,16)
                    val marker=column().apply { gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL }
                    addView(marker,LinearLayout.LayoutParams(dp(18),-1).apply { marginEnd=dp(8) })
                    val body=column()
                    addView(body,LinearLayout.LayoutParams(0,-2,1f))
                    tag=Pair(marker,body)
                }
                val (marker,body)=row.tag as Pair<LinearLayout,LinearLayout>
                marker.removeAllViews(); body.removeAllViews()
                val opColor=if(e.denied) danger else accent
                marker.addView(View(activity).apply { background=rounded(opColor,12) },LinearLayout.LayoutParams(dp(10),dp(10)).apply { topMargin=dp(5) })
                marker.addView(View(activity).apply { setBackgroundColor(line) },LinearLayout.LayoutParams(dp(1),dp(44)).apply { topMargin=dp(5) })
                val title=LinearLayout(activity).apply { gravity=Gravity.CENTER_VERTICAL }
                title.addView(text(BehaviorCategories.title(activity,BehaviorCategories.key(e.op)),15f,ink,true).apply { setPadding(0,0,dp(6),dp(3)) },LinearLayout.LayoutParams(0,-2,1f))
                val time=DateFormat.getTimeFormat(activity).format(Date(e.at))
                title.addView(text(time,12f,muted).apply { setPadding(0,0,0,dp(3)) })
                body.addView(title)
                val date=DateFormat.getDateFormat(activity).format(Date(e.at))
                val state=s(if(e.denied) R.string.behavior_denied else if(!e.stateKnown) R.string.behavior_unknown_state else if(e.background) R.string.behavior_background else R.string.behavior_foreground)
                body.addView(text("$date  ·  $state",12f,muted).apply { setPadding(0,0,0,dp(5)) })
                val tags=LinearLayout(activity).apply { orientation=LinearLayout.HORIZONTAL }
                tags.addView(tag(s(if(e.source=="live") R.string.behavior_source_live else R.string.behavior_source_snapshot),if(e.source=="live") accent else muted))
                if(e.retained) tags.addView(tag(s(R.string.behavior_retained),muted))
                body.addView(tags)
                row.layoutParams=AbsListView.LayoutParams(-1,-2)
                row.contentDescription="${BehaviorCategories.title(activity,BehaviorCategories.key(e.op))}, $date $time, $state"
                return row
            }
        }
        fun render() {
            visible=all.filter { category==null || BehaviorCategories.key(it.op)==category }
            val backgroundCount=visible.count { it.stateKnown && it.background && !it.denied }
            val deniedCount=visible.count { it.denied }
            totalValue.text=visible.size.toString(); backgroundValue.text=backgroundCount.toString(); deniedValue.text=deniedCount.toString()
            chart.update(visible,when(ranges.tag as? Int ?: 1){2->7;3->30;else->1})
            chart.contentDescription=s(R.string.behavior_summary,visible.size,backgroundCount,deniedCount)
            timelineTitle.text=s(if(visible.isEmpty()) R.string.behavior_empty else R.string.behavior_timeline)
            summaryHint.text=s(if(visible.isEmpty()) R.string.behavior_empty_explanation else R.string.behavior_summary,visible.size,backgroundCount,deniedCount)
            adapter.notifyDataSetChanged()
            listFooter.visibility=if(limit<visible.size) View.VISIBLE else View.GONE
            categories.removeAllViews()
            fun addCategory(key:String?,label:String,count:Int) {
                categories.addView(pill(if(key==null) label else "$label · $count",category==key) {
                    category=key; limit=30; render()
                })
            }
            addCategory(null,s(R.string.behavior_all),all.size)
            all.groupBy { BehaviorCategories.key(it.op) }.entries.sortedByDescending { it.value.size }.forEach { (key,entries) ->
                addCategory(key,BehaviorCategories.title(activity,key),entries.size)
            }
            rangeButtons.forEachIndexed { index,button ->
                val selected=(ranges.tag as? Int ?: 1)==index
                button.setTextColor(if(selected) color(Color.WHITE,0xFF10291E.toInt()) else ink)
                button.background=rounded(if(selected) accent else chip,20)
            }
        }
        list.adapter=adapter
        listFooter.setOnClickListener { limit+=30; adapter.notifyDataSetChanged(); listFooter.visibility=if(limit<visible.size) View.VISIBLE else View.GONE }

        fun read() {
            if(closed||loading)return
            if(activity.isDestroyed||activity.isFinishing){dialog.dismiss();return}
            loading=true
            val token=++generation
            val range=ranges.tag as? Int ?: 1
            val from=when(range){
                0->BehaviorMonitorService.preferences(activity).getLong("started",System.currentTimeMillis())
                1->Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY,0);set(Calendar.MINUTE,0);set(Calendar.SECOND,0);set(Calendar.MILLISECOND,0) }.timeInMillis
                2->System.currentTimeMillis()-7L*86400000
                else->System.currentTimeMillis()-BehaviorStore.RETENTION
            }
            io.execute {
                val result=runCatching { db.events(name,from) to db.coverage(name,from) }
                main.post {
                    loading=false
                    if(closed||token!=generation)return@post
                    if(range!=(ranges.tag as? Int ?: 1)){read();return@post}
                    result.onSuccess { (rows,samples)->
                        all=rows
                        val enabled=BehaviorMonitorService.running&&name in BehaviorMonitorService.targets(activity)
                        toggle.text=s(if(enabled) R.string.behavior_stop else R.string.behavior_start)
                        toggle.background=RippleDrawable(ColorStateList.valueOf(0x24000000.toInt()),rounded(if(enabled) chip else accent,14),null)
                        toggle.setTextColor(if(enabled) ink else color(Color.WHITE,0xFF10291E.toInt()))
                        toggle.contentDescription=toggle.text
                        val prefs=BehaviorMonitorService.preferences(activity)
                        val code=stateCode()
                        val at=prefs.getLong("last_$name",0)
                        val last=if(at>0)s(R.string.behavior_last_success,DateFormat.getTimeFormat(activity).format(Date(at))) else s(R.string.behavior_waiting_first)
                        val help=when(code){
                            "disconnected"->s(R.string.behavior_connect_help)
                            "unsupported"->s(R.string.behavior_unsupported_help)
                            "error"->s(R.string.behavior_failed_help)
                            else->if(!enabled)s(R.string.behavior_no_coverage) else ""
                        }
                        status.text=stateTitle(code)
                        statusHelp.text=listOf(last,help).filter { it.isNotBlank() }.joinToString("\n")
                        statusDot.background=rounded(when(code){"disconnected","error","unsupported"->danger;"stopped"->muted;else->accent},20)
                        render()
                        if(rows.isEmpty()&&code in setOf("live","snapshot","limited")) summaryHint.text=s(R.string.behavior_empty_explanation)
                    }.onFailure { status.text=it.message ?: s(R.string.behavior_failed_help) }
                }
            }
        }
        rangeNames.forEachIndexed { index,label -> ranges.addView(pill(label,index==1) {
            ranges.tag=index; category=null; limit=30; render(); read()
        }.also { rangeButtons.add(it) }) }
        ranges.tag=1
        toggle.setOnClickListener {
            val current=BehaviorMonitorService.targets(activity).toMutableSet()
            if(BehaviorMonitorService.running&&name in current){
                current.remove(name)
                BehaviorMonitorService.preferences(activity).edit().putStringSet("targets",current).apply()
                if(current.isEmpty())activity.stopService(Intent(activity,BehaviorMonitorService::class.java))
                read()
            } else {
                if(current.size>=8&&name !in current){statusHelp.text=s(R.string.behavior_target_limit);return@setOnClickListener}
                val options=if(canRoot)arrayOf("Shizuku","Root") else arrayOf("Shizuku")
                AlertDialog.Builder(activity).setTitle(R.string.behavior_choose_route).setItems(options){_,which->
                    val route=if(which==1)"root" else "shizuku"
                    val prefs=BehaviorMonitorService.preferences(activity)
                    if(BehaviorMonitorService.running&&prefs.getString("route","shizuku")!=route){statusHelp.text=s(R.string.behavior_route_locked);return@setItems}
                    if(!BehaviorMonitorService.running)current.clear()
                    current.add(name)
                    val edit=prefs.edit().putStringSet("targets",current).putString("route",route).putString("state_$name","connecting")
                    if(!BehaviorMonitorService.running)edit.putLong("started",System.currentTimeMillis())
                    edit.apply()
                    if(Build.VERSION.SDK_INT>=33&&activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                        activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),1093)
                    runCatching { activity.startForegroundService(Intent(activity,BehaviorMonitorService::class.java)) }.onFailure { statusHelp.text=it.message }
                    main.postDelayed({read()},1500)
                }.setNegativeButton(R.string.cancel,null).show()
            }
        }
        clear.setOnClickListener {
            AlertDialog.Builder(activity).setTitle(R.string.behavior_clear).setMessage(R.string.behavior_clear_confirm)
                .setPositiveButton(R.string.behavior_clear){_,_->io.execute{db.clear(name);main.post{read()}}}
                .setNegativeButton(R.string.cancel,null).show()
        }
        list.setOnItemClickListener { _,_,position,_ ->
            val e=visible.getOrNull(position-list.headerViewsCount)?:return@setOnItemClickListener
            val body=column().apply { setPadding(dp(8),dp(4),dp(8),dp(4)) }
            body.addView(text(BehaviorCategories.description(activity,BehaviorCategories.key(e.op)),14f,muted))
            body.addView(text(s(if(e.kind=="active_start")R.string.behavior_active_start else R.string.behavior_access_attempt)))
            val detail=text(e.op+"\n"+name+"\n"+DateFormat.getDateFormat(activity).format(Date(e.at))+" "+DateFormat.getTimeFormat(activity).format(Date(e.at))+"\n"+
                s(if(e.source=="live")R.string.behavior_source_live else R.string.behavior_source_snapshot)+"\n"+
                s(if(e.denied)R.string.behavior_denied else if(!e.stateKnown)R.string.behavior_unknown_state else if(e.background)R.string.behavior_background else R.string.behavior_foreground))
                .apply { visibility=View.GONE;setTextIsSelectable(true) }
            body.addView(cardButton(s(R.string.behavior_technical_details)).apply { setOnClickListener {
                detail.visibility=if(detail.visibility==View.GONE)View.VISIBLE else View.GONE
                text=s(if(detail.visibility==View.GONE)R.string.behavior_technical_details else R.string.behavior_hide_details)
            } })
            body.addView(detail)
            AlertDialog.Builder(activity).setTitle(BehaviorCategories.title(activity,BehaviorCategories.key(e.op)))
                .setView(ScrollView(activity).apply { addView(body) }).setPositiveButton(R.string.close,null).show()
        }
        val refresh=object:Runnable{override fun run(){read();main.postDelayed(this,5000)}}
        dialog.setOnDismissListener {
            closed=true;main.removeCallbacksAndMessages(null);io.execute{db.close()};io.shutdown()
        }
        dialog.setContentView(layout)
        dialog.show()
        dialog.window?.let { it.setLayout(-1,-1);fit(it,layout) }
        main.post(refresh)
    }

    private fun tag(value:String, tint:Int)=TextView(activity).apply {
        text=value;textSize=11f;setTextColor(tint);setPadding(dp(8),dp(4),dp(8),dp(4));background=rounded(color(0xFFF0F5F1.toInt(),0xFF25352C.toInt()),10)
        layoutParams=LinearLayout.LayoutParams(-2,-2).apply { marginEnd=dp(6) }
    }
}

/** Buckets are counts of retained observations, never interpolated into unseen activity. */
internal class BehaviorChart(context: android.content.Context, private val accent: Int, private val muted: Int) : View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private var bars=IntArray(24)
    fun update(events:List<BehaviorEvent>,days:Int){
        bars=IntArray(if(days==1)24 else days)
        val now=System.currentTimeMillis()
        if(days==1)for(e in events){val c=Calendar.getInstance().apply{timeInMillis=e.at};bars[c.get(Calendar.HOUR_OF_DAY)]++}
        else for(e in events){val i=((now-e.at)/86400000).toInt();if(i in bars.indices)bars[bars.lastIndex-i]++}
        invalidate()
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val density=resources.displayMetrics.density
        val pad=8f*density
        val base=height-pad*2
        val max=bars.maxOrNull()?.coerceAtLeast(1)?:1
        paint.color=muted;paint.strokeWidth=density;paint.alpha=90
        canvas.drawLine(pad,base,width-pad,base,paint)
        val step=(width-pad*2)/bars.size
        paint.color=accent;paint.alpha=255
        bars.forEachIndexed{i,n->if(n>0){
            val barHeight=((base-pad)*n/max).coerceAtLeast(4f*density)
            canvas.drawRoundRect(pad+i*step+step*.16f,base-barHeight,pad+(i+1)*step-step*.16f,base,4f*density,4f*density,paint)
        }}
        paint.color=muted;paint.alpha=255;paint.textSize=10f*resources.displayMetrics.scaledDensity
        canvas.drawText(context.getString(R.string.behavior_chart_note),pad,height-pad/2,paint)
    }
}
