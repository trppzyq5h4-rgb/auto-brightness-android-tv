package com.user.autobrightness

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Автоматически нажимает «ОК» в системном окне запроса доступа к USB-камере.
 * Включается один раз в настройках специальных возможностей.
 */
class UsbPermissionAccessibility : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) return

        val root = rootInActiveWindow ?: return
        val texts = collectTexts(root)
        val isUsbDialog = texts.any {
            it.contains("AutoBrightness", true) &&
                (it.contains("доступ", true) || it.contains("access", true))
        }
        if (!isUsbDialog) return

        val ok = findButton(root, listOf("ОК", "OK", "Разрешить", "Allow"))
        if (ok != null) {
            Log.i(TAG, "auto-clicking allow")
            ok.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }

    private fun collectTexts(node: AccessibilityNodeInfo, depth: Int = 0): List<String> {
        if (depth > 12) return emptyList()
        val result = mutableListOf<String>()
        node.text?.toString()?.let { result.add(it) }
        node.contentDescription?.toString()?.let { result.add(it) }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            result.addAll(collectTexts(child, depth + 1))
        }
        return result
    }

    private fun findButton(node: AccessibilityNodeInfo, labels: List<String>): AccessibilityNodeInfo? {
        if (node.isClickable) {
            val t = (node.text ?: node.contentDescription)?.toString()?.trim()
            if (t != null && labels.any { t.equals(it, true) }) return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findButton(child, labels)?.let { return it }
        }
        return null
    }

    override fun onInterrupt() {}

    companion object { private const val TAG = "UsbAccessibility" }
}
