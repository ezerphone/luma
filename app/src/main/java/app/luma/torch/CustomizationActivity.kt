package app.luma.torch

import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

// התאמה אישית: הגדרה חד-פעמית של רדיו, מציג HTML וחנות כשרה (בלתי הפיכה), ובחירת מצלמה.
// אחרי ההגדרה נשאר במסך רק החלק של המצלמה. הסימון שההגדרה בוצעה נשמר במחיצת המערכת, כך שהוא שורד איפוס.
class CustomizationActivity : BaseActivity() {
    companion object {
        const val RADIO_DIR = "/system/system_ext/priv-app/FMRadio"
        const val HTML_DIR = "/system/app/HTMLViewer"
        const val STORE_DIR = "/system/priv-app/MyStore"
        const val CAMERA_DIR = "/system_ext/app/Camera"
        const val CAMERA_APK = "$CAMERA_DIR/Camera.apk"
        private val DONE = listOf("/system/etc/ezrim/setup_done", "/system_ext/etc/ezrim_setup_done")
        fun setupDone() = DONE.any { File(it).exists() }

        private fun sha(input: InputStream): String = input.use {
            val md = MessageDigest.getInstance("SHA-256"); val buf = ByteArray(65536)
            while (true) { val n = it.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
            md.digest().joinToString("") { b -> "%02x".format(b) }
        }
        private fun fileSha(path: String) = try { sha(File(path).inputStream()) } catch (_: Exception) { null }
        private fun assetSha(c: Context, name: String) = try { sha(c.assets.open(name)) } catch (_: Exception) { null }

        // איזו מצלמה מותקנת: 0 מקורית, 1 משודרגת, null — אחרת או לא נמצאה (לפי טביעת אצבע של הקובץ)
        fun cameraNow(c: Context): Int? {
            val cur = fileSha(CAMERA_APK) ?: return null
            return when (cur) { assetSha(c, "camera_stock.apk") -> 0; assetSha(c, "camera_upgraded.apk") -> 1; else -> null }
        }
        val CAMERAS = listOf("מקורית", "משודרגת")
        // אחרי החלפת מצלמה: בעלייה הבאה נותנים לה את הרשאות האחסון (בלי זה המקורית נסגרת מיד — ההיתר להרשאות המוגבלות אובד בהחלפה)
        private const val GRANT_KEY = "camera_grant_pending"
        private const val GRANT_CMD = "pm grant com.mediatek.camera android.permission.READ_EXTERNAL_STORAGE 2>/dev/null; " +
            "pm grant com.mediatek.camera android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null; echo G_OK"
        private fun prefs(c: Context) = c.getSharedPreferences("customization", Context.MODE_PRIVATE)
        fun onBoot(c: Context) {
            if (!prefs(c).getBoolean(GRANT_KEY, false)) return
            if (RootShell.run(GRANT_CMD).second.contains("G_OK")) prefs(c).edit().remove(GRANT_KEY).apply()
        }
        private val CAMERA_ASSET = listOf("camera_stock.apk", "camera_upgraded.apk")
        // מדיניות המתקין: המתקין קורא את הקובץ בכל ניסיון התקנה (קובץ חסר = פתוח בלי סיסמה)
        const val INSTALLER_CONF = "/system/etc/installer_policy.conf"
        private val INSTALL_MODES = listOf("open", "update_only", "blocked")
        private val INSTALL_NAMES = listOf("פתוח", "רק עדכונים", "חסום")

        // אחרי החלפת קובץ של אפליקציית מערכת: Android קורא אותה מחדש רק אם תאריך התיקייה השתנה,
        // ושומר עותקים מוכנים (פרטי האפליקציה וקוד מקומפל). בלי זה הוא ממשיך להשתמש באפליקציה הישנה.
        private fun refreshCmd(dir: String, dalvikPattern: String) =
            "touch $dir $dir/*.apk 2>/dev/null; rm -rf /data/system/package_cache/* 2>/dev/null; " +
            "rm -f /data/dalvik-cache/*/$dalvikPattern 2>/dev/null; "
    }

    private val warnC get() = if (isDark) 0xFFFFB020.toInt() else 0xFFC26A00.toInt()

    // המצב הנוכחי במכשיר
    private var radioNow = 0          // 0 אין, 1 כשר, 2 רגיל
    private var htmlNow = false
    private var storeNow = false
    private var camNow: Int? = null
    // הבחירות במסך
    private var radio = 0; private var html = 0; private var store = 0; private var cam = -1
    private var install = 0; private var needPw = false
    private var pwField: EditText? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        page(header("התאמה אישית"), TextView(this).apply { text = "בודק…"; setTextColor(dim); textSize = 14f })
        Thread {
            val done = setupDone()
            if (!done) {
                val radioApk = File(RADIO_DIR).listFiles()?.firstOrNull { it.name.endsWith(".apk") }
                radioNow = when {
                    radioApk == null -> 0
                    fileSha(radioApk.path) == assetSha(this, "radio_kosher.apk") -> 1
                    else -> 2
                }
                htmlNow = File(HTML_DIR).exists(); storeNow = File(STORE_DIR).exists()
            }
            camNow = cameraNow(this)
            runOnUiThread { if (!isFinishing) { if (done) buildCameraOnly() else buildSetup() } }
        }.start()
    }

    private fun note(t: String) = TextView(this).apply { text = t; textSize = 12f; setTextColor(dim); setPadding(dp(2), dp(6), 0, 0) }

    // תצוגה מקוצרת (כדי שהמסך ייכנס בלי גלילה): כותרת מימין והבחירה לידה, באותה שורה
    private fun small(names: List<String>, enabled: List<Boolean>, sel: () -> Int, pick: (Int) -> Unit): LinearLayout {
        val cs = mutableListOf<TextView>()
        fun paint() = cs.forEachIndexed { i, c -> style(c, sel() == i); c.alpha = if (enabled[i]) 1f else 0.35f }
        names.forEachIndexed { i, n ->
            cs += tv(n, 13f) { if (enabled[i]) { pick(i); paint() } }.apply { setPadding(dp(2), dp(8), dp(2), dp(8)); isSingleLine = true }
        }
        paint()
        return LinearLayout(this).apply { cs.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(2), 0, dp(2), 0) }) } }
    }

    private fun rowCard(title: String, choice: View, vararg below: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = shape(card, 18, line)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        addView(LinearLayout(this@CustomizationActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@CustomizationActivity).apply { text = title; textSize = 14f; setTextColor(fg); typeface = android.graphics.Typeface.DEFAULT_BOLD },
                LinearLayout.LayoutParams(dp(78), -2))
            addView(choice, LinearLayout.LayoutParams(0, -2, 1f))
        })
        below.forEach { addView(it) }
    }

    private fun button(t: String, click: () -> Unit) = tv(t, 15f, click).apply {
        style(this, true); setPadding(dp(2), dp(11), dp(2), dp(11))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
    }

    // התקנות: פתוח / רק עדכונים / חסום, ואם רוצים — סיסמה (לא ב"חסום": אין פעולה מותרת להגן עליה)
    private fun installPart(): View {
        val pwBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val sw = Switch(this).apply { text = "דרוש סיסמה"; textSize = 13.5f; setTextColor(fg); isChecked = needPw; setPadding(dp(2), dp(6), 0, 0) }
        tint(sw); sw.textSize = 13.5f
        val field = EditText(this).apply {
            hint = "סיסמה"; textSize = 14f; setTextColor(fg); setHintTextColor(dim); isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = shape(chip, 12); setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        }
        pwField = field
        fun paint() {
            pwBox.visibility = if (install == 2) View.GONE else View.VISIBLE
            field.visibility = if (needPw && install != 2) View.VISIBLE else View.GONE
        }
        sw.setOnCheckedChangeListener { _, on -> needPw = on; paint() }
        pwBox.addView(sw); pwBox.addView(field)
        val choice = small(INSTALL_NAMES, listOf(true, true, true), { install }) { install = it; paint() }
        paint()
        return rowCard("התקנות", choice, pwBox)
    }

    private fun installText() = INSTALL_NAMES[install] + if (install != 2 && needPw) ", עם סיסמה" else ""

    // ---------- לפני ההגדרה ----------
    private fun buildSetup() {
        radio = radioNow; html = if (htmlNow) 0 else -1; store = if (storeNow) 0 else -1
        val radioOk = listOf(true, radioNow != 0, radioNow == 2)
        val missing = { has: Boolean -> if (has) arrayOf<View>() else arrayOf<View>(note("לא קיים במכשיר")) }
        val radioSec = rowCard("רדיו", small(listOf("ללא", "כשר", "רגיל"), radioOk, { radio }) { radio = it }, *missing(radioNow != 0))
        val htmlSec = rowCard("מציג HTML", small(listOf("להשאיר", "למחוק"), listOf(htmlNow, htmlNow), { html }) { html = it }, *missing(htmlNow))
        val storeSec = rowCard("חנות כשרה", small(listOf("להשאיר", "למחוק"), listOf(storeNow, storeNow), { store }) { store = it }, *missing(storeNow))
        val ok = button("אישור (בלתי הפיך)") { confirmSetup() }
        // המצלמה נפרדת מההגדרה החד-פעמית: החלפה שלה לא מסמנת את ההגדרה כ"בוצעה"
        val (camSec, swap) = cameraPart()
        page(compactHeader(), radioSec, htmlSec, storeSec, installPart(), ok, camSec, swap)
    }

    private fun compactHeader() = header("התאמה אישית", null, "הגדרה חד-פעמית").apply {
        (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(10)
    }

    private fun confirmSetup() {
        if (install != 2 && needPw && pwField?.text.isNullOrBlank()) {
            Toast.makeText(this, "הקלד סיסמה, או כבה את \"דרוש סיסמה\"", Toast.LENGTH_SHORT).show(); return
        }
        val lines = listOf(
            "רדיו: " + when { radio == radioNow -> "נשאר כמו שהוא"; radio == 0 -> "יימחק"; else -> "יוחלף ברדיו כשר" },
            "מציג HTML: " + if (!htmlNow) "לא קיים" else if (html == 1) "יימחק" else "נשאר",
            "חנות כשרה: " + if (!storeNow) "לא קיימת" else if (store == 1) "תימחק" else "נשארת",
            "התקנות: " + installText())
        dlg().setTitle("לבצע את השינויים?")
            .setMessage("שים לב: הפעולה בלתי הפיכה.\n\n" + lines.joinToString("\n") +
                if (radio != radioNow || (htmlNow && html == 1) || (storeNow && store == 1)) "\n\nבסיום המכשיר יופעל מחדש." else "")
            .setPositiveButton("ביצוע") { _, _ -> runSetup() }
            .setNegativeButton("ביטול", null).show()
    }

    private fun progress(): AlertDialog = dlg().setTitle("מבצע…")
        .setMessage("אל תכבה את המכשיר. הוא יופעל מחדש בסיום.").setCancelable(false).show()

    private fun asset(name: String): File {
        val f = File(cacheDir, name)
        assets.open(name).use { i -> FileOutputStream(f).use { o -> i.copyTo(o) } }
        return f
    }

    private val REMOUNT = "mount -o remount,rw / 2>/dev/null; mount -o remount,rw /system 2>/dev/null; mount -o remount,rw /system_ext 2>/dev/null; "

    private fun cameraCmd(which: Int): String {
        prefs(this).edit().putBoolean(GRANT_KEY, true).commit()
        val f = asset(CAMERA_ASSET[which])
        return "cp ${q(f.path)} $CAMERA_APK && chmod 644 $CAMERA_APK && rm -rf $CAMERA_DIR/oat && " +
            "{ ${refreshCmd(CAMERA_DIR, "*@app@Camera@*")}pm clear com.mediatek.camera >/dev/null 2>&1; echo C_OK; }; "
    }

    private fun runSetup() {
        val p = progress()
        Thread {
            val steps = mutableListOf<Pair<String, String>>()   // (סימון הצלחה, שם לתצוגה)
            val cmd = StringBuilder(REMOUNT)
            try {
                if (radio != radioNow) {
                    if (radio == 0) cmd.append("rm -rf $RADIO_DIR; [ -d $RADIO_DIR ] || echo R_OK; ")
                    else {
                        val f = asset("radio_kosher.apk")
                        cmd.append("A=\$(ls $RADIO_DIR/*.apk 2>/dev/null | head -1); [ -n \"\$A\" ] || A=$RADIO_DIR/FMRadio.apk; " +
                            "cp ${q(f.path)} \"\$A\" && chmod 644 \"\$A\" && rm -rf $RADIO_DIR/oat && " +
                            "{ ${refreshCmd(RADIO_DIR, "*@priv-app@FMRadio@*")}pm clear com.android.fmradio >/dev/null 2>&1; echo R_OK; }; ")
                    }
                    steps += "R_OK" to "רדיו"
                }
                if (htmlNow && html == 1) { cmd.append("rm -rf $HTML_DIR; [ -d $HTML_DIR ] || echo H_OK; "); steps += "H_OK" to "מציג HTML" }
                if (storeNow && store == 1) { cmd.append("rm -rf $STORE_DIR; [ -d $STORE_DIR ] || echo S_OK; "); steps += "S_OK" to "חנות כשרה" }
                // התקנות: "פתוח" בלי סיסמה = בלי קובץ; אחרת כותבים mode ו-password
                val pw = if (install != 2 && needPw) pwField?.text?.toString()?.trim().orEmpty() else ""
                if (install == 0 && pw.isEmpty()) cmd.append("rm -f $INSTALLER_CONF; [ -e $INSTALLER_CONF ] || echo I_OK; ")
                else {
                    val f = File(cacheDir, "installer_policy.conf")
                    f.writeText("mode=${INSTALL_MODES[install]}\n" + (if (pw.isNotEmpty()) "password=$pw\n" else ""))
                    cmd.append("cp ${q(f.path)} $INSTALLER_CONF && chmod 644 $INSTALLER_CONF && " +
                        "{ chcon u:object_r:system_file:s0 $INSTALLER_CONF 2>/dev/null; rm -f ${q(f.path)}; echo I_OK; }; ")
                }
                steps += "I_OK" to "התקנות"
            } catch (_: Exception) { steps += "X_FAIL" to "הכנת הקבצים" }
            val out = if (steps.any { it.first == "X_FAIL" }) "" else runAsRoot(cmd.toString()).second
            val failed = steps.filter { !out.contains(it.first) }
            // הכול הצליח: מסמנים שההגדרה בוצעה (במחיצת המערכת — שורד איפוס) ומפעילים מחדש
            val marked = failed.isEmpty() && runAsRoot(REMOUNT +
                "{ mkdir -p /system/etc/ezrim && touch /system/etc/ezrim/setup_done; } 2>/dev/null || touch /system_ext/etc/ezrim_setup_done; " +
                "[ -e /system/etc/ezrim/setup_done ] || [ -e /system_ext/etc/ezrim_setup_done ] && echo D_OK").second.contains("D_OK")
            runOnUiThread {
                // לא הוחלפה ולא נמחקה אפליקציה (רק הגדרת ההתקנות, שנקראת בכל התקנה) — בלי הפעלה מחדש
                if (marked && steps.none { it.first != "I_OK" }) { p.dismiss(); recreate(); return@runOnUiThread }
                if (marked) { Thread { runAsRoot("sync; reboot") }.start(); return@runOnUiThread }
                p.dismiss()
                val report = steps.joinToString("\n") { (k, name) -> (if (k in failed.map { it.first }) "✗  " else "✓  ") + name }
                dlg().setTitle("חלק מהשינויים לא בוצעו")
                    .setMessage(if (report.isBlank()) "הפעולה נכשלה" else report)
                    .setPositiveButton("סגור") { _, _ -> recreate() }.setCancelable(false).show()
            }
        }.start()
    }

    // ---------- אחרי ההגדרה: רק מצלמה ----------
    // חלק המצלמה (גם לפני וגם אחרי ההגדרה): בחירה + כפתור "החלפת מצלמה" משלו
    private fun cameraPart(): Pair<View, View> {
        cam = camNow ?: -1
        val now = TextView(this).apply { textSize = 13f; setTextColor(dim); setPadding(dp(2), dp(10), 0, 0) }
        lateinit var swap: TextView
        fun paint() {
            now.text = "בשימוש עכשיו: " + (camNow?.let { CAMERAS[it] } ?: "מצלמה אחרת")
            val can = cam >= 0 && cam != camNow
            swap.isEnabled = can; swap.alpha = if (can) 1f else 0.45f
        }
        swap = button("החלפת מצלמה") { confirmCamera() }
        now.textSize = 12f; now.setPadding(dp(2), dp(6), 0, 0)
        val sec = rowCard("מצלמה", small(CAMERAS, listOf(true, true), { cam }) { cam = it; paint() }, now)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(swap)
            addView(TextView(this@CustomizationActivity).apply {
                text = "בהחלפה הגדרות המצלמה מתאפסות והמכשיר מופעל מחדש."
                textSize = 12f; setTextColor(dim); gravity = Gravity.START; setPadding(dp(4), 0, dp(4), 0)
            })
        }
        paint()
        return sec to box
    }

    private fun buildCameraOnly() {
        val (sec, box) = cameraPart()
        page(header("התאמה אישית"), sec, box)
    }

    private fun confirmCamera() {
        dlg().setTitle("להחליף ל${"מצלמה " + CAMERAS[cam]}?")
            .setMessage("הגדרות המצלמה יתאפסו והמכשיר יופעל מחדש.")
            .setPositiveButton("החלפה") { _, _ ->
                val p = progress()
                Thread {
                    val ok = try { runAsRoot(REMOUNT + cameraCmd(cam)).second.contains("C_OK") } catch (_: Exception) { false }
                    runOnUiThread {
                        if (ok) Thread { runAsRoot("sync; reboot") }.start()
                        else { p.dismiss(); dlg().setMessage("ההחלפה נכשלה").setPositiveButton("סגור", null).show() }
                    }
                }.start()
            }
            .setNegativeButton("ביטול", null).show()
    }
}
