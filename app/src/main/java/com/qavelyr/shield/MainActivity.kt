package com.qavelyr.shield

import android.app.Activity
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class MainActivity : Activity() {

    private lateinit var out: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(40, 80, 40, 40)
        }
        root.addView(TextView(this).apply {
            text = "🛡️ Qavelyr Shield"
            textSize = 26f
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "حماية وفحص أمان هاتفك"
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 24)
        })

        fun btn(label: String, action: () -> String) {
            root.addView(Button(this).apply {
                text = label
                setOnClickListener { out.text = try { action() } catch (e: Exception) { "تعذر الفحص: ${e.message}" } }
            })
        }
        btn("🔍 فحص حالة الجهاز") { checkDevice() }
        btn("📱 فحص التطبيقات والصلاحيات") { checkApps() }
        btn("📶 فحص الواي فاي") { checkWifi() }

        val link = EditText(this).apply {
            hint = "الصق الرابط هنا"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        root.addView(link)
        btn("🔗 فحص الرابط") { checkLink(link.text.toString()) }

        out = TextView(this).apply { textSize = 15f; setPadding(0, 24, 0, 0); setTextIsSelectable(true) }
        root.addView(ScrollView(this).apply { addView(out) })
        setContentView(root)
        out.text = "اختر فحصاً من الأزرار أعلاه."
    }

    // ---------- 1) Device ----------
    private fun checkDevice(): String {
        val sb = StringBuilder()
        var issues = 0
        fun ok(s: String) = sb.append("✅ $s\n")
        fun bad(s: String) { issues++; sb.append("⚠️ $s\n") }

        sb.append("أندرويد ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n\n")

        // Security patch age
        val patch = Build.VERSION.SECURITY_PATCH
        try {
            val days = ChronoUnit.DAYS.between(LocalDate.parse(patch), LocalDate.now())
            if (days > 180) bad("آخر تحديث أمني: $patch (قديم، قبل $days يوم). حدّث النظام.")
            else ok("آخر تحديث أمني: $patch")
        } catch (e: Exception) { bad("تعذر قراءة تاريخ التحديث الأمني") }

        // Screen lock
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (km.isDeviceSecure) ok("قفل الشاشة مفعّل") else bad("لا يوجد قفل شاشة! فعّل PIN أو بصمة.")

        // Encryption
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val enc = dpm.storageEncryptionStatus
        if (enc == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE ||
            enc == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_PER_USER ||
            enc == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_DEFAULT_KEY
        ) ok("تشفير التخزين مفعّل") else bad("تشفير التخزين غير مفعّل")

        // Developer options / ADB
        val dev = Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        val adb = Settings.Global.getInt(contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        if (adb) bad("تصحيح USB (ADB) مفعّل. أوقفه إذا لا تحتاجه.")
        else if (dev) bad("خيارات المطور مفعّلة. الأفضل إيقافها.")
        else ok("خيارات المطور وتصحيح USB متوقفة")

        // Root indicators
        val paths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/system/sbin/su",
            "/su/bin/su", "/data/local/xbin/su", "/data/local/bin/su", "/system/app/Superuser.apk"
        )
        val rooted = paths.any { File(it).exists() } || (Build.TAGS?.contains("test-keys") == true)
        if (rooted) bad("مؤشرات روت/نظام معدّل. هذا يضعف الحماية كثيراً.") else ok("لا توجد مؤشرات روت")

        // Accessibility services (common spyware vector)
        val acc = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        if (!acc.isNullOrBlank()) {
            bad("خدمات إمكانية الوصول المفعّلة (تأكد أنك تعرفها كلها):")
            acc.split(":").forEach { sb.append("   • ${it.substringBefore('/')}\n") }
        } else ok("لا توجد خدمات إمكانية وصول مفعّلة")

        val score = (100 - issues * 15).coerceAtLeast(0)
        return "درجة الأمان: $score / 100\n\n$sb"
    }

    // ---------- 2) Apps ----------
    private val risky = mapOf(
        "android.permission.CAMERA" to "كاميرا",
        "android.permission.RECORD_AUDIO" to "مايك",
        "android.permission.ACCESS_FINE_LOCATION" to "موقع دقيق",
        "android.permission.READ_SMS" to "قراءة الرسائل",
        "android.permission.SEND_SMS" to "إرسال رسائل",
        "android.permission.READ_CONTACTS" to "جهات الاتصال",
        "android.permission.READ_CALL_LOG" to "سجل المكالمات",
        "android.permission.SYSTEM_ALERT_WINDOW" to "الظهور فوق التطبيقات",
        "android.permission.REQUEST_INSTALL_PACKAGES" to "تثبيت تطبيقات",
        "android.permission.BIND_ACCESSIBILITY_SERVICE" to "إمكانية الوصول",
        "android.permission.BIND_DEVICE_ADMIN" to "مدير الجهاز"
    )

    @Suppress("DEPRECATION")
    private fun checkApps(): String {
        val pm = packageManager
        val pkgs: List<PackageInfo> = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        val findings = mutableListOf<Triple<Int, String, String>>()
        var userApps = 0
        for (p in pkgs) {
            val ai = p.applicationInfo ?: continue
            if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
            userApps++
            val req = p.requestedPermissions ?: emptyArray()
            val flags = p.requestedPermissionsFlags ?: IntArray(0)
            val granted = mutableListOf<String>()
            req.forEachIndexed { i, perm ->
                val label = risky[perm]
                val isGranted = flags.getOrNull(i)?.and(PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                if (label != null && (isGranted || perm.startsWith("android.permission.BIND_") || perm == "android.permission.REQUEST_INSTALL_PACKAGES")) granted.add(label)
            }
            val installer = try { pm.getInstallerPackageName(p.packageName) } catch (e: Exception) { null }
            val sideloaded = installer == null || (installer != "com.android.vending" && installer != "com.sec.android.app.samsungapps" && installer != "com.huawei.appmarket")
            var score = granted.size
            if (sideloaded) score += 2
            if (score >= 3) {
                val name = pm.getApplicationLabel(ai).toString()
                val src = if (sideloaded) " | مصدر خارج المتجر" else ""
                findings.add(Triple(score, name, granted.joinToString("، ") + src))
            }
        }
        val top = findings.sortedByDescending { it.first }.take(15)
        val sb = StringBuilder("تطبيقات المستخدم: $userApps\nتطبيقات تحتاج مراجعة: ${findings.size}\n\n")
        if (top.isEmpty()) sb.append("✅ لا توجد تطبيقات مشبوهة بشكل واضح.")
        else {
            top.forEach { sb.append("⚠️ ${it.second}\n    ${it.third}\n\n") }
            sb.append("راجع الصلاحيات من: الإعدادات > التطبيقات > اسم التطبيق > الأذونات. أزل أي تطبيق لا تعرفه أو لا تحتاجه.")
        }
        return sb.toString()
    }

    // ---------- 3) WiFi ----------
    @Suppress("DEPRECATION")
    private fun checkWifi(): String {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
            return "غير متصل بواي فاي حالياً."
        val sb = StringBuilder()
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) sb.append("✅ VPN مفعّل\n")
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val info: WifiInfo = wm.connectionInfo
        if (Build.VERSION.SDK_INT >= 31) {
            when (info.currentSecurityType) {
                WifiInfo.SECURITY_TYPE_OPEN -> sb.append("🚨 الشبكة مفتوحة بدون تشفير. لا تدخل حسابات أو بنكاً عليها.\n")
                WifiInfo.SECURITY_TYPE_WEP -> sb.append("🚨 تشفير WEP ضعيف ويُخترق بسهولة.\n")
                WifiInfo.SECURITY_TYPE_PSK -> sb.append("✅ WPA/WPA2 (جيد). WPA3 أفضل إن كان الراوتر يدعمه.\n")
                WifiInfo.SECURITY_TYPE_SAE -> sb.append("✅ WPA3 (ممتاز)\n")
                WifiInfo.SECURITY_TYPE_OWE -> sb.append("✅ تشفير OWE (شبكة عامة مشفّرة)\n")
                WifiInfo.SECURITY_TYPE_EAP -> sb.append("✅ شبكة مؤسسات (WPA-Enterprise)\n")
                else -> sb.append("⚠️ نوع التشفير غير معروف\n")
            }
        } else {
            sb.append("⚠️ لا يمكن قراءة نوع التشفير على أندرويد أقل من 12. تأكد من الراوتر أنه WPA2 أو أعلى.\n")
        }
        sb.append("\nنصيحة: على الشبكات العامة استخدم VPN وتجنب العمليات المالية.")
        return sb.toString()
    }

    // ---------- 4) Link ----------
    private fun checkLink(raw: String): String {
        val url = raw.trim()
        if (url.isEmpty()) return "الصق رابطاً أولاً."
        val uri = Uri.parse(if (url.contains("://")) url else "http://$url")
        val host = (uri.host ?: return "الرابط غير صالح.").lowercase()
        val reasons = mutableListOf<String>()
        var score = 0
        fun flag(pts: Int, why: String) { score += pts; reasons.add(why) }

        if (uri.scheme == "http") flag(1, "بدون تشفير (http)")
        if (Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(host)) flag(3, "العنوان رقم IP وليس اسم موقع")
        if (host.contains("xn--")) flag(3, "نطاق بحروف مموّهة (punycode)")
        if (url.contains("@")) flag(2, "يحتوي @ (خدعة لإخفاء الوجهة الحقيقية)")
        if (host.count { it == '.' } >= 4) flag(2, "نطاقات فرعية كثيرة")
        if (host.count { it == '-' } >= 3) flag(1, "شرطات كثيرة في الاسم")
        if (url.length > 120) flag(1, "رابط طويل جداً")
        val shorteners = listOf("bit.ly", "tinyurl.com", "t.co", "goo.gl", "is.gd", "cutt.ly", "rb.gy", "ow.ly", "shorturl.at")
        if (shorteners.any { host == it }) flag(2, "رابط مختصر يخفي الوجهة")
        val badTlds = listOf("zip", "mov", "xyz", "top", "tk", "ml", "ga", "cf", "gq", "click", "icu", "buzz", "work", "country")
        if (badTlds.contains(host.substringAfterLast('.'))) flag(2, "امتداد نطاق شائع في الاحتيال")
        val words = listOf("login", "verify", "secure", "account", "update", "bank", "wallet", "free", "gift", "prize", "confirm", "password", "suspend")
        val hits = words.filter { url.lowercase().contains(it) }
        if (hits.size >= 2) flag(2, "كلمات استدراج: ${hits.joinToString("، ")}")
        val brands = listOf("paypal", "apple", "google", "microsoft", "amazon", "netflix", "facebook", "instagram", "whatsapp", "snapchat", "tiktok")
        brands.firstOrNull { host.contains(it) && !host.endsWith("$it.com") }?.let { flag(3, "ينتحل اسم $it") }

        val verdict = when {
            score >= 5 -> "🚨 خطير، لا تفتحه"
            score >= 3 -> "⚠️ مشبوه، كن حذراً"
            score >= 1 -> "🟡 ملاحظات بسيطة"
            else -> "✅ لا توجد مؤشرات واضحة"
        }
        return "$verdict\nالنطاق: $host\n\n" + reasons.joinToString("\n") { "• $it" } +
            "\n\nملاحظة: هذا فحص بالمؤشرات وليس قاعدة بيانات تهديدات، فلا يضمن الأمان الكامل."
    }
}
