package com.qavelyr.shield

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.ChronoUnit

// ===== Qavelyr brand colors (official only) =====
object Brand {
    val BLACK = Color.parseColor("#0A0B0D")
    val GRAPHITE = Color.parseColor("#1C1F26")
    val BLUE = Color.parseColor("#2B59FF")
    val MIST = Color.parseColor("#9AA1AE")
    val SLATE = Color.parseColor("#3A3F4B")
    val WHITE = Color.parseColor("#FFFFFF")
}

data class Action(val label: String, val intent: Intent)
data class ScanResult(val text: String, val actions: List<Action> = emptyList(), val issues: Int = 0)
private data class Finding(val score: Int, val name: String, val pkg: String, val desc: String)

// ===== Scanner: all checks live here =====
object Scanner {

    fun device(ctx: Context): ScanResult {
        val sb = StringBuilder()
        val actions = mutableListOf<Action>()
        var issues = 0
        fun ok(s: String) { sb.append("✅ $s\n") }
        fun bad(s: String, why: String) { issues++; sb.append("⚠️ $s\n    $why\n") }

        sb.append("أندرويد ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n\n")

        val patch = Build.VERSION.SECURITY_PATCH
        try {
            val days = ChronoUnit.DAYS.between(LocalDate.parse(patch), LocalDate.now())
            if (days > 180) {
                bad("آخر تحديث أمني: $patch (قبل $days يوم)", "التحديثات تسد ثغرات يستغلها المخترقون.")
                actions.add(Action("⬆️ التحقق من تحديث النظام", Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)))
            } else ok("آخر تحديث أمني: $patch")
        } catch (e: Exception) { sb.append("ℹ️ تعذر قراءة تاريخ التحديث الأمني\n") }

        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (km.isDeviceSecure) ok("قفل الشاشة مفعّل") else {
            bad("لا يوجد قفل شاشة", "أي شخص يمسك هاتفك يدخل على كل بياناتك.")
            actions.add(Action("🔒 فتح إعدادات الأمان", Intent(Settings.ACTION_SECURITY_SETTINGS)))
        }

        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val enc = dpm.storageEncryptionStatus
        if (enc == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE ||
            enc == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_PER_USER ||
            enc == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_DEFAULT_KEY
        ) ok("تشفير التخزين مفعّل") else {
            bad("تشفير التخزين غير مفعّل", "ملفاتك تُقرأ بسهولة إذا فُقد الهاتف.")
            actions.add(Action("🔒 فتح إعدادات الأمان", Intent(Settings.ACTION_SECURITY_SETTINGS)))
        }

        val cr = ctx.contentResolver
        val dev = Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        val adb = Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1
        if (adb) {
            bad("تصحيح USB (ADB) مفعّل", "يسمح لأي كمبيوتر موصول بالتحكم في هاتفك.")
            actions.add(Action("🛠️ فتح خيارات المطور", Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)))
        } else if (dev) {
            bad("خيارات المطور مفعّلة", "الأفضل إيقافها إذا لا تحتاجها.")
            actions.add(Action("🛠️ فتح خيارات المطور", Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)))
        } else ok("خيارات المطور وتصحيح USB متوقفة")

        val paths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su", "/system/sbin/su",
            "/su/bin/su", "/data/local/xbin/su", "/data/local/bin/su", "/system/app/Superuser.apk"
        )
        val rooted = paths.any { File(it).exists() } || (Build.TAGS?.contains("test-keys") == true)
        if (rooted) bad("مؤشرات روت أو نظام معدّل", "يضعف الحماية ويسمح للتطبيقات بصلاحيات خطيرة.") else ok("لا توجد مؤشرات روت")

        val acc = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        if (!acc.isNullOrBlank()) {
            bad("خدمات إمكانية الوصول المفعّلة", "برامج التجسس تستخدمها لقراءة شاشتك. تأكد أنك تعرفها كلها:")
            acc.split(":").forEach { sb.append("      • ${it.substringBefore('/')}\n") }
            actions.add(Action("♿ فتح إمكانية الوصول", Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
        } else ok("لا توجد خدمات إمكانية وصول مفعّلة")

        val score = (100 - issues * 15).coerceAtLeast(0)
        return ScanResult("درجة الأمان: $score من 100\n\n$sb", actions.distinctBy { it.label }, issues)
    }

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
    private val trusted = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web",
        "com.instagram.android", "com.snapchat.android", "com.facebook.katana", "com.facebook.orca",
        "com.zhiliaoapp.musically", "com.zhiliaoapp.musically.go", "com.ss.android.ugc.trill",
        "com.twitter.android", "com.discord", "com.google.android.apps.messaging"
    )
    private val heavy = setOf(
        "الظهور فوق التطبيقات", "تثبيت تطبيقات", "إمكانية الوصول", "مدير الجهاز", "إرسال رسائل", "قراءة الرسائل"
    )
    private val stores = setOf(
        "com.android.vending", "com.sec.android.app.samsungapps", "com.huawei.appmarket",
        "com.xiaomi.mipicks", "com.heytap.market", "com.transsion.phoenix"
    )

    @Suppress("DEPRECATION")
    fun apps(ctx: Context): ScanResult {
        val pm = ctx.packageManager
        val pkgs: List<PackageInfo> = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        val findings = mutableListOf<Finding>()
        val notes = mutableListOf<String>()
        var userApps = 0
        for (p in pkgs) {
            val ai = p.applicationInfo ?: continue
            if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
            if (p.packageName == ctx.packageName) continue
            userApps++
            val name = pm.getApplicationLabel(ai).toString()
            val installer = try { pm.getInstallerPackageName(p.packageName) } catch (e: Exception) { null }
            val sideloaded = installer == null || installer !in stores

            if (p.packageName in trusted) {
                if (sideloaded) notes.add("$name: تطبيق معروف لكن مثبّت من خارج المتجر. تأكد أنه النسخة الرسمية.")
                continue
            }
            val req = p.requestedPermissions ?: emptyArray()
            val flags = p.requestedPermissionsFlags ?: IntArray(0)
            val granted = mutableListOf<String>()
            req.forEachIndexed { i, perm ->
                val label = risky[perm] ?: return@forEachIndexed
                val isGranted = ((flags.getOrNull(i) ?: 0) and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                val special = perm.startsWith("android.permission.BIND_") || perm == "android.permission.REQUEST_INSTALL_PACKAGES"
                if (isGranted || special) granted.add(label)
            }
            var score = granted.fold(0) { acc, l -> acc + (if (l in heavy) 2 else 1) }
            if (sideloaded) score += 2
            if (score >= 4) {
                val src = if (sideloaded) " | مصدر خارج المتجر" else ""
                findings.add(Finding(score, name, p.packageName, granted.joinToString("، ") + src))
            }
        }
        val sorted = findings.sortedByDescending { it.score }
        val sb = StringBuilder("تطبيقات المستخدم: $userApps\nتطبيقات تحتاج مراجعة: ${sorted.size}\n\n")
        if (sorted.isEmpty()) sb.append("✅ لا توجد تطبيقات مشبوهة بشكل واضح.\n\n")
        else sorted.take(15).forEach { sb.append("⚠️ ${it.name}\n    ${it.desc}\n\n") }
        notes.forEach { sb.append("ℹ️ $it\n") }
        sb.append("\nإذا لا تعرف التطبيق أو لا تحتاجه، احذفه. وإذا تحتاجه، قلّل صلاحياته.")

        val actions = mutableListOf<Action>()
        sorted.take(4).forEach {
            actions.add(Action("⚙️ أذونات ${it.name}",
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${it.pkg}"))))
            actions.add(Action("🗑️ حذف ${it.name}", Intent(Intent.ACTION_DELETE, Uri.parse("package:${it.pkg}"))))
        }
        return ScanResult(sb.toString(), actions, sorted.size)
    }

    @Suppress("DEPRECATION")
    fun wifi(ctx: Context): ScanResult {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
            return ScanResult("غير متصل بواي فاي حالياً.")
        val sb = StringBuilder()
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) sb.append("✅ VPN مفعّل\n")
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val info: WifiInfo = wm.connectionInfo
        var issues = 0
        if (Build.VERSION.SDK_INT >= 31) {
            when (info.currentSecurityType) {
                WifiInfo.SECURITY_TYPE_OPEN -> { issues++; sb.append("🚨 الشبكة مفتوحة بدون تشفير. لا تدخل حسابات أو بنكاً عليها.\n") }
                WifiInfo.SECURITY_TYPE_WEP -> { issues++; sb.append("🚨 تشفير WEP ضعيف ويُخترق بسهولة.\n") }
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
        return ScanResult(sb.toString(), listOf(Action("📶 فتح إعدادات الواي فاي", Intent(Settings.ACTION_WIFI_SETTINGS))), issues)
    }

    fun link(raw: String): ScanResult {
        val url = raw.trim()
        if (url.isEmpty()) return ScanResult("الصق رابطاً أولاً.")
        val uri = Uri.parse(if (url.contains("://")) url else "http://$url")
        val host = (uri.host ?: return ScanResult("الرابط غير صالح.")).lowercase()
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
        val txt = "$verdict\nالنطاق: $host\n\n" + reasons.joinToString("\n") { "• $it" } +
            "\n\nملاحظة: هذا فحص بالمؤشرات وليس قاعدة بيانات تهديدات، فلا يضمن الأمان الكامل."
        return ScanResult(txt)
    }

    // Pwned Passwords (k-anonymity): only the first 5 chars of the SHA-1 hash leave the phone.
    fun pwnedCount(password: String): Int {
        val digest = MessageDigest.getInstance("SHA-1").digest(password.toByteArray(Charsets.UTF_8))
        val sha1 = digest.joinToString("") { "%02X".format(it) }
        val prefix = sha1.substring(0, 5)
        val suffix = sha1.substring(5)
        val conn = URL("https://api.pwnedpasswords.com/range/$prefix").openConnection() as HttpURLConnection
        try {
            conn.setRequestProperty("User-Agent", "QavelyrShield/1.0")
            conn.setRequestProperty("Add-Padding", "true")
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().readText()
            for (line in body.lineSequence()) {
                val parts = line.trim().split(":")
                if (parts.size == 2 && parts[0].equals(suffix, ignoreCase = true)) return parts[1].trim().toIntOrNull() ?: 0
            }
            return 0
        } finally {
            conn.disconnect()
        }
    }

    fun passwordStrength(p: String): String {
        var s = 0
        if (p.length >= 12) s++
        if (p.length >= 16) s++
        if (p.any { it.isLowerCase() } && p.any { it.isUpperCase() }) s++
        if (p.any { it.isDigit() }) s++
        if (p.any { !it.isLetterOrDigit() }) s++
        return when {
            s >= 5 -> "قوية"
            s >= 3 -> "متوسطة"
            else -> "ضعيفة"
        }
    }
}

// ===== Weekly scan + notification =====
object Weekly {
    private const val JOB_ID = 1001
    private const val CHANNEL = "qs_alerts"

    fun isOn(ctx: Context): Boolean {
        val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        return js.getPendingJob(JOB_ID) != null
    }

    fun enable(ctx: Context) {
        val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        val info = JobInfo.Builder(JOB_ID, ComponentName(ctx, WeeklyScanService::class.java))
            .setPeriodic(7L * 24 * 60 * 60 * 1000)
            .setPersisted(true)
            .build()
        js.schedule(info)
    }

    fun disable(ctx: Context) {
        val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        js.cancel(JOB_ID)
    }

    fun notify(ctx: Context, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "تنبيهات الأمان", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification_builder(ctx, text, pi)
        nm.notify(2001, n)
    }

    @Suppress("FunctionName")
    private fun Notification_builder(ctx: Context, text: String, pi: PendingIntent) =
        android.app.Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Qavelyr Shield")
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
}

class WeeklyScanService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        try {
            val d = Scanner.device(this)
            val a = Scanner.apps(this)
            if (d.issues > 0 || a.issues > 0) {
                Weekly.notify(this, "الفحص الأسبوعي: ${d.issues} ملاحظة على الجهاز و${a.issues} تطبيق يحتاج مراجعة. افتح التطبيق للتفاصيل.")
            }
        } catch (e: Exception) { /* ignore */ }
        return false
    }
    override fun onStopJob(params: JobParameters?): Boolean = false
}

// ===== UI =====
class MainActivity : Activity() {

    private lateinit var out: TextView
    private lateinit var actionsBox: LinearLayout
    private lateinit var weeklyBtn: Button

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(fill: Int, stroke: Int? = null, r: Int = 14) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(r).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun primaryBtn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(Brand.WHITE); textSize = 15f
        background = rounded(Brand.BLUE)
        layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) }
        setOnClickListener { onClick() }
    }

    private fun secondaryBtn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(Brand.WHITE); textSize = 14f
        background = rounded(Brand.GRAPHITE, Brand.SLATE)
        layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun input(hintText: String, pass: Boolean) = EditText(this).apply {
        hint = hintText; setHintTextColor(Brand.MIST); setTextColor(Brand.WHITE)
        background = rounded(Brand.GRAPHITE, Brand.SLATE)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        inputType = if (pass) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Brand.BLACK
        window.navigationBarColor = Brand.BLACK

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(36), dp(18), dp(28))
            setBackgroundColor(Brand.BLACK)
        }
        root.addView(TextView(this).apply {
            text = "QAVELYR SHIELD"; textSize = 24f; setTextColor(Brand.WHITE)
            gravity = Gravity.CENTER; letterSpacing = 0.08f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "فحص أمان هاتفك وإصلاح الثغرات بضغطة"; textSize = 14f
            setTextColor(Brand.MIST); gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(10))
        })

        root.addView(primaryBtn("🔍 فحص حالة الجهاز") { show { Scanner.device(this) } })
        root.addView(primaryBtn("📱 فحص التطبيقات والصلاحيات") { show { Scanner.apps(this) } })
        root.addView(primaryBtn("📶 فحص الواي فاي") { show { Scanner.wifi(this) } })

        val link = input("الصق الرابط هنا", false)
        root.addView(link)
        root.addView(secondaryBtn("🔗 فحص الرابط") { show { Scanner.link(link.text.toString()) } })

        val pass = input("اكتب كلمة مرور لفحصها (لا تُحفظ)", true)
        root.addView(pass)
        root.addView(secondaryBtn("🔑 فحص كلمة المرور في التسريبات") { checkPassword(pass) })

        weeklyBtn = secondaryBtn("") { toggleWeekly() }
        root.addView(weeklyBtn)
        refreshWeeklyLabel()

        out = TextView(this).apply {
            textSize = 15f; setTextColor(Brand.WHITE); setTextIsSelectable(true)
            background = rounded(Brand.GRAPHITE); setPadding(dp(16), dp(16), dp(16), dp(16))
            text = "اختر فحصاً من الأزرار أعلاه."
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) }
        }
        root.addView(out)
        actionsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(actionsBox)

        setContentView(ScrollView(this).apply { setBackgroundColor(Brand.BLACK); addView(root) })
    }

    private fun show(block: () -> ScanResult) {
        actionsBox.removeAllViews()
        val r = try { block() } catch (e: Exception) { ScanResult("تعذر الفحص: ${e.message}") }
        out.text = r.text
        if (r.actions.isNotEmpty()) {
            actionsBox.addView(TextView(this).apply {
                text = "إصلاح سريع:"; setTextColor(Brand.MIST); setPadding(0, dp(14), 0, 0)
            })
            r.actions.forEach { a ->
                actionsBox.addView(secondaryBtn(a.label) { launch(a.intent) })
            }
        }
    }

    private fun launch(i: Intent) {
        try { startActivity(i) } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) }
            catch (e2: Exception) { Toast.makeText(this, "تعذر فتح الشاشة", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun checkPassword(field: EditText) {
        val p = field.text.toString()
        if (p.isEmpty()) { out.text = "اكتب كلمة مرور أولاً."; return }
        actionsBox.removeAllViews()
        val strength = Scanner.passwordStrength(p)
        out.text = "جاري الفحص..."
        Thread {
            val msg = try {
                val n = Scanner.pwnedCount(p)
                if (n > 0) "🚨 كلمة المرور هذه ظهرت في تسريبات بيانات ($n مرة). لا تستخدمها أبداً وغيّرها في كل مكان استخدمتها فيه.\n\nقوتها: $strength"
                else "✅ لم تظهر في التسريبات المعروفة.\n\nقوتها: $strength\n\nهذا لا يعني أنها آمنة تماماً: الأفضل أن تكون طويلة (12 حرفاً أو أكثر) ومختلفة لكل حساب."
            } catch (e: Exception) {
                "تعذر الفحص. تأكد من اتصال الإنترنت."
            }
            val footer = "\n\nخصوصيتك: لا تُرسل كلمة المرور ولا بصمتها الكاملة، فقط أول 5 رموز من البصمة، ولا نحفظ شيئاً."
            runOnUiThread { out.text = msg + footer; field.setText("") }
        }.start()
    }

    private fun toggleWeekly() {
        if (Weekly.isOn(this)) {
            Weekly.disable(this)
            Toast.makeText(this, "تم إيقاف الفحص الأسبوعي", Toast.LENGTH_SHORT).show()
        } else {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
            Weekly.enable(this)
            Toast.makeText(this, "تم تفعيل الفحص الأسبوعي", Toast.LENGTH_SHORT).show()
        }
        refreshWeeklyLabel()
    }

    private fun refreshWeeklyLabel() {
        weeklyBtn.text = if (Weekly.isOn(this)) "⏰ الفحص الأسبوعي: مفعّل (اضغط للإيقاف)" else "⏰ تفعيل الفحص الأسبوعي"
    }
}
