package com.example.ttdpicker

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs
import kotlin.math.max

/**
 * Android-native Dropdown Selection Engine adapted from GARUDA v24.1 exact-matching rules.
 * Supports:
 *  - Native Android Spinner / AdapterView
 *  - AutoCompleteTextView / editable dropdowns
 *  - WebView accessibility nodes
 *  - Custom popup/list selectors & stacked header dropdowns (Temple, Seva, Category, Spouse)
 *
 * Strict exact-first matching: "Male" will never match "Female".
 */
class DropdownSelectionEngine(
    private val service: AccessibilityService,
    private val handler: Handler,
    private val log: (String) -> Unit
) {
    data class Result(val ok: Boolean, val reason: String)

    fun normalize(s: String): String =
        s.lowercase().replace(Regex("[^a-z0-9]"), "")

    fun matchScore(candidate: String, target: String): Int {
        val c = normalize(candidate)
        val t = normalize(target)
        if (c.isEmpty() || t.isEmpty()) return 0
        if (t == "male" && (c.contains("female") || c.contains("transgender"))) return 0
        if (t == "female" && (c == "male" || c.startsWith("male"))) return 0
        if (c == t) return 100
        if (c.startsWith(t) && c.length <= t.length + 4) return 85
        val cTokens = candidate.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        val tTokens = target.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        if (tTokens.isNotEmpty() && tTokens.all { it in cTokens }) return 72
        val dist = levenshtein(c, t)
        val ratio = 1.0 - dist.toDouble() / max(c.length, t.length)
        return if (ratio >= 0.78) (ratio * 60).toInt() else 0
    }

    private fun levenshtein(a: String, b: String): Int {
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

    fun findHeaderDropdown(
        root: AccessibilityNodeInfo,
        category: DropdownCategory,
        keywords: List<String>
    ): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0
        walk(root) { node ->
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.height() < 32 || r.width() < 60) return@walk
            val cls = node.className?.toString() ?: ""
            val isControl = cls.endsWith("Spinner") ||
                cls.endsWith("AutoCompleteTextView") ||
                cls.contains("Dropdown", ignoreCase = true) ||
                node.isClickable
            if (!isControl) return@walk

            val ownText = (node.text?.toString() ?: "") + " " + (node.contentDescription?.toString() ?: "")
            val normOwn = normalize(ownText)
            var score = 0
            for (kw in keywords) {
                val nk = normalize(kw)
                if (nk.isNotEmpty() && normOwn.contains(nk)) score += 60
            }
            if (category == DropdownCategory.TEMPLE && normOwn.contains("temple")) score += 40
            if (category == DropdownCategory.SEVA && normOwn.contains("seva")) score += 40
            if (cls.endsWith("Spinner")) score += 20
            if (score > bestScore) {
                bestScore = score
                best = node
            }
        }
        return if (bestScore >= 40) best else null
    }

    fun select(
        rootsProvider: () -> List<AccessibilityNodeInfo>,
        fieldNode: AccessibilityNodeInfo,
        category: DropdownCategory,
        desiredValue: String,
        attempt: Int = 0,
        tapAction: (Int, Int) -> Unit,
        scrollAction: (Boolean) -> Unit,
        onComplete: (Result) -> Unit
    ) {
        val want = desiredValue.trim()
        if (want.isEmpty()) {
            onComplete(Result(true, "skipped empty"))
            return
        }
        if (!fieldNode.refresh()) {
            onComplete(Result(false, "stale dropdown node"))
            return
        }
        val currentText = (fieldNode.text?.toString() ?: fieldNode.contentDescription?.toString() ?: "").trim()
        if (matchScore(currentText, want) == 100) {
            onComplete(Result(true, "already selected: $currentText"))
            return
        }

        val fieldRect = Rect()
        fieldNode.getBoundsInScreen(fieldRect)
        if (attempt == 0) {
            if (!fieldNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                tapAction(fieldRect.centerX(), fieldRect.centerY())
            }
            handler.postDelayed({
                inspectAndPick(rootsProvider, fieldNode, fieldRect, category, want, 0, tapAction, scrollAction, onComplete)
            }, 280L)
            return
        }

        tapAction(fieldRect.centerX(), fieldRect.centerY())
        handler.postDelayed({
            inspectAndPick(rootsProvider, fieldNode, fieldRect, category, want, attempt, tapAction, scrollAction, onComplete)
        }, 320L)
    }

    private fun inspectAndPick(
        rootsProvider: () -> List<AccessibilityNodeInfo>,
        fieldNode: AccessibilityNodeInfo,
        fieldRect: Rect,
        category: DropdownCategory,
        want: String,
        attempt: Int,
        tapAction: (Int, Int) -> Unit,
        scrollAction: (Boolean) -> Unit,
        onComplete: (Result) -> Unit
    ) {
        val roots = rootsProvider()
        val options = mutableListOf<DropdownOption>()
        for (root in roots) {
            walk(root) { n ->
                if (n == fieldNode) return@walk
                val nCls = n.className?.toString() ?: ""
                if (nCls.endsWith("EditText")) return@walk
                val raw = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").trim()
                if (raw.isEmpty() || raw.length > 90) return@walk
                val r = Rect()
                n.getBoundsInScreen(r)
                if (r.width() <= 4 || r.height() <= 4) return@walk
                val score = matchScore(raw, want)
                if (score >= 50) {
                    options.add(DropdownOption(raw, normalize(raw), r, n))
                }
            }
        }

        val best = options
            .sortedWith(
                compareByDescending<DropdownOption> { matchScore(it.label, want) }
                    .thenBy { abs(it.bounds.centerY() - fieldRect.centerY()) }
            )
            .firstOrNull()

        if (best != null) {
            val clicked = best.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (!clicked) {
                tapAction(best.bounds.centerX(), best.bounds.centerY())
            }
            handler.postDelayed({
                verifySelection(fieldNode, best, category, want, 0, tapAction, onComplete)
            }, 300L)
            return
        }

        if (attempt < 4) {
            if (attempt == 2) scrollAction(false)
            handler.postDelayed({
                inspectAndPick(rootsProvider, fieldNode, fieldRect, category, want, attempt + 1, tapAction, scrollAction, onComplete)
            }, 220L)
            return
        }

        val fCls = fieldNode.className?.toString() ?: ""
        if (fCls.endsWith("AutoCompleteTextView") && fieldNode.isEditable) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, want)
            }
            if (fieldNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                handler.postDelayed({
                    verifySelection(fieldNode, null, category, want, 0, tapAction, onComplete)
                }, 260L)
                return
            }
        }

        log("Dropdown [$category] option not found for '$want'")
        onComplete(Result(false, "option not found: $want"))
    }

    private fun verifySelection(
        fieldNode: AccessibilityNodeInfo,
        tapped: DropdownOption?,
        category: DropdownCategory,
        want: String,
        round: Int,
        tapAction: (Int, Int) -> Unit,
        onComplete: (Result) -> Unit
    ) {
        val refreshed = fieldNode.refresh()
        val updatedText = if (refreshed) {
            (fieldNode.text?.toString() ?: fieldNode.contentDescription?.toString() ?: "").trim()
        } else ""
        val popupStillOpen = tapped?.node?.refresh() == true && run {
            val b = Rect()
            tapped.node.getBoundsInScreen(b)
            b.width() > 0 && b.height() > 0
        }

        val score = matchScore(updatedText, want)
        if (score >= 72 || (!popupStillOpen && category != DropdownCategory.ID_PROOF)) {
            onComplete(Result(true, "selected '$want' (verified='$updatedText')"))
            return
        }

        if (round < 2 && tapped != null && popupStillOpen) {
            tapAction(tapped.bounds.centerX(), tapped.bounds.centerY())
            handler.postDelayed({
                verifySelection(fieldNode, tapped, category, want, round + 1, tapAction, onComplete)
            }, 300L)
            return
        }

        onComplete(Result(false, "verification failed for '$want' (showing='$updatedText')"))
    }

    private fun walk(node: AccessibilityNodeInfo, block: (AccessibilityNodeInfo) -> Unit) {
        block(node)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            walk(child, block)
        }
    }
}
