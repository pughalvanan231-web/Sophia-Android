package com.sophia.assistant.automation

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

object AppAliasRegistry {

    /**
     * Ordered candidate package names per friendly alias.
     * Includes AOSP, Google, and Redmi/MIUI/HyperOS package variants.
     */
    private val ALIAS_CANDIDATES: Map<String, List<String>> = mapOf(
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "whatsapp business" to listOf("com.whatsapp.w4b", "com.whatsapp"),
        "chrome" to listOf("com.android.chrome"),
        "google chrome" to listOf("com.android.chrome"),
        "youtube" to listOf("com.google.android.youtube"),
        "settings" to listOf("com.android.settings"),
        "camera" to listOf("com.android.camera", "com.google.android.GoogleCamera", "com.sec.android.app.camera"),
        "phone" to listOf("com.google.android.dialer", "com.android.dialer", "com.android.contacts"),
        "dialer" to listOf("com.google.android.dialer", "com.android.dialer"),
        "dialear" to listOf("com.google.android.dialer", "com.android.dialer"),
        "contacts" to listOf("com.android.contacts", "com.google.android.contacts"),
        "messages" to listOf("com.google.android.apps.messaging", "com.android.mms"),
        "sms" to listOf("com.google.android.apps.messaging", "com.android.mms"),
        "gmail" to listOf("com.google.android.gm"),
        "maps" to listOf("com.google.android.apps.maps"),
        "google maps" to listOf("com.google.android.apps.maps"),
        "calculator" to listOf("com.google.android.calculator", "com.android.calculator2", "com.miui.calculator"),
        "calc" to listOf("com.google.android.calculator", "com.android.calculator2", "com.miui.calculator"),
        "files" to listOf("com.android.fileexplorer", "com.google.android.documentsui", "com.android.documentsui", "com.mi.android.globalFileexplorer"),
        "file explorer" to listOf("com.android.fileexplorer", "com.google.android.documentsui", "com.android.documentsui", "com.mi.android.globalFileexplorer"),
        "spotify" to listOf("com.spotify.music"),
        "play store" to listOf("com.android.vending"),
        "calendar" to listOf("com.google.android.calendar", "com.android.calendar", "com.xiaomi.calendar"),
        "clock" to listOf("com.google.android.deskclock", "com.android.deskclock"),
        "notes" to listOf("com.miui.notes", "com.google.android.keep"),
        "note" to listOf("com.miui.notes", "com.google.android.keep"),
        "notepad" to listOf("com.miui.notes", "com.google.android.keep"),
        "mi notes" to listOf("com.miui.notes"),
        "keep" to listOf("com.google.android.keep"),
        "gallery" to listOf("com.miui.gallery", "com.google.android.apps.photos"),
        "photos" to listOf("com.google.android.apps.photos", "com.miui.gallery"),
        "instagram" to listOf("com.instagram.android"),
        "insta" to listOf("com.instagram.android"),
        "telegram" to listOf("org.telegram.messenger", "org.thunderdog.challegram"),
        "snapchat" to listOf("com.snapchat.android"),
        "facebook" to listOf("com.facebook.katana", "com.facebook.lite"),
        "twitter" to listOf("com.twitter.android"),
        "x" to listOf("com.twitter.android"),
        "linkedin" to listOf("com.linkedin.android"),
        "reddit" to listOf("com.reddit.frontpage"),
        "netflix" to listOf("com.netflix.mediaclient"),
        "amazon" to listOf("in.amazon.mShop.android.shopping", "com.amazon.mShop.android.shopping"),
        "flipkart" to listOf("com.flipkart.android"),
        "gpay" to listOf("com.google.android.apps.nbu.paisa.user"),
        "google pay" to listOf("com.google.android.apps.nbu.paisa.user"),
        "phonepe" to listOf("com.phonepe.app"),
        "paytm" to listOf("net.one97.paytm")
    )

    fun resolvePackage(context: Context, target: String): String? {
        val cleaned = target.trim()
        if (cleaned.isEmpty()) return null
        val pm = context.packageManager

        // 1. Direct package name check (e.g. "com.whatsapp")
        if ("." in cleaned && " " !in cleaned) {
            if (isPackageInstalled(pm, cleaned)) return cleaned
        }

        // 2. Known alias candidates
        val lower = cleaned.lowercase()
        ALIAS_CANDIDATES[lower]?.let { candidates ->
            for (pkg in candidates) {
                if (isPackageInstalled(pm, pkg)) return pkg
            }
        }

        // 3. Fallback: query launchable activities by app label
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val activities = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)

        var partialMatch: String? = null
        for (resolveInfo in activities) {
            val label = resolveInfo.loadLabel(pm).toString().trim().lowercase()
            val pkg = resolveInfo.activityInfo?.packageName ?: continue
            if (label == lower) {
                return pkg
            }
            if (partialMatch == null && (label.contains(lower) || lower.contains(label))) {
                partialMatch = pkg
            }
        }
        return partialMatch
    }

    fun isKnownAlias(alias: String): Boolean =
        ALIAS_CANDIDATES.containsKey(alias.trim().lowercase())

    fun getPrimaryAliasPackage(alias: String): String? =
        ALIAS_CANDIDATES[alias.trim().lowercase()]?.firstOrNull()

    private fun isPackageInstalled(pm: PackageManager, packageName: String): Boolean {
        return try {
            pm.getPackageInfo(packageName, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
