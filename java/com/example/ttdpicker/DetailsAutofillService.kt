package com.example.ttdpicker

import android.app.assist.AssistStructure
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import kotlin.math.max

class DetailsAutofillService : AutofillService() {

    private class Field(
        val id: AutofillId,
        val text: String,
        val focused: Boolean,
        val options: List<String>?,
        val category: String?,
        val explicitIndex: Int?,
        val enabled: Boolean
    ) {
        var rank: Int = 0
    }

    private val personCats = setOf("name", "age", "gender", "idtype", "idnumber")

    private val categories = linkedMapOf(
        "idnumber" to listOf("idnumber", "id number", "id no", "photo id number", "aadhaar number", "aadhar number", "passport number", "document number"),
        "idtype" to listOf("idtype", "id type", "photo id type", "document type", "idproof", "id proof"),
        "email" to listOf("email", "e-mail", "mail"),
        "pincode" to listOf("pincode", "pin code", "zip", "postal", "postcode"),
        "city" to listOf("city", "town", "district"),
        "state" to listOf("state", "province"),
        "country" to listOf("country", "nation"),
        "age" to listOf("age"),
        "gender" to listOf("gender", "sex"),
        "phone" to listOf("phone", "mobile", "contact"),
        "name" to listOf("name")
    )

    private fun category(text: String): String? {
        val t = text.lowercase()
        for ((cat, words) in categories) if (words.any { t.contains(it) }) return cat
        return null
    }

    private fun categoryFromOptions(opts: List<String>): String? {
        val l = opts.map { it.lowercase() }
        return when {
            l.any { it == "male" || it == "female" } -> "gender"
            l.any { it.contains("aadhaar") || it.contains("aadhar") || it.contains("passport") || it.contains("voter") || it.contains("driving") || it.contains("pan card") } -> "idtype"
            l.any { it == "india" } -> "country"
            l.any { it.contains("andhra pradesh") || it.contains("tamil nadu") || it.contains("karnataka") } -> "state"
            else -> null
        }
    }

    private fun personIndex(text: String): Int? =
        Regex("(pilgrim|passenger|devotee|traveller|traveler|person|p)\s*[_-]?\s*(\d)", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(2)?.toIntOrNull()

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")

    private fun lev(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }

    private fun optionIndex(options: List<String>, value: String): Int {
        val v = norm(value)
        if (v.isEmpty()) return -1
        val vTokens = value.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        var best = -1
        var bestScore = 0
        options.forEachIndexed { i, o ->
            val n = norm(o)
            if (n.isEmpty()) return@forEachIndexed
            if (v == "male" && (n.contains("female") || n.contains("transgender"))) return@forEachIndexed
            val oTokens = o.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
            val sc = when {
                n == v -> 100
                n.startsWith(v) || v.startsWith(n) -> 85
                vTokens.isNotEmpty() && vTokens.all { it in oTokens } -> 70
                else -> {
                    val ratio = 1.0 - lev(n, v).toDouble() / max(n.length, v.length)
                    if (ratio >= 0.7) (ratio * 60).toInt() else 0
                }
            }
            if (sc > bestScore) { bestScore = sc; best = i }
        }
        return if (bestScore >= 50) best else -1
    }

    private fun valueFor(f: Field, s: Snippet): AutofillValue? {
        val opts = f.options
        if (opts != null) {
            val i = optionIndex(opts, s.value)
            return if (i >= 0) AutofillValue.forList(i) else null
        }
        return AutofillValue.forText(s.value)
    }

    private fun score(f: Field, s: Snippet): Int {
        val sc = category(s.label)
        val fc = f.category
        if (fc != null && sc != null) {
            if (fc != sc) return 0
            var v = 10
            val si = personIndex(s.label)
            val fi = f.explicitIndex ?: (if (f.rank > 0) f.rank else null)
            if (si != null && fi != null) v += if (si == fi) 5 else -100
            else if (si != null) v -= si
            return v
        }
        if (fc == null && sc == null && f.options == null) {
            val tokens = s.label.lowercase().split(Regex("\W+")).filter { it.length > 2 }
            if (tokens.isNotEmpty() && tokens.all { f.text.lowercase().contains(it) }) return 6
        }
        return 0
    }

    private fun display(s: Snippet): String =
        if (s.label.contains("number", ignoreCase = true) && s.value.length > 4)
            s.label + ": **** " + s.value.takeLast(4)
        else s.label + ": " + s.value

    private fun collect(node: AssistStructure.ViewNode, out: MutableList<Field>) {
        val id = node.autofillId
        val type = node.autofillType
        if (id != null && node.visibility == View.VISIBLE &&
            (type == View.AUTOFILL_TYPE_TEXT || type == View.AUTOFILL_TYPE_LIST)
        ) {
            val parts = mutableListOf<String>()
            node.autofillHints?.let { parts.addAll(it) }
            node.idEntry?.let { parts.add(it) }
            node.hint?.let { parts.add(it.toString()) }
            node.contentDescription?.let { parts.add(it.toString()) }
            node.htmlInfo?.attributes?.forEach { p ->
                val k = p.first ?: ""
                if (k == "name" || k == "id" || k == "placeholder" || k == "aria-label" || k == "label" || k == "autocomplete") {
                    p.second?.let { parts.add(it) }
                }
            }
            val opts: List<String>? =
                if (type == View.AUTOFILL_TYPE_LIST) node.autofillOptions?.map { it.toString() } else null
            val text = parts.joinToString(" ")
            val cat = category(text) ?: opts?.let { categoryFromOptions(it) }
            out.add(Field(id, text, node.isFocused, opts, cat, personIndex(text), node.isEnabled))
        }
        for (i in 0 until node.childCount) collect(node.getChildAt(i), out)
    }

    private fun pres(text: String): RemoteViews =
        RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, text)
        }

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.last().structure
        if (structure.activityComponent?.packageName == packageName) {
            callback.onSuccess(null); return
        }
        val fields = mutableListOf<Field>()
        for (i in 0 until structure.windowNodeCount) collect(structure.getWindowNodeAt(i).rootViewNode, fields)
        val items = FormStore.toSnippets(this).filter { it.value.isNotBlank() }
        if (fields.isEmpty() || items.isEmpty()) {
            callback.onSuccess(null); return
        }

        val counters = HashMap<String, Int>()
        for (f in fields) {
            val c = f.category ?: continue
            if (c in personCats && f.explicitIndex == null) {
                val n = (counters[c] ?: 0) + 1
                counters[c] = n
                f.rank = n
            }
        }

        val focused = fields.firstOrNull { it.focused } ?: fields.first()
        if (focused.options == null && (focused.category == "gender" || focused.category == "idtype")) {
            callback.onSuccess(null); return
        }
        val ft = focused.text.lowercase()
        if (ft.contains("password") || ft.contains("passwd") || ft.contains("pwd")) {
            callback.onSuccess(null); return
        }

        val response = FillResponse.Builder()
        var count = 0
        val matched = LinkedHashMap<AutofillId, AutofillValue>()
        val idNumbers = LinkedHashMap<AutofillId, AutofillValue>()
        for (f in fields) {
            if (!f.enabled) continue
            if (f.options == null && (f.category == "gender" || f.category == "idtype")) continue
            val best = items.filter { score(f, it) > 0 && valueFor(f, it) != null }.maxByOrNull { score(f, it) } ?: continue
            val v = valueFor(f, best)!!
            matched[f.id] = v
            if (f.category == "idnumber") idNumbers[f.id] = v
        }
        if (focused.category == "idnumber" && idNumbers.size >= 2) {
            val b = Dataset.Builder(pres("Fill all Photo ID numbers (${idNumbers.size})"))
            idNumbers.forEach { (id, v) -> b.setValue(id, v) }
            response.addDataset(b.build()); count++
        }
        if (matched.size >= 2) {
            val b = Dataset.Builder(pres("Fill form with saved details (${matched.size} fields)"))
            matched.forEach { (id, v) -> b.setValue(id, v) }
            response.addDataset(b.build()); count++
        }

        val ordered = items.sortedByDescending { score(focused, it) }
        val candidates = if (focused.options != null)
            ordered.filter { score(focused, it) > 0 && valueFor(focused, it) != null }.take(3)
        else ordered.take(20)
        candidates.forEach { s ->
            val v = valueFor(focused, s) ?: return@forEach
            response.addDataset(Dataset.Builder(pres(display(s))).setValue(focused.id, v).build())
            count++
        }

        if (count == 0) callback.onSuccess(null) else callback.onSuccess(response.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }
}
