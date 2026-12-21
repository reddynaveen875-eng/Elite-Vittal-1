package com.example.ttdpicker

import android.Manifest
import android.app.Activity
import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.autofill.AutofillManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private class PRow(
        val title: TextView,
        val name: EditText,
        val age: EditText,
        val gender: EditText,
        val idType: EditText,
        val idNumber: EditText
    )

    private lateinit var statusTv: TextView
    private lateinit var reportTv: TextView
    private lateinit var pkgEt: EditText
    private lateinit var dateEt: EditText
    private lateinit var ticketsEt: EditText
    private lateinit var sevaEt: EditText
    private lateinit var templeEt: EditText
    private lateinit var dropTimeEt: EditText
    private lateinit var waitSecEt: EditText
    private lateinit var payCb: CheckBox
    private lateinit var pilgrimBox: LinearLayout
    private val general = mutableListOf<EditText>()
    private val prows = mutableListOf<PRow>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { clipToPadding = false }
        scroll.addView(col, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(scroll)
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
                top = i.top; bottom = i.bottom
            } else {
                @Suppress("DEPRECATION") top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION") bottom = insets.systemWindowInsetBottom
            }
            col.setPadding(dp(16), top + dp(12), dp(16), bottom + dp(24))
            insets
        }

        val data = FormStore.load(this)
        val gray = 0xFF777777.toInt()

        col.addView(tv("Elite Vittal", 22f, bold = true))
        col.addView(tv("TTD booking helper with BookingEngine, DropdownSelectionEngine, drop-time stagger, and calendar refresh/retry.", 13f, color = 0xFF555555.toInt()))
        statusTv = tv("", 14f)
        col.addView(statusTv)

        col.addView(tv("Setup (once)", 16f, bold = true).apply { setPadding(0, dp(12), 0, dp(2)) })
        col.addView(btn("1. Use as Autofill service") {
            startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:$packageName")))
        })
        col.addView(btn("2. Allow display over other apps") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        col.addView(btn("3. Start floating button") { startBubble() })
        col.addView(btn("Stop floating button") {
            stopService(Intent(this, FloatingBubbleService::class.java))
            statusTv.postDelayed({ refreshStatus() }, 300)
        })
        col.addView(btn("4. Turn on accessibility") {
            if (A11y.enable(this)) {
                Toast.makeText(this, "Accessibility ON", Toast.LENGTH_SHORT).show()
                statusTv.postDelayed({ refreshStatus() }, 900)
            } else {
                A11y.openSettings(this)
            }
        })
        col.addView(tv("If the switch is greyed out: Settings -> Apps -> Elite Vittal -> ⋮ -> Allow restricted settings.", 12f, color = gray))
        col.addView(btn("Copy the one-time ADB command") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("command", A11y.GRANT_COMMAND))
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
        })
        col.addView(btn("Add Quick Settings tile") { addTile() })
        col.addView(btn("Emergency Stop") {
            PickerService.instance?.emergencyStop("Stopped from Elite Vittal")
                ?: Toast.makeText(this, "Service is not running", Toast.LENGTH_SHORT).show()
        })

        col.addView(tv("Full flow settings", 18f, bold = true).apply { setPadding(0, dp(20), 0, dp(2)) })
        dropTimeEt = edit("Target drop time 24h HH:MM:SS (optional)", PickStore.getDropTime(this))
        col.addView(dropTimeEt)
        waitSecEt = edit("Calendar refresh wait seconds (default 120)", PickStore.getWaitSeconds(this).toString()).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        col.addView(waitSecEt)
        templeEt = edit("Temple header dropdown (optional)", PickStore.getTemple(this))
        col.addView(templeEt)
        dateEt = edit("Date to book dd/mm/yyyy", PickStore.getBookingDate(this)).apply {
            inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE
        }
        col.addView(dateEt)
        ticketsEt = edit("Number of tickets / persons", PickStore.getTickets(this)).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        col.addView(ticketsEt)
        sevaEt = edit("Seva / slot preference", PickStore.getSevaPref(this))
        col.addView(sevaEt)
        payCb = CheckBox(this).apply {
            text = "Allow pressing final Review button once (Pay Now / Book Now / Confirm). Bank/OTP/CAPTCHA stay manual."
            textSize = 12f
            isChecked = PickStore.getPressPay(this@MainActivity)
        }
        col.addView(payCb)

        col.addView(tv("General details", 18f, bold = true).apply { setPadding(0, dp(20), 0, dp(2)) })
        general.add(edit("Email", data.email))
        general.add(edit("City", data.city))
        general.add(edit("State", data.state))
        general.add(edit("Country", data.country))
        general.add(edit("Pincode", data.pincode))
        general.forEach { col.addView(it) }

        col.addView(tv("Pilgrims", 18f, bold = true).apply { setPadding(0, dp(20), 0, dp(2)) })
        pilgrimBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(pilgrimBox)
        data.pilgrims.forEach { addPilgrim(it) }
        col.addView(btn("+ Add pilgrim") { addPilgrim(Pilgrim("", "", "Male", "Aadhaar Card", "")) })
        col.addView(btn("Save") { saveAll(true) })

        col.addView(tv("Log & diagnostics", 16f, bold = true).apply { setPadding(0, dp(20), 0, dp(2)) })
        col.addView(btn("Scan open screen in 15s") {
            val svc = PickerService.instance
            if (svc == null) Toast.makeText(this, "Turn on accessibility first", Toast.LENGTH_LONG).show()
            else { svc.scan(15000L); moveTaskToBack(true) }
        })
        reportTv = tv("", 10f, color = 0xFF333333.toInt()).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        col.addView(reportTv)
        col.addView(btn("Copy report") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("report", Report.get(this)))
            Toast.makeText(this, "Report copied", Toast.LENGTH_SHORT).show()
        })

        col.addView(tv("Limit to one app (optional)", 14f, bold = true).apply { setPadding(0, dp(16), 0, dp(2)) })
        pkgEt = edit("App package name (empty = any app)", PickStore.getTargetPkg(this))
        col.addView(pkgEt)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        val rep = Report.get(this)
        reportTv.text = if (rep.isBlank()) "(no report yet)" else rep
    }

    override fun onPause() {
        super.onPause()
        saveAll(false)
    }

    private fun refreshStatus() {
        val afm = getSystemService(AutofillManager::class.java)
        statusTv.text = "Autofill service: " + (if (afm != null && afm.hasEnabledAutofillServices()) "ON" else "OFF") +
            "\nDisplay over other apps: " + (if (Settings.canDrawOverlays(this)) "ON" else "OFF") +
            "\nFloating button: " + (if (FloatingBubbleService.running) "SHOWING" else "stopped") +
            "\nAccessibility: " + (if (PickerService.instance != null) "ON" else "OFF") +
            "\nOne-tap switch: " + (if (A11y.canWriteSecure(this)) "READY" else "needs ADB command")
    }

    private fun startBubble() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow Display over other apps first", Toast.LENGTH_LONG).show(); return
        }
        saveAll(false)
        startForegroundService(Intent(this, FloatingBubbleService::class.java))
        statusTv.postDelayed({ refreshStatus() }, 500)
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            val sbm = getSystemService(StatusBarManager::class.java)
            sbm.requestAddTileService(
                ComponentName(this, PickerTileService::class.java),
                "Elite Vittal Fill",
                Icon.createWithResource(this, android.R.drawable.ic_menu_edit),
                mainExecutor
            ) { }
        }
    }

    private fun saveAll(showToast: Boolean) {
        if (general.size < 5) return
        val pilgrims = prows.map {
            Pilgrim(
                it.name.text.toString().trim(), it.age.text.toString().trim(),
                it.gender.text.toString().trim(), it.idType.text.toString().trim(),
                it.idNumber.text.toString().trim()
            )
        }.filter { it.name.isNotEmpty() || it.age.isNotEmpty() || it.idNumber.isNotEmpty() }
        FormStore.save(
            this,
            FormData(
                general[0].text.toString().trim(), general[1].text.toString().trim(),
                general[2].text.toString().trim(), general[3].text.toString().trim(),
                general[4].text.toString().trim(), pilgrims
            )
        )
        PickStore.setTargetPkg(this, pkgEt.text.toString())
        PickStore.setBookingDate(this, dateEt.text.toString())
        PickStore.setTickets(this, ticketsEt.text.toString())
        PickStore.setSevaPref(this, sevaEt.text.toString())
        PickStore.setTemple(this, templeEt.text.toString())
        PickStore.setDropTime(this, dropTimeEt.text.toString())
        PickStore.setWaitSeconds(this, waitSecEt.text.toString().trim().toIntOrNull() ?: 120)
        PickStore.setPressPay(this, payCb.isChecked)
        if (showToast) Toast.makeText(this, "Saved on this phone", Toast.LENGTH_SHORT).show()
    }

    private fun renumber() {
        prows.forEachIndexed { i, r -> r.title.text = "Pilgrim ${i + 1}" }
    }

    private fun addPilgrim(p: Pilgrim) {
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, dp(4)) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = tv("", 15f, bold = true)
        head.addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val name = edit("Name", p.name)
        val age = edit("Age", p.age).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val gender = edit("Gender (Male / Female / Transgender)", p.gender)
        val idType = edit("Photo ID Proof (Aadhaar Card / Passport)", p.idType)
        val idNumber = edit("Photo ID Number", p.idNumber)
        val row = PRow(title, name, age, gender, idType, idNumber)
        head.addView(TextView(this).apply {
            text = "X"; textSize = 18f; setPadding(dp(14), dp(6), dp(6), dp(6))
            setOnClickListener { pilgrimBox.removeView(card); prows.remove(row); renumber() }
        })
        card.addView(head)
        listOf(name, age, gender, idType, idNumber).forEach { card.addView(it) }
        prows.add(row)
        pilgrimBox.addView(card)
        renumber()
    }

    private fun edit(hint: String, text: String) = EditText(this).apply {
        this.hint = hint
        setText(text)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }

    private fun tv(text: String, size: Float, bold: Boolean = false, color: Int = 0xFF222222.toInt()) =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun btn(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text; isAllCaps = false; setOnClickListener { onClick() }
    }
}
