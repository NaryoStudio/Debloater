package com.naryo.debloater

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.os.Build
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import java.util.Date
import android.content.ComponentName
import android.content.Context
import android.widget.FrameLayout
import android.widget.ImageButton
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.graphics.Typeface
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ColorDrawable
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.AbsListView
import android.widget.Spinner
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.view.View
import android.view.ViewGroup
import android.text.TextWatcher
import android.text.Editable
import android.view.KeyEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val iconWorker = Executors.newSingleThreadExecutor()
    private val icons = LruCache<String, Bitmap>(64)
    private val loadingIcons = mutableSetOf<String>()
    private val missingIcons = mutableSetOf<String>()
    private var matches = emptyList<AppRow>()
    private val pageSize = 30
    private lateinit var status: TextView
    private lateinit var authorizeButton: Button
    private data class AppRow(val name: String, val title: String, val kind: String, val state: String)
    private lateinit var results: ListView
    private lateinit var query: EditText
    private lateinit var scope: Spinner
    private lateinit var summary: TextView
    private var inventory: List<AppRow>? = null
    private var pendingRefresh = false
    private var inventoryUser: Int? = null
    private var loadingInventory = false
    private val scopes get() = listOf(getString(R.string.installed), getString(R.string.system_apps), getString(R.string.user_apps), getString(R.string.disabled), getString(R.string.uninstalled))
    private var service: IPackageService? = null
    private var binding = false
    private var connectionReady = false
    private var shellTranscript = ""
    private val shellHistory = mutableListOf<String>()
    private var shellBusy = false
    private var rootBusy = false
    private var rootAuthorized = false
    private var rootMode: String? = null
    private var rootDiagnostics = ""
    private var checkingRoot = false
    private var rootCheckedAt = 0L
    private val rootWorker = Executors.newSingleThreadExecutor()
    private lateinit var rootStatus: TextView
    private var packageBusy = false
    private var checkingUpdate = false
    private val updateWorker = Executors.newSingleThreadExecutor()
    private var detailRefresh: (() -> Unit)? = null
    private var pendingLogExport: String? = null
    private val loggedOperations = setOf("shell", "freeze", "unfreeze", "disable", "enable",
        "uninstall", "restore", "force-stop", "background-restrict", "background-reset", "system-logs", "app-logs", "exit-history")
    private var terminalRefresh: (() -> Unit)? = null
    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(this, PackageService::class.java))
            .tag(UserServiceIdentity.management(android.os.Process.myUserHandle().hashCode()))
            .processNameSuffix("package_service").daemon(false).version(UserServiceIdentity.VERSION)
    }
    private val managementRetry = ServiceRetryPolicy()
    private var managementReconnectScheduled = false
    private val retryManagement: Runnable = Runnable {
        managementReconnectScheduled = false
        if(!isDestroyed && !isFinishing) connect()
    }
    private val managementTimeout: Runnable = Runnable {
        if(binding && service == null && !isDestroyed && !isFinishing) {
            binding = false
            runCatching { Shizuku.unbindUserService(args, connection, false) }
            scheduleManagementReconnect()
        }
    }
    private fun scheduleManagementReconnect() {
        if(isDestroyed || isFinishing || managementReconnectScheduled) return
        val delay = managementRetry.nextDelay(android.os.SystemClock.elapsedRealtime())
        if(delay == null) {
            status.text = getString(R.string.connection_failed)
            status.setOnClickListener { connect(requestPermission = true) }
        } else {
            status.text = getString(R.string.connecting)
            managementReconnectScheduled = true
            refreshHandler.postDelayed(retryManagement,delay)
        }
    }
    private val refreshHandler = Handler(Looper.getMainLooper())
    private var inventoryReadAt = 0L
    private var inventoryDirty = false
    private val refreshInventory = Runnable {
        if (connectionReady && service != null && inventoryDirty) loadInventory()
    }
    private val packageChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val name = intent.data?.schemeSpecificPart ?: return
            icons.remove(name)
            missingIcons.remove(name)
            inventoryDirty = true
            getSharedPreferences("inventory", MODE_PRIVATE).edit().putLong("invalidated", System.currentTimeMillis()).apply()
            refreshHandler.removeCallbacks(refreshInventory)
            refreshHandler.postDelayed(refreshInventory, 500)
        }
    }

    private val received = Shizuku.OnBinderReceivedListener { managementRetry.reset(); connect() }
    private val dead = Shizuku.OnBinderDeadListener {
        refreshHandler.removeCallbacks(managementTimeout)
        refreshHandler.removeCallbacks(retryManagement)
        managementReconnectScheduled = false
        service = null
        invalidateDelegatedRoot()
        invalidateInventory()
        binding = false
        authorizeButton.visibility = View.GONE
        status.text = getString(R.string.disconnected)
    }
    private val permission = Shizuku.OnRequestPermissionResultListener { request, grant ->
        if (request == 1001) {
            if (grant == PackageManager.PERMISSION_GRANTED) connect()
            else connectionHelp(getString(R.string.unauthorized), getString(R.string.authorization_denied), true)
        }
    }
    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if(isDestroyed || isFinishing) return
            refreshHandler.removeCallbacks(managementTimeout)
            refreshHandler.removeCallbacks(retryManagement)
            managementReconnectScheduled = false
            managementRetry.connected(android.os.SystemClock.elapsedRealtime())
            service = IPackageService.Stub.asInterface(binder)
            binding = false
            authorizeButton.visibility = View.GONE
            status.text = getString(R.string.connected)
            if (!rootAuthorized) checkRoot()
            run("user") { info ->
                if (inventoryUser != info.getInt("user", -1)) {
                    inventory = null
                    matches = emptyList()
                    appAdapter.rows = emptyList()
                    appAdapter.notifyDataSetChanged()
                    loadInventory()
                } else refreshStaleInventory()
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
            invalidateDelegatedRoot()
            invalidateInventory()
            binding = false
            refreshHandler.removeCallbacks(managementTimeout)
            if(!isDestroyed && !isFinishing) scheduleManagementReconnect()
        }
    }

    private val nightMode: Boolean
        get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

    private fun adaptive(light: Int, dark: Int): Int = if (nightMode) dark else light

    override fun attachBaseContext(base: Context) {
        val preference = base.getSharedPreferences("settings", MODE_PRIVATE)
        val systemLanguage = base.resources.configuration.locales[0].language
        val selected = preference.getString("language", "system")
        val locale = when (selected) {
            "zh" -> Locale.SIMPLIFIED_CHINESE
            "en" -> Locale.ENGLISH
            else -> if (systemLanguage == "zh") Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH
        }
        val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(if (nightMode) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        val savedCommands = historyEntries()
        for (index in savedCommands.length() - 1 downTo 0) {
            val entry = savedCommands.optJSONObject(index) ?: continue
            if (entry.optString("operation") == "shell") {
                entry.optString("command").takeIf { it.isNotBlank() }?.let { shellHistory.add(it) }
            }
        }
        val root = column().apply {
            setBackgroundColor(adaptive(0xFFF2F6F3.toInt(), 0xFF121B17.toInt()))
        }
        root.addView(appHeader(getString(R.string.app_management), R.drawable.ic_menu,
            getString(R.string.open_menu), showAppIcon = true) { openDrawer() })
        status = label("", 14f).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val connectionRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            background = surface(adaptive(Color.WHITE, 0xFF1D2A24.toInt()))
            setPadding(dp(12), 0, dp(4), 0)
        }
        root.addView(connectionRow, LinearLayout.LayoutParams(MATCH_PARENT, -2).apply {
            topMargin = dp(8)
        })
        connectionRow.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        authorizeButton = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            visibility = View.GONE
            text = getString(R.string.connect)
            isAllCaps = false
            minimumHeight = dp(48)
            setTextColor(adaptive(0xFF175C47.toInt(), 0xFFA5DDBF.toInt()))
            setOnClickListener { connect(requestPermission = true) }
        }
        connectionRow.addView(authorizeButton)
        rootStatus = label(getString(R.string.root_checking), 13f).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dp(140)
            minimumHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            isFocusable = true
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            contentDescription = getString(R.string.root_checking) + ", " + getString(R.string.root_check_action)
            tooltipText = getString(R.string.root_check_action)
            setOnClickListener { showRootDiagnostics() }
        }
        connectionRow.addView(rootStatus)

        query = EditText(this).apply {
            hint = getString(R.string.search_hint)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setText(savedInstanceState?.getString("searchQuery").orEmpty())
        }
        root.addView(query)
        scope = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, scopes)
            minimumHeight = dp(48)
            contentDescription = getString(R.string.app_filter)
            setSelection(savedInstanceState?.getInt("scope")?.coerceIn(scopes.indices) ?: 0)
        }
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        controls.addView(scope, LinearLayout.LayoutParams(0, -2, 1f))
        fun control(text: String, press: () -> Unit) {
            controls.addView(Button(this).apply {
                this.text = text
                isAllCaps = false
                setOnClickListener { press() }
            })
        }
        control(getString(R.string.refresh)) { loadInventory() }
        root.addView(controls)
        summary = label(getString(R.string.connect_to_load), 14f)
        summary.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        results = ListView(this).apply {
            adapter = appAdapter
            setOnScrollListener(object : AbsListView.OnScrollListener {
                private var appendPending = false

                override fun onScrollStateChanged(view: AbsListView?, state: Int) = Unit

                override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                    if (appendPending || visible == 0 || total >= matches.size || first + visible < total - 5) return
                    val currentMatches = matches
                    appendPending = true
                    post {
                        appendPending = false
                        if (isDestroyed || matches !== currentMatches) return@post
                        if (lastVisiblePosition >= appAdapter.count - 6 && appAdapter.count < matches.size) {
                            showAppPage(appAdapter.count + pageSize)
                        }
                    }
                }
            })
            setOnItemClickListener { _, _, index, _ ->
                val row = appAdapter.getItem(index)
                openPackage(row.name, row.title, row.state)
            }
        }
        val listArea = FrameLayout(this)
        listArea.addView(results, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        listArea.addView(summary, FrameLayout.LayoutParams(MATCH_PARENT, -2, Gravity.CENTER))
        summary.gravity = Gravity.CENTER
        results.emptyView = summary
        root.addView(listArea, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = renderInventory()
            override fun afterTextChanged(s: Editable?) = Unit
        })
        query.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) {
                if (inventory == null && service != null) loadInventory()
                getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(query.windowToken, 0)
                true
            } else false
        }
        scope.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = renderInventory()
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        root.isFocusableInTouchMode = true
        root.requestFocus()
        setContentView(root)
        fitSystemAreas(window, root, horizontal = 16, vertical = 8)
        checkRoot()

        val packageFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        // This filter contains only protected system broadcasts.
        registerReceiver(packageChanges, packageFilter)
        restoreInventory {
            connectionReady = true
            Shizuku.addBinderDeadListener(dead)
            Shizuku.addRequestPermissionResultListener(permission)
            Shizuku.addBinderReceivedListenerSticky(received)
            connect()
        }
    }

    private fun openDrawer() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(query.windowToken, 0)
        val dialog = Dialog(this, if (nightMode) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar)
        val overlay = FrameLayout(this)
        val scrim = View(this).apply {
            setBackgroundColor(0x88000000.toInt())
            contentDescription = getString(R.string.close_menu)
            setOnClickListener { dialog.dismiss() }
        }
        overlay.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val panel = column().apply {
            setBackgroundColor(adaptive(0xFFF9FCFA.toInt(), 0xFF1D2A24.toInt()))
            setPadding(dp(16), 0, dp(16), dp(12))
            isClickable = true
        }
        val width = minOf(dp(336), (resources.displayMetrics.widthPixels * 0.82f).toInt())
        overlay.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(panel)
        }, FrameLayout.LayoutParams(width, MATCH_PARENT, Gravity.LEFT))
        panel.addView(appHeader("Debloater", R.mipmap.ic_launcher,
            getString(R.string.close)) { dialog.dismiss() })
        panel.addView(action(getString(R.string.advanced_tools)) {
            dialog.dismiss()
            showMenu(getString(R.string.advanced_tools), listOf(
                getString(R.string.shell_terminal) to { showShell() },
                getString(R.string.shell_history) to { showOperationHistory(filter = "shell") }
            ))
        })
        panel.addView(action(getString(R.string.behavior_title)) {
            dialog.dismiss()
            val monitored = BehaviorMonitorService.targets(this).toList()
            if (monitored.isEmpty()) showResult(getString(R.string.behavior_title), getString(R.string.behavior_entry_help))
            else showMenu(getString(R.string.behavior_title), monitored.map { name ->
                name to { BehaviorPage(this, ::pageHeader, { window, view -> fitSystemAreas(window, view, 16, 8) }, rootMode == "app").show(name) }
            })
        })
        val preferences = getSharedPreferences("settings", MODE_PRIVATE)
        val keys = listOf("system", "zh", "en")
        val names = arrayOf(getString(R.string.follow_system), "简体中文", "English")
        val selected = keys.indexOf(preferences.getString("language", "system")).coerceAtLeast(0)
        panel.addView(action(getString(R.string.language_value, names[selected])) {
            dialog.dismiss()
            AlertDialog.Builder(this).setTitle(R.string.language)
                .setSingleChoiceItems(names, selected) { picker, index ->
                    picker.dismiss()
                    if (index != selected) {
                        preferences.edit().putString("language", keys[index]).apply()
                        recreate()
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        })
        panel.addView(action(getString(R.string.operation_history)) {
            dialog.dismiss()
            showOperationHistory()
        })
        val installedVersion = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        panel.addView(action(getString(R.string.version_entry, installedVersion)) {
            dialog.dismiss()
            checkForUpdates()
        }.apply {
            contentDescription = getString(R.string.version_entry, installedVersion) + ", " + getString(R.string.check_updates)
            tooltipText = getString(R.string.check_updates)
        })
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        dialog.setContentView(overlay)
        dialog.show()
        dialog.window?.let {
            it.setLayout(MATCH_PARENT, MATCH_PARENT)
            fitSystemAreas(it, overlay, horizontal = 0, vertical = 8)
        }
        panel.translationX = -width.toFloat()
        panel.animate().translationX(0f).setDuration(180).start()
    }

    private fun checkForUpdates() {
        if (checkingUpdate) return
        checkingUpdate = true
        val installed = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        android.widget.Toast.makeText(this, R.string.checking_updates, android.widget.Toast.LENGTH_SHORT).show()
        updateWorker.execute {
            val result = runCatching {
                val release = UpdateChecker.latest()
                release to UpdateChecker.isNewer(release.version, installed)
            }
            runOnUiThread {
                checkingUpdate = false
                if (isDestroyed || isFinishing) return@runOnUiThread
                result.fold({ (release, available) ->
                    if (!available) {
                        showResult(getString(R.string.check_updates), getString(R.string.up_to_date, installed))
                    } else {
                        val options = mutableListOf<Pair<String, () -> Unit>>(
                            getString(R.string.release_notes) to {
                                showResult(getString(R.string.release_notes), release.notes.ifBlank { getString(R.string.no_release_notes) })
                            })
                        release.downloadUrl?.let { url ->
                            options.add(getString(R.string.download_update) to {
                                launchSettings(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            })
                        }
                        val title = getString(R.string.update_available, release.version)
                        if (release.downloadUrl == null) showResult(title, getString(R.string.update_asset_missing))
                        else showMenu(title, options)
                    }
                }) { error ->
                    showResult(getString(R.string.check_updates), getString(R.string.update_check_failed,
                        error.message ?: error.javaClass.simpleName))
                }
            }
        }
    }

    private fun appHeader(
        title: String,
        leadingIcon: Int,
        navigationDescription: String,
        showAppIcon: Boolean = false,
        navigate: () -> Unit
    ): LinearLayout = LinearLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(56))
        gravity = Gravity.CENTER_VERTICAL
        addView(ImageButton(this@MainActivity, null, android.R.attr.borderlessButtonStyle).apply {
            setImageResource(leadingIcon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val iconPadding = if (leadingIcon == R.mipmap.ic_launcher) dp(8) else dp(12)
            setPadding(iconPadding, iconPadding, iconPadding, iconPadding)
            if (leadingIcon != R.mipmap.ic_launcher) {
                setColorFilter(adaptive(0xFF173229.toInt(), 0xFFE3F2E9.toInt()))
            }
            contentDescription = navigationDescription
            setOnClickListener { navigate() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(label(title, 20f, true).apply {
            isSingleLine = true
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
            marginStart = dp(8)
            marginEnd = dp(8)
        })
        if (showAppIcon) addView(ImageView(this@MainActivity).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
    }

    private fun pageHeader(title: String, back: () -> Unit): LinearLayout =
        appHeader(title, R.drawable.ic_back, getString(R.string.back), navigate = back)

    private fun showMenu(title: String, items: List<Pair<String, () -> Unit>>) {
        val dialog = Dialog(this, if (nightMode) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar)
        val layout = column().apply {
            setBackgroundColor(adaptive(0xFFF2F6F3.toInt(), 0xFF121B17.toInt()))
        }
        layout.addView(pageHeader(title) { dialog.dismiss() })
        val list = ListView(this).apply {
            background = ColorDrawable(adaptive(0xFFF2F6F3.toInt(), 0xFF121B17.toInt()))
            divider = null
            dividerHeight = 0
            clipToPadding = false
            setPadding(dp(16), dp(4), dp(16), dp(16))
            adapter = object : BaseAdapter() {
                override fun getCount() = items.size
                override fun getItem(position: Int) = items[position].first
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val parts = getItem(position).split('\n', limit = 2)
                    val row = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, 0, 0, dp(8))
                        val card = LinearLayout(this@MainActivity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(16), dp(13), dp(14), dp(13))
                            background = RippleDrawable(
                                ColorStateList.valueOf(if (nightMode) 0x24FFFFFF else 0x24000000),
                                surface(adaptive(Color.WHITE, 0xFF1D2A24.toInt())), null)
                        }
                        val copy = column()
                        copy.addView(label("", 16f, bold = true).apply {
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        copy.addView(label("", 13f).apply {
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            visibility = View.GONE
                            maxLines = 3
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            setPadding(0, dp(4), 0, 0)
                        })
                        card.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
                        card.addView(ImageView(this@MainActivity).apply {
                            setImageResource(R.drawable.ic_chevron)
                            setColorFilter(adaptive(0xFF5A6B61.toInt(), 0xFFB3C4B9.toInt()))
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(10) })
                        addView(card, LinearLayout.LayoutParams(MATCH_PARENT, -2))
                    }
                    val card = row.getChildAt(0) as LinearLayout
                    val copy = card.getChildAt(0) as LinearLayout
                    (copy.getChildAt(0) as TextView).text = parts[0]
                    val subtitle = copy.getChildAt(1) as TextView
                    subtitle.text = parts.getOrNull(1).orEmpty()
                    subtitle.visibility = if (parts.size > 1) View.VISIBLE else View.GONE
                    row.contentDescription = getItem(position).replace('\n', ' ')
                    row.layoutParams = AbsListView.LayoutParams(MATCH_PARENT, -2)
                    return row
                }
            }
            setOnItemClickListener { _, _, index, _ ->
                if (index in items.indices) {
                    val open = items[index].second
                    dialog.dismiss()
                    open()
                }
            }
        }
        layout.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        dialog.setContentView(layout)
        dialog.show()
        dialog.window?.let {
            it.setLayout(MATCH_PARENT, MATCH_PARENT)
            fitSystemAreas(it, layout, 16, 8)
        }
    }

    private fun connectionHelp(state: String, message: String, showHelp: Boolean) {
        status.text = "Shizuku · $state"
        status.setOnClickListener { showResult("Shizuku", message) }
        if (showHelp) showResult("Shizuku", message)
    }

    private fun connect(requestPermission: Boolean = false) {
        if(isDestroyed || isFinishing) return
        if(requestPermission) managementRetry.reset()
        try {
            status.setOnClickListener(null)
            status.isClickable = false
            authorizeButton.visibility = View.GONE
            when {
                !Shizuku.pingBinder() -> connectionHelp(getString(R.string.not_running), getString(R.string.start_shizuku), requestPermission)
                Shizuku.isPreV11() || Shizuku.getVersion() < 13 -> connectionHelp(getString(R.string.update_required), getString(R.string.update_shizuku), requestPermission)
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> {
                    service = null
                    binding = false
                    authorizeButton.visibility = View.VISIBLE
                    status.text = getString(R.string.awaiting_authorization)
                    if (requestPermission) {
                        if (Shizuku.shouldShowRequestPermissionRationale()) {
                            connectionHelp(getString(R.string.unauthorized), getString(R.string.allow_in_shizuku), true)
                        } else Shizuku.requestPermission(1001)
                    }
                }
                service == null && (!binding || requestPermission) -> {
                    binding = true
                    status.text = getString(R.string.connecting)
                    Shizuku.bindUserService(args, connection)
                    refreshHandler.removeCallbacks(managementTimeout)
                    refreshHandler.postDelayed(managementTimeout,10_000)
                }
                service != null -> status.text = getString(R.string.connected)
            }
        } catch (error: Exception) {
            binding = false
            connectionHelp(getString(R.string.connection_failed), error.message ?: getString(R.string.reconnect), requestPermission)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun label(value: String, size: Float, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(adaptive(0xFF173229.toInt(), 0xFFE3F2E9.toInt()))
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    private fun surface(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(18).toFloat()
    }

    private fun action(value: String, primary: Boolean = false, onClick: () -> Unit) =
        Button(this).apply {
            text = value
            isAllCaps = false
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(14), dp(6), dp(14), dp(6))
            val fill = if (primary) adaptive(0xFF175C47.toInt(), 0xFFA5DDBF.toInt())
                else adaptive(0xFFE8F2EC.toInt(), 0xFF2B4237.toInt())
            background = RippleDrawable(ColorStateList.valueOf(if (nightMode && !primary) 0x24FFFFFF else 0x24000000), surface(fill), null)
            setTextColor(if (primary) adaptive(Color.WHITE, 0xFF10291E.toInt())
                else adaptive(0xFF173229.toInt(), 0xFFE3F2E9.toInt()))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, -2).apply { topMargin = dp(8) }
            setOnClickListener { onClick() }
        }

    private fun openPackage(name: String, title: String, state: String? = null) {
        val dialog = Dialog(this, if (nightMode) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar)
        val layout = column().apply {
            setBackgroundColor(adaptive(0xFFF2F6F3.toInt(), 0xFF121B17.toInt()))
        }
        layout.addView(pageHeader(getString(R.string.app_details)) { dialog.dismiss() })
        val content = column()
        layout.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        fun render() {
            content.removeAllViews()
            val current = inventory?.firstOrNull { it.name == name }
            val currentState = current?.state ?: state
            val info = runCatching { packageManager.getPackageInfo(name, 0) }.getOrNull()
            val identity = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = surface(adaptive(Color.WHITE, 0xFF1D2A24.toInt()))
            }
            identity.addView(ImageView(this).apply {
                setImageDrawable(runCatching { packageManager.getApplicationIcon(name) }.getOrNull())
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(56), dp(56)))
            val identityText = column().apply { setPadding(dp(14), 0, 0, 0) }
            identityText.addView(label(current?.title?.ifBlank { title }?.ifBlank { name } ?: title.ifBlank { name }, 22f, true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            identity.addView(identityText, LinearLayout.LayoutParams(0, -2, 1f))
            content.addView(identity)
            val packageRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            packageRow.addView(label(name, 13f).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                setTextIsSelectable(true)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            packageRow.addView(ImageButton(this, null, android.R.attr.borderlessButtonStyle).apply {
                setImageResource(R.drawable.ic_copy)
                setColorFilter(adaptive(0xFF175C47.toInt(), 0xFFA5DDBF.toInt()))
                contentDescription = getString(R.string.copy_package)
                setOnClickListener {
                    (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .setPrimaryClip(android.content.ClipData.newPlainText("package", name))
                    android.widget.Toast.makeText(this@MainActivity, R.string.package_copied, android.widget.Toast.LENGTH_SHORT).show()
                }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            content.addView(packageRow)
            val stateLabel = when (currentState) {
                "removed" -> R.string.not_installed_for_user
                "disabled" -> R.string.disabled
                else -> R.string.installed
            }
            val metadata = listOf(getString(R.string.version_label, info?.versionName ?: "—"),
                getString(stateLabel), if (current?.kind == "system") getString(R.string.system_apps) else "")
                .filter { it.isNotBlank() }.joinToString(" · ")
            identityText.addView(label(metadata, 13f))
            fun group(titleId: Int): LinearLayout {
                content.addView(label(getString(titleId), 13f, true).apply {
                    setPadding(dp(4), dp(20), 0, dp(8))
                })
                return column().apply {
                    background = surface(adaptive(Color.WHITE, 0xFF1D2A24.toInt()))
                    content.addView(this)
                }
            }
            fun row(group: LinearLayout, titleId: Int, action: () -> Unit) {
                if (group.childCount > 0) group.addView(View(this).apply {
                    setBackgroundColor(adaptive(0xFFE4EAE6.toInt(), 0xFF334139.toInt()))
                }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply {
                    marginStart = dp(16)
                    marginEnd = dp(16)
                })
                group.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(56)
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    isFocusable = true
                    isClickable = true
                    contentDescription = getString(titleId)
                    val attributes = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                    background = attributes.getDrawable(0)
                    attributes.recycle()
                    addView(label(getString(titleId), 16f).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(ImageView(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_chevron)
                        setColorFilter(adaptive(0xFF5A6B61.toInt(), 0xFFB3C4B9.toInt()))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(dp(20), dp(20)))
                    setOnClickListener { action() }
                }, LinearLayout.LayoutParams(MATCH_PARENT, -2))
            }
            val management = group(R.string.app_management)
            if (currentState != "removed") {
                row(management, R.string.open_app) {
                    val launch = packageManager.getLaunchIntentForPackage(name)
                    if (launch == null) showResult(getString(R.string.open_app), getString(R.string.no_launcher))
                    else launchSettings(launch)
                }
                row(management, R.string.permissions_notifications) { showPermissionSettings(name) }
                if (name != packageName) {
                    val suspended = info?.applicationInfo?.flags?.and(android.content.pm.ApplicationInfo.FLAG_SUSPENDED) == android.content.pm.ApplicationInfo.FLAG_SUSPENDED
                    val freezeAction = if (suspended) "unfreeze" to R.string.unfreeze else "freeze" to R.string.freeze
                    row(management, freezeAction.second) { change(name, freezeAction.first, getString(freezeAction.second)) }
                    row(management, R.string.background_status) {
                        showMenu(getString(R.string.background_status), listOf(
                            getString(R.string.background_status) to { run("background-status", name, done = ::display) },
                            getString(R.string.restrict_background) to { change(name, "background-restrict", getString(R.string.restrict_background)) },
                            getString(R.string.reset_background) to { change(name, "background-reset", getString(R.string.reset_background)) }
                        ))
                    }
                    val toggle = if (currentState == "disabled") "enable" to R.string.enable else "disable" to R.string.disable
                    row(management, toggle.second) { change(name, toggle.first, getString(toggle.second)) }
                }
            }
            if (name != packageName) {
                row(management, R.string.uninstall_recovery) {
                    val options = if (currentState == "removed") listOf(
                        getString(R.string.restore_for_user) to { change(name, "restore", getString(R.string.restore)) }
                    ) else mutableListOf(
                        getString(R.string.uninstall_for_user) to { change(name, "uninstall", getString(R.string.uninstall)) }
                    ).apply {
                        if (rootAuthorized) add(getString(R.string.root_uninstall) to { rootUninstall(name) })
                    }
                    showMenu(getString(R.string.uninstall_recovery), options)
                }
            }
            val diagnostics = group(R.string.diagnostics_group)
            row(diagnostics, R.string.behavior_title) {
                BehaviorPage(this, ::pageHeader, { window, view -> fitSystemAreas(window, view, 16, 8) }, rootMode == "app").show(name)
            }
            row(diagnostics, R.string.system_records) { showSystemRecords(name) }
            row(diagnostics, R.string.operation_history) { showOperationHistory(name) }
            row(diagnostics, R.string.technical_details) {
                val options = mutableListOf(
                    getString(R.string.app_details) to { run("details", name, done = ::display) },
                    getString(R.string.installation_path) to { run("path", name, done = ::display) }
                )
                if (name != packageName && currentState != "removed") options.add(
                    getString(R.string.force_stop) to { change(name, "force-stop", getString(R.string.force_stop)) })
                showMenu(getString(R.string.technical_details), options)
            }
        }
        detailRefresh = ::render
        render()
        dialog.setContentView(layout)
        dialog.setOnDismissListener { detailRefresh = null }
        dialog.show()
        dialog.window?.let {
            it.setLayout(MATCH_PARENT, MATCH_PARENT)
            fitSystemAreas(it, layout, 16, 8)
        }
    }

    private fun showSystemRecords(name: String) {
        val dialog = Dialog(this, if (nightMode) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar)
        val layout = column().apply {
            setBackgroundColor(adaptive(0xFFF2F6F3.toInt(), 0xFF121B17.toInt()))
        }
        layout.addView(pageHeader(getString(R.string.system_records)) { dialog.dismiss() })
        val modes = listOf("system-logs" to R.string.system_events,
            "app-logs" to R.string.app_log_output, "exit-history" to R.string.exit_history)
        val content = column().apply { setPadding(0, dp(4), 0, dp(12)) }
        layout.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        val appInfo = runCatching { packageManager.getApplicationInfo(name, 0) }.getOrNull()
        val appTitle = appInfo?.let { runCatching { packageManager.getApplicationLabel(it).toString() }.getOrNull() }
            ?.takeIf { it.isNotBlank() } ?: name
        val identity = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = surface(adaptive(Color.WHITE, 0xFF1D2A24.toInt()))
        }
        identity.addView(ImageView(this).apply {
            setImageDrawable(runCatching { packageManager.getApplicationIcon(name) }.getOrNull())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val identityText = column().apply { setPadding(dp(12), 0, 0, 0) }
        identityText.addView(label(appTitle, 16f, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        identityText.addView(label(name, 12f).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE; setTextIsSelectable(true)
        })
        identity.addView(identityText, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(identity)

        content.addView(label(getString(R.string.log_source), 14f, true).apply {
            setPadding(dp(2), dp(18), dp(2), dp(8))
        })
        var selectedMode = 0
        val modeChips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val modeScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(modeChips)
        }
        content.addView(modeScroll)

        val info = label(getString(R.string.system_records_initial), 13f).apply {
            setPadding(dp(13), dp(11), dp(13), dp(11))
            background = surface(adaptive(Color.WHITE, 0xFF1D2A24.toInt()))
        }
        content.addView(info, LinearLayout.LayoutParams(MATCH_PARENT, -2).apply { topMargin = dp(12) })
        val scopeToggle = label(getString(R.string.system_records_about), 12f, true).apply {
            setTextColor(adaptive(0xFF175C47.toInt(), 0xFFA5DDBF.toInt()))
            setPadding(dp(2), dp(8), dp(2), dp(8))
            isClickable = true
            isFocusable = true
        }
        val scope = label(getString(R.string.system_records_scope), 12f).apply {
            setTextColor(adaptive(0xFF61756A.toInt(), 0xFFB1C4BA.toInt()))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = surface(adaptive(0xFFE9F1EC.toInt(), 0xFF25352C.toInt()))
            visibility = View.GONE
        }
        scopeToggle.setOnClickListener {
            scope.visibility = if (scope.visibility == View.GONE) View.VISIBLE else View.GONE
            scopeToggle.text = getString(if (scope.visibility == View.GONE) R.string.system_records_about
                else R.string.system_records_about_hide)
        }
        content.addView(scopeToggle)
        content.addView(scope)
        val output = label("", 13f).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setTextColor(adaptive(0xFF25382E.toInt(), 0xFFD5E3D9.toInt()))
        }
        val outputScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(output)
        }
        outputScroll.background = surface(adaptive(Color.WHITE, 0xFF1D2A24.toInt()))
        content.addView(outputScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val controls = LinearLayout(this).apply {
            setPadding(0, dp(8), 0, dp(4))
            gravity = Gravity.CENTER_VERTICAL
        }
        val refresh = action(getString(R.string.refresh)) {}
        val copy = action(getString(R.string.copy_log)) {
            (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                .setPrimaryClip(android.content.ClipData.newPlainText(name, output.text))
            android.widget.Toast.makeText(this, R.string.log_copied, android.widget.Toast.LENGTH_SHORT).show()
        }.apply { isEnabled = false }
        controls.addView(refresh, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(copy, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        layout.addView(controls)
        fun read() {
            if (!refresh.isEnabled) return
            val selected = modes[selectedMode]
            refresh.isEnabled = false
            copy.isEnabled = false
            info.text = getString(R.string.reading_system_records)
            for (index in 0 until modeChips.childCount) {
                val view = modeChips.getChildAt(index)
                view.alpha = if (index == selectedMode) 0.62f else 0.42f
                view.isEnabled = false
            }
            run(selected.first, name, failed = { error ->
                if (dialog.isShowing) {
                    output.text = error
                    info.text = getString(R.string.operation_incomplete)
                    refresh.isEnabled = true
                    copy.isEnabled = true
                    for (index in 0 until modeChips.childCount) {
                        modeChips.getChildAt(index).apply { alpha = 1f; isEnabled = true }
                    }
                }
            }) { result ->
                if (!dialog.isShowing) return@run
                val at = DateFormat.getTimeFormat(this).format(Date())
                info.text = getString(R.string.system_records_at, at, result.getInt("user"), result.getInt("exit"))
                val text = result.getString("output").orEmpty().ifBlank { getString(R.string.system_logs_empty) }
                output.text = listOf(text.take(30_000),
                    if (result.getBoolean("truncated") || text.length > 30_000) getString(R.string.output_truncated) else "",
                    if (result.getBoolean("timedOut")) getString(R.string.execution_timeout) else "")
                    .filter { it.isNotBlank() }.joinToString("\n")
                refresh.isEnabled = true
                copy.isEnabled = true
                for (index in 0 until modeChips.childCount) {
                    modeChips.getChildAt(index).apply { alpha = 1f; isEnabled = true }
                }
                outputScroll.post { outputScroll.scrollTo(0, 0) }
            }
        }
        modes.forEachIndexed { index, item ->
            modeChips.addView(TextView(this).apply {
                text = getString(item.second)
                textSize = 13f
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setPadding(dp(13), dp(8), dp(13), dp(8))
                isClickable = true
                isFocusable = true
                contentDescription = getString(R.string.log_source) + ": " + text
                background = RippleDrawable(ColorStateList.valueOf(if (nightMode) 0x24FFFFFF else 0x24000000),
                    surface(adaptive(0xFFE8F2EC.toInt(), 0xFF2B4237.toInt())), null)
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) }
                fun paintSelection() {
                    val selected = selectedMode == index
                    setTextColor(if (selected) adaptive(Color.WHITE, 0xFF10291E.toInt())
                        else adaptive(0xFF173229.toInt(), 0xFFE3F2E9.toInt()))
                    background = RippleDrawable(ColorStateList.valueOf(if (nightMode) 0x24FFFFFF else 0x24000000),
                        surface(if (selected) adaptive(0xFF175C47.toInt(), 0xFFA5DDBF.toInt())
                            else adaptive(0xFFE8F2EC.toInt(), 0xFF2B4237.toInt())), null)
                }
                paintSelection()
                setOnClickListener {
                    if (!refresh.isEnabled) return@setOnClickListener
                    selectedMode = index
                    for (chipIndex in 0 until modeChips.childCount) {
                        val chip = modeChips.getChildAt(chipIndex) as TextView
                        chip.setTextColor(if (chipIndex == selectedMode) adaptive(Color.WHITE, 0xFF10291E.toInt())
                            else adaptive(0xFF173229.toInt(), 0xFFE3F2E9.toInt()))
                        chip.background = RippleDrawable(ColorStateList.valueOf(if (nightMode) 0x24FFFFFF else 0x24000000),
                            surface(if (chipIndex == selectedMode) adaptive(0xFF175C47.toInt(), 0xFFA5DDBF.toInt())
                                else adaptive(0xFFE8F2EC.toInt(), 0xFF2B4237.toInt())), null)
                    }
                    output.text = getString(R.string.system_records_initial)
                    read()
                }
            })
        }
        refresh.setOnClickListener { read() }
        dialog.setContentView(layout)
        dialog.show()
        dialog.window?.let {
            it.setLayout(MATCH_PARENT, MATCH_PARENT)
            fitSystemAreas(it, layout, 16, 8)
        }
        read()
    }

    private fun invalidateDelegatedRoot() {
        if (rootMode != "shizuku") return
        rootMode = null
        rootAuthorized = false
        if (::rootStatus.isInitialized) rootStatus.text = getString(R.string.root_missing_status)
        detailRefresh?.invoke()
    }

    private fun showRootDiagnostics() {
        showMenu(getString(R.string.root_diagnostics), listOf(
            getString(R.string.root_retry) to { checkRoot() },
            getString(R.string.view_log) to {
                showResult(getString(R.string.root_diagnostics), rootDiagnostics.ifBlank { getString(R.string.root_checking) })
            },
            getString(R.string.kernelsu_help_title) to {
                showResult(getString(R.string.kernelsu_help_title), getString(R.string.kernelsu_help))
            }
        ))
    }

    private fun checkRoot() {
        if (checkingRoot || rootBusy) return
        checkingRoot = true
        rootAuthorized = false
        rootMode = null
        rootStatus.text = getString(R.string.root_checking)
        detailRefresh?.invoke()
        rootWorker.execute {
            val app = runCatching { RootShell.probe() }.getOrElse { error -> Bundle().apply {
                putString("output", error.message ?: error.javaClass.simpleName)
                putInt("exit", -1)
            } }
            var mode: String? = if (app.getBoolean("rootGranted")) "app" else null
            val diagnostics = mutableListOf(getString(R.string.root_app_context) + "\n" +
                app.getString("probeDetails", app.getString("output").orEmpty()))
            var finalResult = app
            val remote = service
            if (mode == null && remote != null) {
                val delegated = runCatching {
                    remote.execute("root-probe", "", -1, resources.configuration.locales[0].language)
                }.getOrElse { error -> Bundle().apply {
                    putString("output", error.message ?: error.javaClass.simpleName)
                    putInt("exit", -1)
                } }
                diagnostics.add(getString(R.string.root_shizuku_context) + "\n" +
                    delegated.getString("probeDetails", delegated.getString("output").orEmpty()))
                if (delegated.getBoolean("rootGranted")) mode = "shizuku"
                finalResult = delegated
            }
            val state = when {
                mode == "app" -> R.string.root_authorized_status
                mode == "shizuku" -> R.string.root_shizuku_status
                finalResult.getBoolean("timedOut") -> R.string.root_timeout_status
                finalResult.getBoolean("rootMissing") -> R.string.root_not_exposed
                else -> R.string.root_unauthorized_status
            }
            runOnUiThread {
                checkingRoot = false
                rootCheckedAt = android.os.SystemClock.elapsedRealtime()
                rootMode = mode
                rootAuthorized = mode != null
                rootDiagnostics = getString(state) + "\n\n" +
                    (if (finalResult.getBoolean("rootMissing")) getString(R.string.root_access_unavailable_hint) + "\n\n" else "") +
                    diagnostics.joinToString("\n\n")
                if (!isDestroyed && !isFinishing) {
                    rootStatus.text = getString(state)
                    rootStatus.contentDescription = getString(state) + ", " + getString(R.string.root_check_action)
                    detailRefresh?.invoke()
                }
            }
        }
    }

    private fun rootUninstall(name: String) {
        if (!rootAuthorized || checkingRoot || rootBusy || packageBusy || name == packageName || !packageNamePattern.matches(name)) return
        val user = inventoryUser ?: android.os.Process.myUserHandle().hashCode()
        val mode = rootMode
        val method = getString(if (mode == "shizuku") R.string.root_shizuku_context else R.string.root_app_context)
        AlertDialog.Builder(this).setTitle(R.string.root_uninstall)
            .setMessage(getString(R.string.action_target, name, user, getString(R.string.root_scope)) + "\n\n" + method)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.root_uninstall) { _, _ ->
                rootBusy = true
                detailRefresh?.invoke()
                worker.execute {
                    val started = android.os.SystemClock.elapsedRealtime()
                    val outcome = runCatching {
                        if (mode == "shizuku") {
                            val remote = checkNotNull(service) { getString(R.string.connect_to_retry) }
                            remote.execute("root-uninstall", name, user, resources.configuration.locales[0].language)
                        } else RootShell.uninstall(name, user, this)
                    }.getOrElse { error -> Bundle().apply {
                        putString("command", "su -c pm uninstall --user $user $name")
                        putString("output", getString(R.string.root_failed, error.message ?: error.javaClass.simpleName))
                        putInt("exit", -1)
                    } }
                    outcome.putLong("durationMs", android.os.SystemClock.elapsedRealtime() - started)
                    runOnUiThread {
                        recordOperation(name, "root-uninstall", user, outcome.getBoolean("verified"), outcome)
                        rootBusy = false
                        rootAuthorized = outcome.getBoolean("rootGranted")
                        if (!rootAuthorized) rootMode = null
                        if (!isDestroyed && !isFinishing) {
                            rootStatus.text = getString(if (!rootAuthorized) R.string.root_unauthorized_status
                                else if (mode == "shizuku") R.string.root_shizuku_status else R.string.root_authorized_status)
                            rootStatus.contentDescription = rootStatus.text.toString() + ", " + getString(R.string.root_check_action)
                            display(outcome)
                            inventoryDirty = true
                            loadInventory()
                            detailRefresh?.invoke()
                        }
                    }
                }
            }.show()
    }

    private fun showPermissionSettings(name: String) {
        val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", name, null))
        val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, name)
        showMenu(getString(R.string.permissions_notifications), listOf(
            getString(R.string.permission_settings) to { launchSettings(appInfo) },
            getString(R.string.notification_settings) to { launchSettings(notifications, appInfo) }
        ))
    }

    private fun launchSettings(intent: Intent, fallback: Intent? = null) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            if (fallback != null) launchSettings(fallback)
            else showResult(getString(R.string.settings_unavailable), getString(R.string.find_in_settings))
        }
    }

    private fun showResult(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton(getString(R.string.close), null).show()
            .findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    private fun history() = getSharedPreferences("operations", MODE_PRIVATE)

    private fun historyEntries(): JSONArray = runCatching {
        JSONArray(history().getString("entries", "[]"))
    }.getOrElse { JSONArray() }

    private fun recordOperation(name: String, operation: String, user: Int, confirmed: Boolean, result: Bundle? = null) {
        val previous = historyEntries()
        val entries = JSONArray().put(JSONObject().put("package", name).put("operation", operation)
            .put("user", user).put("confirmed", confirmed).put("at", System.currentTimeMillis()))
        val entry = entries.getJSONObject(0)
        result?.let {
            val output = it.getString("output").orEmpty()
            entry.put("command", it.getString("command").orEmpty().take(8192))
                .put("output", output.take(12000)).put("exit", it.getInt("exit"))
                .put("stderr", it.getString("stderr").orEmpty().take(6000))
                .put("durationMs", it.getLong("durationMs"))
                .put("timedOut", it.getBoolean("timedOut"))
                .put("truncated", it.getBoolean("truncated") || output.length > 12000)
        }
        for (index in 0 until minOf(previous.length(), 49)) entries.put(previous.getJSONObject(index))
        history().edit().putString("entries", entries.toString()).apply()
    }

    private fun showOperationHistory(packageFilter: String? = null, filter: String = "all") {
        val entries = historyEntries()
        if (entries.length() == 0) {
            showResult(getString(R.string.operation_history), getString(R.string.history_empty))
            return
        }
        val actions = (0 until entries.length()).map { entries.getJSONObject(it) }
            .filter { entry ->
                (packageFilter == null || entry.optString("package") == packageFilter) && when (filter) {
                    "shell" -> entry.optString("operation") == "shell"
                    "apps" -> entry.optString("operation") != "shell"
                    "confirmed" -> entry.optBoolean("confirmed")
                    "unconfirmed" -> !entry.optBoolean("confirmed")
                    else -> true
                }
            }.map { entry ->
            val name = entry.getString("package")
            val operation = entry.getString("operation")
            val user = entry.getInt("user")
            val confirmed = entry.getBoolean("confirmed")
            val title = getString(when (operation) {
                "freeze" -> R.string.freeze
                "unfreeze" -> R.string.unfreeze
                "disable" -> R.string.disable
                "enable" -> R.string.enable
                "uninstall" -> R.string.uninstall
                "root-uninstall" -> R.string.root_uninstall
                "shell" -> R.string.shell_log
                "system-logs" -> R.string.system_events
                "app-logs" -> R.string.app_log_output
                "exit-history" -> R.string.exit_history
                "background-restrict" -> R.string.restrict_background
                "background-reset" -> R.string.reset_background
                "force-stop" -> R.string.force_stop
                else -> R.string.restore
            })
            val state = getString(if (confirmed) R.string.history_confirmed else R.string.history_unconfirmed)
            val time = DateFormat.getMediumDateFormat(this).format(Date(entry.getLong("at"))) +
                " " + DateFormat.getTimeFormat(this).format(Date(entry.getLong("at")))
            val details = if (operation == "shell") time + "\n" + entry.optString("command").take(100)
                else getString(R.string.history_details, name, user, time)
            "$title · $state\n$details" to {
                val recovery = when (operation) {
                    "freeze" -> "unfreeze" to R.string.unfreeze
                    "disable" -> "enable" to R.string.enable
                    "uninstall", "root-uninstall" -> "restore" to R.string.restore
                    else -> null
                }
                val options = mutableListOf<Pair<String, () -> Unit>>()
                if (entry.has("output")) options.add(getString(R.string.view_log) to {
                    val log = listOf(entry.optString("command"), entry.optString("output"),
                        getString(R.string.log_metrics, entry.optInt("exit"), entry.optLong("durationMs")),
                        entry.optString("stderr").takeIf { it.isNotBlank() }?.let { getString(R.string.stderr_label) + "\n" + it }.orEmpty(),
                        if (entry.optBoolean("timedOut")) getString(R.string.execution_timeout) else "",
                        if (entry.optBoolean("truncated")) getString(R.string.output_truncated) else "")
                        .filter { it.isNotBlank() }.joinToString("\n")
                    showResult(title, log)
                })
                if (operation != "shell") options.add(getString(R.string.app_details) to {
                    run("details", name, done = ::display)
                })
                if (confirmed && recovery != null && name != packageName) {
                    options.add(getString(recovery.second) to {
                        change(name, recovery.first, getString(recovery.second), user)
                    })
                }
                showMenu(details, options)
            }
        }
        if (actions.isEmpty()) showResult(getString(R.string.operation_history), getString(R.string.history_empty))
        else showMenu(getString(R.string.operation_history), actions + listOf(
            getString(R.string.filter_history) to {
                showMenu(getString(R.string.filter_history), listOf(
                    getString(R.string.all_history) to { showOperationHistory(packageFilter) },
                    getString(R.string.shell_log) to { showOperationHistory(packageFilter, "shell") },
                    getString(R.string.app_management) to { showOperationHistory(packageFilter, "apps") },
                    getString(R.string.history_confirmed) to { showOperationHistory(packageFilter, "confirmed") },
                    getString(R.string.history_unconfirmed) to { showOperationHistory(packageFilter, "unconfirmed") }
                ))
            },
            getString(R.string.export_logs) to { exportLogs() },
            getString(R.string.clear_history) to {
            AlertDialog.Builder(this).setMessage(R.string.clear_history_confirm)
                .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.clear) { _, _ ->
                    history().edit().remove("entries").apply()
                    shellHistory.clear()
                }.show()
        }))
    }

    private fun exportLogs() {
        AlertDialog.Builder(this).setMessage(R.string.export_logs_hint)
            .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.export_logs) { _, _ ->
                pendingLogExport = historyEntries().toString(2)
                try {
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/json"
                        putExtra(Intent.EXTRA_TITLE, "Debloater-operations.json")
                    }, 902)
                } catch (_: ActivityNotFoundException) {
                    pendingLogExport = null
                    showResult(getString(R.string.export_logs), getString(R.string.settings_unavailable))
                }
            }.show()
    }

    @Deprecated("Uses the platform document picker on all supported Android versions")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 902) return
        val text = pendingLogExport ?: historyEntries().toString(2)
        pendingLogExport = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        worker.execute {
            val result = runCatching {
                checkNotNull(contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(text) }
            }
            runOnUiThread {
                if (!isDestroyed && !isFinishing) showResult(getString(R.string.export_logs),
                    result.fold({ getString(R.string.logs_exported) }, { it.message ?: getString(R.string.operation_incomplete) }))
            }
        }
    }

    private fun change(name: String, operation: String, label: String, originalUser: Int? = null) {
        run("user") { info ->
            val user = info.getInt("user", -1)
            if ((originalUser ?: inventoryUser)?.let { it != user } == true) {
                loadInventory()
                showResult(getString(R.string.operation_incomplete), getString(R.string.user_changed))
                return@run
            }
            val effect = when (operation) {
                "freeze" -> getString(R.string.freeze_effect)
                "force-stop" -> getString(R.string.force_stop_effect)
                else -> getString(R.string.component_effect)
            }
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.confirm_action, label))
                .setMessage(getString(R.string.action_target, name, user, effect))
                .setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton(label) { _, _ -> run(operation, name, user) { result ->
                    display(result)
                    if (operation in setOf("disable", "enable", "uninstall", "restore", "freeze", "unfreeze")) loadInventory()
                } }
                .show()
        }
    }

    private fun run(
        operation: String,
        name: String = "",
        user: Int = -1,
        failed: (String) -> Unit = { showResult(getString(R.string.operation_incomplete), it) },
        done: (Bundle) -> Unit
    ) {
        val started = android.os.SystemClock.elapsedRealtime()
        fun reportFailure(message: String) {
            if (operation in loggedOperations) {
                val failure = Bundle().apply {
                    putString("command", if (operation == "shell") name else operation + " " + name)
                    putString("output", message)
                    putInt("exit", -1)
                    putLong("durationMs", android.os.SystemClock.elapsedRealtime() - started)
                }
                recordOperation(if (operation == "shell") "ADB Shell" else name, operation, user, false, failure)
            }
            if (!isDestroyed && !isFinishing) failed(message)
        }
        val remote = service
        if (remote == null) {
            reportFailure(getString(R.string.connect_to_retry))
            connect()
            return
        }
        val mutation = operation in loggedOperations && operation !in setOf("shell", "system-logs", "app-logs", "exit-history")
        if (mutation && (packageBusy || rootBusy)) {
            showResult(getString(R.string.operation_incomplete), getString(R.string.operation_busy))
            return
        }
        if (mutation) packageBusy = true
        worker.execute {
            val result = runCatching { remote.execute(operation, name, user, resources.configuration.locales[0].language) }
            runOnUiThread {
                if (mutation) packageBusy = false
                result.fold({ value ->
                    value.putLong("durationMs", android.os.SystemClock.elapsedRealtime() - started)
                    val output = value.getString("output").orEmpty()
                    val confirmed = value.getInt("exit") == 0 && when (operation) {
                        "freeze", "unfreeze", "background-restrict", "background-reset" -> value.getBoolean("verified")
                        "disable" -> "new state: disabled-user" in output
                        "enable" -> "new state: enabled" in output
                        "uninstall" -> value.getBoolean("verified")
                        "restore" -> "installed for user" in output
                        else -> true
                    }
                    if (operation in loggedOperations) recordOperation(
                        if (operation == "shell") "ADB Shell" else name, operation,
                        value.getInt("user", user), confirmed, value)
                    if (!isDestroyed && !isFinishing) done(value)
                }) {
                    reportFailure(getString(R.string.execution_failed, it.message ?: it.javaClass.simpleName))
                }
            }
        }
    }

    private val appAdapter = object : BaseAdapter() {
        var rows = emptyList<AppRow>()
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val cell = convertView as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                minimumHeight = dp(64)
                addView(ImageView(this@MainActivity).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })
                addView(column().apply {
                    addView(label("", 16f, bold = true))
                    addView(label("", 13f))
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            val row = getItem(position)
            bindAppIcon(cell.getChildAt(0) as ImageView, row.name)
            val text = cell.getChildAt(1) as LinearLayout
            (text.getChildAt(0) as TextView).text = row.title.ifBlank { row.name }
            val kind = if (row.kind == "system") getString(R.string.system_apps) else getString(R.string.user_apps)
            val state = when (row.state) {
                "removed" -> getString(R.string.not_installed_for_user)
                "disabled" -> getString(R.string.disabled)
                else -> getString(R.string.enabled)
            }
            (text.getChildAt(1) as TextView).text =
                if (row.title.isBlank()) "$kind · $state" else "${row.name}\n$kind · $state"
            return cell
        }
    }

    private fun bindAppIcon(view: ImageView, name: String) {
        view.tag = name
        val cached = icons.get(name)
        if (cached != null) {
            view.setImageBitmap(cached)
            return
        }
        view.setImageResource(android.R.drawable.sym_def_app_icon)
        if (name in missingIcons || !loadingIcons.add(name)) return
        val size = dp(40)
        iconWorker.execute {
            val bitmap = runCatching {
                val drawable = packageManager.getApplicationIcon(name)
                Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
                    drawable.setBounds(0, 0, size, size)
                    drawable.draw(Canvas(it))
                }
            }.getOrNull()
            runOnUiThread {
                loadingIcons.remove(name)
                if (isDestroyed || isFinishing) return@runOnUiThread
                if (bitmap == null) {
                    missingIcons.add(name)
                    return@runOnUiThread
                }
                icons.put(name, bitmap)
                for (index in 0 until results.childCount) {
                    val row = results.getChildAt(index) as? LinearLayout
                    val icon = row?.getChildAt(0) as? ImageView
                    if (icon?.tag == name) icon.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun invalidateInventory() {
        loadingInventory = false
        pendingRefresh = false
        summary.text = getString(R.string.connect_to_load)
    }

    private fun restoreInventory(ready: () -> Unit) {
        val preferences = getSharedPreferences("inventory", MODE_PRIVATE)
        val key = inventoryKey(android.os.Process.myUserHandle().hashCode())
        val saved = preferences.getString(key, null)
        inventoryReadAt = preferences.getLong("${key}_time", 0L)
        inventoryDirty = preferences.getLong("invalidated", 0L) > inventoryReadAt
        if (saved == null) {
            ready()
            return
        }
        val generation = inventory
        worker.execute {
            val rows = runCatching {
                val data = JSONArray(saved)
                List(data.length()) { index ->
                    val item = data.getJSONObject(index)
                    AppRow(item.getString("name"), item.getString("title"),
                        item.getString("kind"), item.getString("state"))
                }
            }.getOrNull()
            runOnUiThread {
                if (!isDestroyed && inventory === generation && rows != null) {
                    inventory = rows
                    inventoryUser = android.os.Process.myUserHandle().hashCode()
                    renderInventory()
                }
                if (!isDestroyed && !isFinishing) ready()
            }
        }
    }

    private fun inventoryKey(user: Int) = "rows_${user}_${resources.configuration.locales[0].language}"

    private fun refreshStaleInventory() {
        if (service != null && (inventoryDirty || System.currentTimeMillis() - inventoryReadAt >= 300_000L)) {
            loadInventory()
        }
    }

    private fun saveInventory(user: Int, rows: List<AppRow>, readAt: Long) {
        val data = JSONArray()
        for (row in rows) data.put(JSONObject().put("name", row.name).put("title", row.title)
            .put("kind", row.kind).put("state", row.state))
        val key = inventoryKey(user)
        getSharedPreferences("inventory", MODE_PRIVATE).edit().putString(key, data.toString())
            .putLong("${key}_time", readAt).apply()
    }

    private fun finishInventoryLoad() {
        loadingInventory = false
        if (pendingRefresh) {
            pendingRefresh = false
            loadInventory()
        }
    }

    private fun loadInventory() {
        if (loadingInventory) {
            pendingRefresh = true
            return
        }
        val connection = service
        val readAt = System.currentTimeMillis()
        val position = results.firstVisiblePosition
        val offset = results.getChildAt(0)?.top ?: 0
        val previousQuery = query.text.toString()
        val previousScope = scope.selectedItemPosition
        loadingInventory = true
        missingIcons.clear()
        summary.text = getString(R.string.loading_apps)
        run("inventory", failed = {
            if (service === connection) {
                summary.text = it
                finishInventoryLoad()
            }
        }) { data ->
            if (service !== connection) return@run
            val rows = data.getStringArrayList("packages").orEmpty()
            val user = data.getInt("user")
            worker.execute {
                @Suppress("DEPRECATION")
                val labels = runCatching {
                    packageManager.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
                        .associateBy { it.packageName }
                }.getOrDefault(emptyMap())
                val parsed = rows.mapNotNull {
                    val fields = it.split('|', limit = 3)
                    if (fields.size != 3) return@mapNotNull null
                    val (kind, state, name) = fields
                    val title = labels[name]?.let { info ->
                        runCatching { info.loadLabel(packageManager).toString() }.getOrDefault("")
                    }.orEmpty()
                    AppRow(name, title, kind, state)
                }.sortedWith(compareBy<AppRow, String>(String.CASE_INSENSITIVE_ORDER) {
                    it.title.ifBlank { it.name }
                }.thenBy { it.name })
                saveInventory(user, parsed, readAt)
                runOnUiThread {
                    if (!isDestroyed && !isFinishing && service === connection) {
                        inventory = parsed
                        inventoryUser = user
                        inventoryReadAt = readAt
                        inventoryDirty = getSharedPreferences("inventory", MODE_PRIVATE)
                            .getLong("invalidated", 0L) > readAt
                        val sameSearch = previousQuery == query.text.toString() && previousScope == scope.selectedItemPosition
                        renderInventory(if (sameSearch) position else 0, if (sameSearch) offset else 0)
                        detailRefresh?.invoke()
                        finishInventoryLoad()
                    }
                }
            }
        }
    }

    private fun renderInventory(position: Int = 0, offset: Int = 0) {
        val apps = inventory ?: return
        val term = query.text.toString().trim()
        val words = term.split(Regex("\\s+")).filter { it.isNotEmpty() }
        matches = apps.filter { row ->
            val inScope = when (scope.selectedItemPosition) {
                1 -> row.kind == "system" && row.state != "removed"
                2 -> row.kind == "user" && row.state != "removed"
                3 -> row.state == "disabled"
                4 -> row.state == "removed"
                else -> row.state != "removed"
            }
            inScope && words.all { row.title.contains(it, true) || row.name.contains(it, true) }
        }
        val anchor = position.coerceIn(0, (matches.size - 1).coerceAtLeast(0))
        showAppPage(maxOf(pageSize, anchor + pageSize))
        results.setSelectionFromTop(anchor, offset)
    }

    private fun showAppPage(limit: Int) {
        appAdapter.rows = matches.take(limit)
        appAdapter.notifyDataSetChanged()
        summary.text = getString(R.string.no_matches)
    }

    @Suppress("DEPRECATION")
    private fun fitSystemAreas(window: Window, root: View, horizontal: Int, vertical: Int) {
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val horizontalPadding = dp(horizontal)
        val verticalPadding = dp(vertical)
        root.setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
        if (Build.VERSION.SDK_INT < 30) {
            root.fitsSystemWindows = true
            window.decorView.systemUiVisibility = if (nightMode) 0 else
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            return
        }
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val appearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        root.setOnApplyWindowInsetsListener { view, insets ->
            view.windowInsetsController?.setSystemBarsAppearance(if (nightMode) 0 else appearance, appearance)
            val safe = insets.getInsets(WindowInsets.Type.systemBars() or
                WindowInsets.Type.displayCutout() or WindowInsets.Type.mandatorySystemGestures() or
                WindowInsets.Type.ime())
            view.setPadding(horizontalPadding + safe.left, verticalPadding + safe.top,
                horizontalPadding + safe.right, verticalPadding + safe.bottom)
            WindowInsets.CONSUMED
        }
        root.requestApplyInsets()
    }

    private fun showShell() {
        val dialog = Dialog(this, if (nightMode) android.R.style.Theme_Material_NoActionBar
            else android.R.style.Theme_Material_Light_NoActionBar)
        val layout = column().apply {
            setBackgroundColor(adaptive(0xFFF2F6F3.toInt(), 0xFF121B17.toInt()))
        }
        layout.addView(pageHeader("ADB Shell") { dialog.dismiss() })
        val transcript = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply { addView(transcript) }
        layout.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val input = EditText(this).apply {
            hint = getString(R.string.shell_hint)
            typeface = Typeface.MONOSPACE
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            filters = arrayOf(android.text.InputFilter.LengthFilter(8192))
        }
        val row = LinearLayout(this)
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        val execute = Button(this).apply { text = getString(R.string.execute) }
        row.addView(execute)
        val controls = LinearLayout(this)
        var historyIndex = shellHistory.size
        fun control(label: String, action: () -> Unit) {
            controls.addView(Button(this).apply { text = label; setOnClickListener { action() } })
        }
        control(getString(R.string.previous)) {
            if (historyIndex > 0) input.setText(shellHistory[--historyIndex])
            input.setSelection(input.length())
        }
        control(getString(R.string.next)) {
            if (historyIndex < shellHistory.size) historyIndex++
            input.setText(shellHistory.getOrNull(historyIndex).orEmpty())
            input.setSelection(input.length())
        }
        control(getString(R.string.clear)) {
            shellTranscript = ""
            terminalRefresh?.invoke()
        }
        layout.addView(controls)
        layout.addView(row)
        terminalRefresh = {
            transcript.text = shellTranscript.ifEmpty { getString(R.string.shell_intro) }
            execute.isEnabled = !shellBusy
            scroll.post { scroll.scrollTo(0, transcript.height) }
        }
        fun append(text: String) {
            shellTranscript = (shellTranscript + text).takeLast(60_000)
            terminalRefresh?.invoke()
        }
        fun submit() {
            val command = input.text.toString().trim()
            if (command.isEmpty() || shellBusy) return
            if (shellHistory.lastOrNull() != command) shellHistory.add(command)
            if (shellHistory.size > 50) shellHistory.removeAt(0)
            historyIndex = shellHistory.size
            input.text.clear()
            shellBusy = true
            append("$ $command\n")
            run("shell", command, failed = { error ->
                shellBusy = false
                append("$error\n\n")
            }) { result ->
                shellBusy = false
                val response = result.getString("output").orEmpty()
                if (response.isNotEmpty()) append(response.take(30_000).trimEnd() + "\n")
                if (result.getBoolean("truncated") || response.length > 30_000) append(getString(R.string.output_truncated))
                if (result.getBoolean("timedOut")) append(getString(R.string.execution_timeout))
                append(getString(R.string.shell_exit, result.getInt("exit")))
            }
        }
        execute.setOnClickListener { submit() }
        input.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER
            if (actionId == EditorInfo.IME_ACTION_GO || enter && event?.action == KeyEvent.ACTION_DOWN) submit()
            actionId == EditorInfo.IME_ACTION_GO || enter
        }
        dialog.setContentView(layout)
        dialog.setOnDismissListener { terminalRefresh = null }
        dialog.show()
        dialog.window?.let { terminalWindow ->
            terminalWindow.setLayout(MATCH_PARENT, MATCH_PARENT)
            fitSystemAreas(terminalWindow, layout, horizontal = 16, vertical = 8)
        }
        terminalRefresh?.invoke()
    }

    private fun display(result: Bundle) {
        val response = result.getString("output").orEmpty().trim()
        val hint = when {
            "DELETE_FAILED_INTERNAL_ERROR" in response ->
                getString(R.string.uninstall_internal)
            "DELETE_FAILED_DEVICE_POLICY_MANAGER" in response || "DELETE_FAILED_OWNER_BLOCKED" in response ->
                getString(R.string.uninstall_policy)
            "DELETE_FAILED_USER_RESTRICTED" in response -> getString(R.string.uninstall_user_restricted)
            "SecurityException" in response || "Permission Denial" in response ->
                getString(R.string.permission_denied)
            result.getInt("exit") == 124 -> getString(R.string.operation_timeout)
            else -> ""
        }
        val backgroundStatus = Regex("(?m)^RUN_ANY_IN_BACKGROUND: ([a-z_]+)")
            .find(response)?.groupValues?.get(1)
        val summary = when {
            result.getString("verification") != null -> result.getString("verification").orEmpty()
            result.getInt("exit") == 0 && result.getString("command").orEmpty().startsWith("am force-stop ") ->
                getString(R.string.force_stop_accepted)
            backgroundStatus == "ignore" -> getString(R.string.background_restricted)
            "Default mode: allow" in response -> getString(R.string.background_default_allowed)
            else -> ""
        }
        val message = listOf(
            summary,
            getString(R.string.user_exit, result.getInt("user"), result.getInt("exit")),
            result.getString("command").orEmpty(),
            hint, response.take(30_000)
        ).filter { it.isNotBlank() }.joinToString("\n\n")
        val command = result.getString("command").orEmpty()
        val title = when {
            result.getInt("exit") != 0 -> getString(R.string.operation_incomplete)
            command.startsWith("pm disable-user ") && "new state: disabled-user" !in response ->
                getString(R.string.disable_unverified)
            result.containsKey("verified") && !result.getBoolean("verified") -> getString(R.string.change_unverified)
            else -> getString(R.string.operation_result)
        }
        showResult(title, message)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("searchQuery", query.text.toString())
        outState.putInt("scope", scope.selectedItemPosition)
    }

    override fun onResume() {
        super.onResume()
        if (::rootStatus.isInitialized && android.os.SystemClock.elapsedRealtime() - rootCheckedAt > 5_000L) checkRoot()
        if (connectionReady) {
            connect()
            if (!loadingInventory) refreshStaleInventory()
        }
    }

    override fun onDestroy() {
        unregisterReceiver(packageChanges)
        refreshHandler.removeCallbacks(refreshInventory)
        refreshHandler.removeCallbacks(managementTimeout)
        refreshHandler.removeCallbacks(retryManagement)
        Shizuku.removeBinderReceivedListener(received)
        Shizuku.removeBinderDeadListener(dead)
        Shizuku.removeRequestPermissionResultListener(permission)
        if (service != null || binding) runCatching { Shizuku.unbindUserService(args, connection, true) }
        iconWorker.shutdownNow()
        worker.shutdown()
        updateWorker.shutdown()
        rootWorker.shutdown()
        super.onDestroy()
    }
}
