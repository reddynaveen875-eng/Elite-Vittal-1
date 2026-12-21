package com.example.ttdpicker

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.provider.Settings
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

data class Pilgrim(
    val name: String,
    val age: String,
    val gender: String,
    val idType: String,
    val idNumber: String
)

data class FormData(
    val email: String,
    val city: String,
    val state: String,
    val country: String,
    val pincode: String,
    val pilgrims: List<Pilgrim>
)

data class Snippet(val label: String, val value: String)

object FormStore {
    private const val PREFS = "form_v3"
    private const val KEY = "data"

    fun defaults() = FormData(
        email = "reddynaveen875@gmail.com",
        city = "Guntur",
        state = "Andhra Pradesh",
        country = "India",
        pincode = "522401",
        pilgrims = listOf(
            Pilgrim("Naveen Reddy", "27", "Male", "Aadhaar Card", ""),
            Pilgrim("arjun", "25", "Male", "Aadhaar Card", "")
        )
    )

    fun toJson(d: FormData): String {
        val a = JSONArray()
        d.pilgrims.forEach {
            a.put(
                JSONObject().put("name", it.name).put("age", it.age).put("gender", it.gender)
                    .put("idType", it.idType).put("idNumber", it.idNumber)
            )
        }
        return JSONObject().put("email", d.email).put("city", d.city).put("state", d.state)
            .put("country", d.country).put("pincode", d.pincode).put("pilgrims", a).toString()
    }

    fun fromJson(raw: String): FormData? = try {
        val o = JSONObject(raw)
        val a = o.getJSONArray("pilgrims")
        FormData(
            o.optString("email"), o.optString("city"), o.optString("state"),
            o.optString("country"), o.optString("pincode"),
            (0 until a.length()).map {
                val p = a.getJSONObject(it)
                Pilgrim(p.optString("name"), p.optString("age"), p.optString("gender"), p.optString("idType"), p.optString("idNumber"))
            }
        )
    } catch (_: Exception) {
        null
    }

    fun load(ctx: Context): FormData {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return defaults()
        return fromJson(raw) ?: defaults()
    }

    fun save(ctx: Context, d: FormData) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, toJson(d)).apply()
    }

    fun toSnippets(ctx: Context): List<Snippet> {
        val d = load(ctx)
        val out = ArrayList<Snippet>()
        out.add(Snippet("Email", d.email))
        out.add(Snippet("City", d.city))
        out.add(Snippet("State", d.state))
        out.add(Snippet("Country", d.country))
        out.add(Snippet("Pincode", d.pincode))
        d.pilgrims.forEachIndexed { i, p ->
            val n = i + 1
            out.add(Snippet("Pilgrim $n Name", p.name))
            out.add(Snippet("Pilgrim $n Age", p.age))
            out.add(Snippet("Pilgrim $n Gender", p.gender))
            out.add(Snippet("Pilgrim $n Photo ID Type", p.idType))
            out.add(Snippet("Pilgrim $n Photo ID Number", p.idNumber))
        }
        return out
    }
}

object PickStore {
    const val SETTINGS = "settings"
    const val KEY_TARGET_PKG = "target_pkg"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)

    fun getTargetPkg(ctx: Context): String = prefs(ctx).getString(KEY_TARGET_PKG, "") ?: ""
    fun setTargetPkg(ctx: Context, v: String) = prefs(ctx).edit().putString(KEY_TARGET_PKG, v.trim()).apply()

    fun getBookingDate(ctx: Context): String = prefs(ctx).getString("booking_date", "") ?: ""
    fun setBookingDate(ctx: Context, v: String) = prefs(ctx).edit().putString("booking_date", v.trim()).apply()

    fun getTickets(ctx: Context): String = prefs(ctx).getString("tickets", "") ?: ""
    fun setTickets(ctx: Context, v: String) = prefs(ctx).edit().putString("tickets", v.trim()).apply()

    fun getSevaPref(ctx: Context): String = prefs(ctx).getString("seva_pref", "") ?: ""
    fun setSevaPref(ctx: Context, v: String) = prefs(ctx).edit().putString("seva_pref", v.trim()).apply()

    fun getPressPay(ctx: Context): Boolean = prefs(ctx).getBoolean("press_pay", false)
    fun setPressPay(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("press_pay", v).apply()

    fun getServiceType(ctx: Context): String = prefs(ctx).getString("service_type", "darshan") ?: "darshan"
    fun setServiceType(ctx: Context, v: String) = prefs(ctx).edit().putString("service_type", v.trim()).apply()

    fun getDropTime(ctx: Context): String = prefs(ctx).getString("drop_time", "") ?: ""
    fun setDropTime(ctx: Context, v: String) = prefs(ctx).edit().putString("drop_time", v.trim()).apply()

    fun getWaitSeconds(ctx: Context): Int = prefs(ctx).getInt("wait_seconds", 120).coerceIn(10, 600)
    fun setWaitSeconds(ctx: Context, v: Int) = prefs(ctx).edit().putInt("wait_seconds", v.coerceIn(10, 600)).apply()

    fun getSkipTimer(ctx: Context): Boolean = prefs(ctx).getBoolean("skip_timer", true)
    fun setSkipTimer(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("skip_timer", v).apply()

    fun getFinalGate(ctx: Context): Boolean = prefs(ctx).getBoolean("final_gate", true)
    fun setFinalGate(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("final_gate", v).apply()

    fun getTemple(ctx: Context): String = prefs(ctx).getString("temple", "") ?: ""
    fun setTemple(ctx: Context, v: String) = prefs(ctx).edit().putString("temple", v.trim()).apply()

    fun getPace(ctx: Context): QuotaPace = runCatching {
        QuotaPace.valueOf(prefs(ctx).getString("pace", "AUTO") ?: "AUTO")
    }.getOrDefault(QuotaPace.AUTO)

    fun setPace(ctx: Context, v: QuotaPace) = prefs(ctx).edit().putString("pace", v.name).apply()

    fun toBookingConfig(ctx: Context): BookingConfig = BookingConfig(
        serviceType = getServiceType(ctx),
        dropTime = getDropTime(ctx),
        waitSeconds = getWaitSeconds(ctx),
        skipTimer = getSkipTimer(ctx),
        pace = getPace(ctx),
        finalGate = getFinalGate(ctx),
        pressPay = getPressPay(ctx),
        temple = getTemple(ctx),
        sevaName = getSevaPref(ctx),
        bookingDate = getBookingDate(ctx),
        tickets = getTickets(ctx),
        slotFilter = getSevaPref(ctx)
    )
}

object Report {
    private const val PREFS = "report"
    private const val KEY = "text"

    fun get(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, "").apply()
    }

    fun append(ctx: Context, line: String) {
        var n = get(ctx) + line + "\n"
        if (n.length > 16000) n = n.takeLast(16000)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, n).apply()
    }
}

object ClipUtil {
    fun copy(ctx: Context, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("TTD detail", text)
        if (Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
    }
}

object A11y {
    const val GRANT_COMMAND = "adb shell pm grant com.example.ttdpicker android.permission.WRITE_SECURE_SETTINGS"

    fun canWriteSecure(ctx: Context): Boolean =
        ctx.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun enable(ctx: Context): Boolean {
        if (!canWriteSecure(ctx)) return false
        return try {
            val cn = ComponentName(ctx, "com.example.ttdpicker.PickerService").flattenToString()
            val cur = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            val list = cur.split(":").filter { it.isNotEmpty() }
            if (!list.contains(cn)) {
                Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (list + cn).joinToString(":"))
            }
            Settings.Secure.putInt(ctx.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun runWhenReady(ctx: Context, dismissShade: Boolean, mode: Int): Boolean {
        PickerService.instance?.let {
            it.run(dismissShade, 0L, mode)
            return true
        }
        if (!enable(ctx)) return false
        val h = Handler(Looper.getMainLooper())
        var tries = 0
        val r = object : Runnable {
            override fun run() {
                val svc = PickerService.instance
                if (svc != null) svc.run(dismissShade, 0L, mode)
                else if (++tries < 25) h.postDelayed(this, 200L)
                else Toast.makeText(ctx, "Accessibility did not start", Toast.LENGTH_LONG).show()
            }
        }
        h.postDelayed(r, 300L)
        return true
    }

    fun openSettings(ctx: Context) {
        try {
            val cn = ComponentName(ctx, "com.example.ttdpicker.PickerService").flattenToString()
            ctx.startActivity(
                Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                    .putExtra("android.intent.extra.COMPONENT_NAME", cn)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
