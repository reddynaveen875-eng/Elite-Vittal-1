package com.example.ttdpicker

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

class PickerService : AccessibilityService() {

    companion object {
        @Volatile var instance: PickerService? = null
        @Volatile var onStateChange: (() -> Unit)? = null
        @Volatile var onEngineSnapshot: ((BookingSnapshot) -> Unit)? = null
        private const val BLOCK = 5
    }

    private class Task(
        val kind: Int,
        val pilgrim: Int,
        val slot: Int,
        val value: String,
        val title: String,
        val category: DropdownCategory = DropdownCategory.GENERIC
    )

    private val handler = Handler(Looper.getMainLooper())
    private val bookingEngine by lazy {
        BookingEngine(
            log = { line -> log(line) },
            onStateChanged = { snap -> onEngineSnapshot?.invoke(snap) }
        )
    }
    private val dropdownEngine by lazy {
        DropdownSelectionEngine(
            service = this,
            handler = handler,
            log = { line -> log(line) }
        )
    }

    @Volatile private var running = false
    private var runId = 0
    private var runMode = 4
    private var needBlur = true
    private val dropRetry = HashMap<Int, Int>()
    private val cache = HashMap<Int, AccessibilityNodeInfo>()
    private var appPkg: String? = null
    private var okText = 0
    private var failText = 0
    private var okDrop = 0
    private var failDrop = 0
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PickStore.KEY_TARGET_PKG) applyPackageFilter()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        applyPackageFilter()
        onStateChange?.invoke()
        getSharedPreferences(PickStore.SETTINGS, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(prefsListener)
    }

    private fun applyPackageFilter() {
        val info = serviceInfo ?: return
        val pkgs = PickStore.getTargetPkg(this).split(",").map { it.trim() }.filter { it.isNotEmpty() }
        info.packageNames = if (pkgs.isEmpty()) null else pkgs.toTypedArray()
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !running) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                cache.clear()
                bookingEngine.recordStaleRecovery()
            }
        }
    }

    override fun onInterrupt() {
        emergencyStop("Accessibility interrupted")
    }

    override fun onDestroy() {
        bookingEngine.emergencyStop("Service destroyed")
        getSharedPreferences(PickStore.SETTINGS, Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(prefsListener)
        if (instance === this) instance = null
        onStateChange?.invoke()
        super.onDestroy()
    }

    fun emergencyStop(reason: String = "Stopped by user") {
        running = false
        flowActive = false
        cache.clear()
        dropRetry.clear()
        bookingEngine.emergencyStop(reason)
        toast(reason)
    }

    fun log(line: String) = Report.append(this, fmt.format(Date()) + " " + line)
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun safe(block: () -> Unit) {
        try { block() } catch (e: Exception) {
            log("ERROR ${e.javaClass.simpleName}: ${e.message}")
            finish("Error: ${e.javaClass.simpleName}")
        }
    }

    private fun post(delay: Long, block: () -> Unit) {
        val id = runId
        handler.postDelayed({ if (id == runId && !bookingEngine.isCancelled()) safe(block) }, delay)
    }

    fun run(dismissShade: Boolean, delayMs: Long = 0L, mode: Int = 4) {
        if (running) { toast("Already running"); return }
        val data = FormStore.load(this)
        val cfg = PickStore.toBookingConfig(this)
        Report.clear(this)
        running = true
        flowActive = mode == 5
        runMode = if (mode == 5) 4 else mode
        needBlur = true
        cache.clear()
        dropRetry.clear()
        okText = 0; failText = 0; okDrop = 0; failDrop = 0
        runId++
        val id = runId
        val engineToken = bookingEngine.resetForRun(
            if (cfg.dropTime.isNotBlank()) BookingPhase.WAITING_DROP_TIME else BookingPhase.CALENDAR_SCAN,
            "Starting mode=$mode (${cfg.serviceType})"
        )
        log("RUN start (mode=$mode, service=${cfg.serviceType}, dropTime=${cfg.dropTime.ifBlank { "none" }}, wait=${cfg.waitSeconds}s)")

        var wait = delayMs
        if (dismissShade) {
            if (Build.VERSION.SDK_INT >= 31) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            wait += 900
        }
        handler.postDelayed({
            if (id == runId && running) {
                bookingEngine.update(BookingPhase.ERROR, "Timed out", active = false)
                finish("Timed out")
            }
        }, if (flowActive) 360000L else 240000L)

        post(wait) {
            bookingEngine.armDropTime(
                runToken = engineToken,
                config = cfg,
                onReady = { if (flowActive) beginFlow(data, cfg) else begin(data) },
                onStopped = { reason -> running = false; flowActive = false; finish(reason) }
            )
        }
    }

    fun scan(delayMs: Long) {
        Report.clear(this)
        log("SCAN requested")
        handler.postDelayed({
            safe {
                val root = appRoot()
                if (root == null) log("no app window found") else dumpScreen(root)
                toast("Scan saved. Open Elite Vittal to copy the report")
            }
        }, delayMs)
    }

    private fun finish(msg: String) {
        running = false
        flowActive = false
        bookingEngine.update(BookingPhase.COMPLETED, msg, active = false)
        log("END: $msg")
        toast(msg)
    }

    private fun done() {
        if (imeShowing()) performGlobalAction(GLOBAL_ACTION_BACK)
        val bad = failText + failDrop
        if (flowActive) {
            if (bad > 0) {
                finish("Form filled, but $bad box(es) need a check. See report"); return
            }
            flowFormDone = true
            log("flow: form filled")
            post(400) { flowLoop() }
            return
        }
        var msg = "Done: $okText text boxes, $okDrop menus"
        if (bad > 0) msg += ", $bad need a check (see report)"
        finish(msg)
    }

    private fun begin(data: FormData) {
        val root = appRoot() ?: run { finish("Open the TTD form first"); return }
        appPkg = root.packageName?.toString()
        val (genList, pilList) = scanForm(root)
        val general = genList.size
        val n = pilList.size / BLOCK
        if (pilList.isNotEmpty() && pilList.size % BLOCK != 0) {
            finish("Unexpected form layout (${pilList.size} boxes). Nothing changed.")
            return
        }
        if (general == 0 && n == 0) {
            finish("Open the TTD pilgrim form first"); return
        }
        val tasks = ArrayList<Task>()
        val count = minOf(n, data.pilgrims.size)
        val gNames = listOf("Email", "City", "State", "Country", "Pincode")
        val gVals = listOf(data.email, data.city, data.state, data.country, data.pincode)

        if ((runMode == 4 || runMode == 3) && general >= 5) {
            for (s2 in 0 until 5) {
                val box = genList.getOrNull(s2)
                if (gVals[s2].isNotBlank() && (runMode == 4 || box?.text.isNullOrBlank())) {
                    tasks.add(Task(0, 0, s2, gVals[s2], gNames[s2]))
                }
            }
        }

        for (j in 0 until count) {
            val p = data.pilgrims[j]
            if (runMode != 1) {
                if (p.name.isNotBlank()) tasks.add(Task(1, j, 0, p.name, "P${j + 1} Name"))
                if (p.age.isNotBlank()) tasks.add(Task(1, j, 1, p.age, "P${j + 1} Age"))
                if (p.gender.isNotBlank()) tasks.add(Task(2, j, 2, p.gender, "P${j + 1} Gender", DropdownCategory.GENDER))
                if (p.idType.isNotBlank()) tasks.add(Task(2, j, 3, p.idType, "P${j + 1} Photo ID Proof", DropdownCategory.ID_PROOF))
            }
            if (p.idNumber.isNotBlank()) tasks.add(Task(1, j, 4, p.idNumber, "P${j + 1} Photo ID Number"))
        }

        if (tasks.isEmpty()) {
            if (flowActive) { done(); return }
            finish("Nothing to fill"); return
        }
        bookingEngine.update(BookingPhase.FILLING_FORM, "Filling ${tasks.size} fields")
        cache.clear()
        tasks.forEachIndexed { idx, t ->
            val nd = if (t.kind == 0) genList.getOrNull(t.slot) else pilList.getOrNull(t.pilgrim * BLOCK + t.slot)
            if (nd != null) cache[idx] = nd
        }
        exec(tasks, 0, 0)
    }

    private fun isTappable(r: Rect): Boolean {
        val h = resources.displayMetrics.heightPixels
        return r.height() >= 56 && r.centerY() >= 300 && r.centerY() <= h - 140
    }

    private fun isButtonOnScreen(r: Rect): Boolean {
        val h = resources.displayMetrics.heightPixels
        return r.height() >= 40 && r.centerY() >= 120 && r.centerY() <= h - 10
    }

    private fun imeShowing(): Boolean = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

    private fun next(tasks: List<Task>, i: Int, delay: Long = 25L) {
        post(delay) { exec(tasks, i + 1, 0) }
    }

    private fun exec(tasks: List<Task>, i: Int, attempt: Int) {
        if (i >= tasks.size) { done(); return }
        val t = tasks[i]
        var root: AccessibilityNodeInfo? = null
        var found: AccessibilityNodeInfo? = cache[i]?.let { if (it.refresh()) it else null }
        if (found == null) {
            root = appRoot() ?: run { finish("Lost the form window"); return }
            found = resolve(root, t)
            if (found != null) cache[i] = found
        }
        if (found == null) {
            if (t.kind == 2) failDrop++ else failText++
            next(tasks, i); return
        }
        val r = Rect()
        found.getBoundsInScreen(r)
        val onScreen = isTappable(r)
        if (t.kind == 2) dropdown(tasks, i, attempt, found, r, onScreen)
        else textBox(tasks, i, attempt, found, onScreen)
    }

    private fun textBox(tasks: List<Task>, i: Int, attempt: Int, node: AccessibilityNodeInfo, onScreen: Boolean) {
        val t = tasks[i]
        val isNumber = t.kind == 1 && t.slot == 4
        val cur = node.text?.toString()?.trim() ?: ""
        if (cur.equals(t.value.trim(), ignoreCase = true)) {
            okText++; next(tasks, i); return
        }
        if (isNumber && !node.isEnabled && attempt < 8) {
            post(200) { exec(tasks, i, attempt + 1) }; return
        }
        if (attempt >= 12) {
            failText++; next(tasks, i); return
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t.value)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            okText++
            needBlur = true
            next(tasks, i, 70)
            return
        }
        if (!onScreen) {
            swipeBy(Rect().also { node.getBoundsInScreen(it) }.centerY() < 300)
            post(650) { exec(tasks, i, attempt + 1) }
            return
        }
        post(250) { exec(tasks, i, attempt + 1) }
    }

    private fun dropdown(tasks: List<Task>, i: Int, attempt: Int, node: AccessibilityNodeInfo, r: Rect, onScreen: Boolean) {
        val t = tasks[i]
        if (attempt < 6 && imeShowing()) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            post(400) { exec(tasks, i, attempt + 1) }
            return
        }
        if (!onScreen) {
            if (attempt >= 14) { failDrop++; next(tasks, i); return }
            swipeBy(r.centerY() < 300)
            post(600) { exec(tasks, i, attempt + 1) }
            return
        }
        if (t.slot == 3 && !node.isEnabled && attempt < 10) {
            post(200) { exec(tasks, i, attempt + 1) }
            return
        }
        if (needBlur) {
            needBlur = false
            rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
            post(180) { exec(tasks, i, attempt) }
            return
        }
        dropdownEngine.select(
            rootsProvider = { appRoots() },
            fieldNode = node,
            category = t.category,
            desiredValue = t.value,
            attempt = attempt,
            tapAction = { x, y -> tap(x, y) },
            scrollAction = { back -> swipeBy(back) },
            onComplete = { res ->
                if (res.ok) {
                    okDrop++
                    next(tasks, i, 90)
                } else {
                    val retries = dropRetry[i] ?: 0
                    if (retries < 1) {
                        dropRetry[i] = retries + 1
                        post(240) { exec(tasks, i, attempt + 1) }
                    } else {
                        failDrop++
                        next(tasks, i, 90)
                    }
                }
            }
        )
    }

    private fun resolve(root: AccessibilityNodeInfo, t: Task): AccessibilityNodeInfo? {
        val (gen, pil) = scanForm(root)
        return if (t.kind == 0) gen.getOrNull(t.slot) else pil.getOrNull(t.pilgrim * BLOCK + t.slot)
    }

    private fun isAppPkg(pkg: CharSequence?) =
        pkg != null && pkg != "com.android.systemui" && pkg != packageName && !pkg.toString().contains("launcher")

    private fun appRoot(): AccessibilityNodeInfo? {
        val r = rootInActiveWindow
        if (r != null && isAppPkg(r.packageName)) return r
        for (w in windows) {
            val rr = w.root ?: continue
            if (isAppPkg(rr.packageName)) return rr
        }
        return null
    }

    private fun appRoots(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val r = rootInActiveWindow
        val pkg = appPkg
        if (r != null && isAppPkg(r.packageName) && (pkg == null || r.packageName.toString() == pkg)) out.add(r)
        for (w in windows) {
            val rr = w.root ?: continue
            if (!isAppPkg(rr.packageName)) continue
            if (pkg != null && rr.packageName.toString() != pkg) continue
            if (out.none { it == rr }) out.add(rr)
        }
        return out
    }

    private fun walk(node: AccessibilityNodeInfo, f: (AccessibilityNodeInfo) -> Unit) {
        f(node)
        for (i in 0 until node.childCount) {
            val c = node.getChild(i) ?: continue
            walk(c, f)
        }
    }

    private fun textOf(n: AccessibilityNodeInfo): String? =
        n.text?.toString()?.takeIf { it.isNotBlank() } ?: n.contentDescription?.toString()?.takeIf { it.isNotBlank() }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")

    private fun scanForm(root: AccessibilityNodeInfo): Pair<List<AccessibilityNodeInfo>, List<AccessibilityNodeInfo>> {
        val gen = ArrayList<AccessibilityNodeInfo>()
        val all = ArrayList<AccessibilityNodeInfo>()
        val after = ArrayList<AccessibilityNodeInfo>()
        var state = 0
        var pilgrimSeen = false
        walk(root) { n ->
            val cls = n.className?.toString() ?: ""
            if (cls.endsWith("TextView")) {
                when (norm(n.text?.toString() ?: "")) {
                    "generaldetails" -> state = 1
                    "pilgrimdetails" -> { state = 2; pilgrimSeen = true }
                }
            } else if (cls.endsWith("EditText")) {
                all.add(n)
                if (state == 1) gen.add(n) else if (state == 2) after.add(n)
            }
        }
        if (pilgrimSeen) return Pair(gen, after)
       val a = all.indexOfFirst { Regex("^\\d{1,3}$").matches((it.text?.toString() ?: "").trim()) }
        return Pair(gen, if (a >= 1) all.subList(a - 1, all.size) else emptyList())
    }

    private fun swipeBy(backward: Boolean) {
        cache.clear()
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val yFrom = dm.heightPixels * (if (backward) 0.40f else 0.68f)
        val yTo = dm.heightPixels * (if (backward) 0.68f else 0.40f)
        val p = Path().apply { moveTo(x, yFrom); lineTo(x, yTo) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0L, 550L))
            .build()
        dispatchGesture(g, null, null)
    }

    private fun tap(x: Int, y: Int) {
        val p = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0L, 60L))
            .build()
        dispatchGesture(g, null, null)
    }

    private fun dumpScreen(root: AccessibilityNodeInfo) {
        log("SCREEN package=" + root.packageName)
        var shown = 0
        walk(root) { n ->
            if (shown >= 140) return@walk
            val cls = n.className?.toString() ?: "?"
            val label = textOf(n)?.take(28)
            if (cls.endsWith("EditText") || label != null || n.isClickable) {
                val r = Rect()
                n.getBoundsInScreen(r)
                log("  ${cls.substringAfterLast('.')} ${label ?: ""} [${r.left},${r.top},${r.right},${r.bottom}]")
                shown++
            }
        }
    }

    private var flowActive = false
    private var flowData: FormData? = null
    private var flowConfig: BookingConfig = BookingConfig()
    private var flowStart = 0L
    private var flowDatePicked = false
    private var flowFormDone = false
    private var flowHeaderDone = false
    private var flowRefreshTries = 0
    private var flowClicks = 0
    private var flowFinals = 0
    private var flowClickSig = ""
    private var flowClickAt = 0L

    private val contRe = Regex("^(?:continue|proceed|next|review|checkout|payment options).*", RegexOption.IGNORE_CASE)
    private val finalRe = Regex("^(?:pay now|book now|confirm|confirm booking).*", RegexOption.IGNORE_CASE)
    private val blockRe = Regex("cancel|delete|logout|go back|complete payment|bank|otp|donate", RegexOption.IGNORE_CASE)
    private val captchaRe = Regex("captcha|\botp\b|verification.?code|security.?code", RegexOption.IGNORE_CASE)

    private fun beginFlow(data: FormData, cfg: BookingConfig) {
        val root = appRoot() ?: run { finish("Open TTD booking screen first"); return }
        appPkg = root.packageName?.toString()
        flowData = data
        flowConfig = cfg
        flowStart = System.currentTimeMillis()
        flowDatePicked = false
        flowFormDone = false
        flowHeaderDone = false
        flowRefreshTries = 0
        flowClicks = 0
        flowFinals = 0
        flowClickSig = ""
        flowClickAt = 0L
        flowLoop()
    }

    private fun flowLoop() {
        val data = flowData ?: run { finish("Flow data missing"); return }
        if (System.currentTimeMillis() - flowStart > flowConfig.waitSeconds * 1000L + 180000L) {
            finish("Flow wait window expired"); return
        }
        val root = appRoot() ?: run { finish("Lost TTD app window"); return }
        if (hasQueueOrCaptchaBlocker(root)) {
            bookingEngine.update(BookingPhase.MANUAL_HANDOFF, "CAPTCHA / OTP / queue guard triggered", active = false)
            finish("Manual action required (CAPTCHA / OTP / queue)")
            return
        }

        if (!flowHeaderDone && (flowConfig.temple.isNotBlank() || flowConfig.sevaName.isNotBlank())) {
            flowHeaderDone = true
            bookingEngine.update(BookingPhase.SELECTING_HEADER_DROPDOWNS, "Selecting Temple/Seva header dropdowns")
            val templeNode = if (flowConfig.temple.isNotBlank()) {
                dropdownEngine.findHeaderDropdown(root, DropdownCategory.TEMPLE, listOf("temple", "srivari"))
            } else null
            if (templeNode != null) {
                dropdownEngine.select(
                    rootsProvider = { appRoots() },
                    fieldNode = templeNode,
                    category = DropdownCategory.TEMPLE,
                    desiredValue = flowConfig.temple,
                    tapAction = { x, y -> tap(x, y) },
                    scrollAction = { b -> swipeBy(b) },
                    onComplete = { post(300) { flowLoop() } }
                )
                return
            }
        }

        val days = dayCells(root)
        if (!flowDatePicked && days.map { it.second }.toSet().size >= 20) {
            calendarStepWithRetry(root, days); return
        }

        val (_, pil) = scanForm(root)
        if (!flowFormDone && pil.size >= BLOCK && pil.size % BLOCK == 0) {
            flowFormDone = true
            begin(data)
            return
        }

        val fin = findButton(root, finalRe)
        if (fin != null) {
            if (!flowConfig.pressPay) {
                bookingEngine.update(BookingPhase.REVIEW_GATE, "Review gate reached", active = false)
                finish("Reached final step. Review and press manually")
                return
            }
            if (flowFinals < 1) {
                flowFinals++
                val r = Rect(); fin.getBoundsInScreen(r)
                tap(r.centerX(), r.centerY())
                finish("Final action pressed once; complete payment manually")
            }
            return
        }

        val cont = findButton(root, contRe)
        if (cont != null && cont.isEnabled) {
            val sig = pageSig(root)
            val now = System.currentTimeMillis()
            if (flowClickSig == sig && now - flowClickAt < 4500L) {
                post(flowConfig.effectivePollDelayMs()) { flowLoop() }
                return
            }
            if (flowClicks < 8) {
                flowClicks++
                flowClickSig = sig
                flowClickAt = now
                val r = Rect(); cont.getBoundsInScreen(r)
                if (isButtonOnScreen(r)) tap(r.centerX(), r.centerY()) else swipeBy(false)
                post(900) { flowLoop() }
                return
            }
        }
        post(flowConfig.effectivePollDelayMs()) { flowLoop() }
    }

    private fun calendarStepWithRetry(root: AccessibilityNodeInfo, days: List<Pair<AccessibilityNodeInfo, Int>>) {
        val wantDay = parseDay(flowConfig.bookingDate)
        if (wantDay == null) {
            finish("Calendar visible; set Date to book (dd/mm/yyyy)")
            return
        }
        val cell = days.firstOrNull { it.second == wantDay }?.first
        val deadlineMs = flowStart + flowConfig.waitSeconds * 1000L
        if (cell == null || !cell.isEnabled) {
            if (System.currentTimeMillis() < deadlineMs) {
                flowRefreshTries++
                bookingEngine.recordRefreshAttempt(flowRefreshTries, "Refreshing calendar for day $wantDay")
                val refreshBtn = findRefreshButton(root)
                if (refreshBtn != null) {
                    val rb = Rect(); refreshBtn.getBoundsInScreen(rb)
                    tap(rb.centerX(), rb.centerY())
                }
                post(Random.nextLong(1100L, 1801L)) { flowLoop() }
                return
            }
            finish("Timed out waiting for calendar day $wantDay"); return
        }
        val r = Rect(); cell.getBoundsInScreen(r)
        tap(r.centerX(), r.centerY())
        flowDatePicked = true
        post(750) { flowLoop() }
    }

    private fun findRefreshButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        walk(root) { n ->
            if (found != null) return@walk
            val txt = (textOf(n) ?: "").trim()
            if (n.isClickable && txt.equals("refresh", ignoreCase = true)) found = n
        }
        return found
    }

    private fun parseDay(raw: String): Int? =
    Regex("^\\s*(\\d{1,2})[/.\\-]\\d{1,2}[/.\\-]\\d{4}\\s*$").find(raw)?.groupValues?.get(1)?.toIntOrNull()   
    private fun dayCells(root: AccessibilityNodeInfo): List<Pair<AccessibilityNodeInfo, Int>> {
        val out = ArrayList<Pair<AccessibilityNodeInfo, Int>>()
        walk(root) { n ->
            val cls = n.className?.toString() ?: ""
            val t = textOf(n)?.trim() ?: return@walk
            if (!cls.endsWith("EditText") && t.length <= 2 && t.all { it.isDigit() }) {
                val d = t.toInt()
                if (d in 1..31) out.add(Pair(n, d))
            }
        }
        return out
    }

    private fun findButton(root: AccessibilityNodeInfo, re: Regex): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        walk(root) { n ->
            if (found != null) return@walk
            val cls = n.className?.toString() ?: ""
            if (!n.isClickable && !cls.endsWith("Button")) return@walk
            val l = (textOf(n) ?: "").lowercase().trim()
            if (l.isNotEmpty() && l.length < 40 && re.matches(l) && !blockRe.containsMatchIn(l)) found = n
        }
        return found
    }

    private fun hasQueueOrCaptchaBlocker(root: AccessibilityNodeInfo): Boolean {
        var hit = false
        walk(root) { n ->
            if (hit) return@walk
            val t = textOf(n) ?: return@walk
            if (captchaRe.containsMatchIn(t)) hit = true
        }
        return hit
    }

    private fun pageSig(root: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        var c = 0
        walk(root) { n ->
            if (c < 8) {
                val t = textOf(n)
                if (!t.isNullOrBlank()) { sb.append(t.take(24)).append('|'); c++ }
            }
        }
        return sb.toString()
    }
}
