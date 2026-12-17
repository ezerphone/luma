package app.luma.torch

import android.app.Application
import android.os.Handler
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.io.File

// נקודת הבדיקה היחידה של הקושחה. Application נוצר לפני כל Activity, Service ו-Receiver,
// כך שבקושחה לא מקורית שום חלק באפליקציה לא מגיע לרוץ.
class LumaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (!FirmwareGuard.isGenuine()) {
            Log.e("Luma", "קובץ ההרשאות של הקושחה לא נמצא: האפליקציה נסגרת")
            Process.killProcess(Process.myPid())
            return
        }
        // שומר את פירוט הקריסה האחרונה בקובץ; המסך הראשי מציג אותה בפתיחה הבאה, כדי שאפשר יהיה לדווח עליה בלי adb
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { File(filesDir, "last_crash.txt").writeText(Log.getStackTraceString(e)) } catch (_: Exception) {}
            prev?.uncaughtException(t, e)
        }
        preloadIfNeeded()
    }

    // טעינת מנוע הדיבור (כ-70MB, כ-15 שניות מעבד במכשיר חלש) ומנוע ההבנה מראש —
    // רק כשמשתמשים בתכונה קולית שצריכה אותם מיד: "היי עזר" פעיל, או שהמקלדת הקולית היא המקלדת הנוכחית.
    // בכל מקרה אחר הם נטענים בשימוש הראשון: העוזר, המקלדת ו"היי עזר" כבר קוראים ל-warm() בעצמם ומציגים "טוען".
    private fun preloadIfNeeded() {
        val need = try {
            app.luma.torch.dictation.ModelLocator.isInstalled() && (
                app.luma.torch.assistant.Hotword.enabled(this) || voiceKeyboardIsCurrent())
        } catch (_: Throwable) { false }
        if (!need) return
        // בדקות הראשונות אחרי הדלקה המערכת עצמה עמוסה: מחכים 20 שניות כדי לא להאט את העלייה
        val delay = if (SystemClock.elapsedRealtime() < 120_000L) 20_000L else 0L
        Handler(mainLooper).postDelayed({
            try { app.luma.torch.dictation.SpeechEngine.get(this).warm() } catch (_: Throwable) {}
            Thread {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                try { app.luma.torch.assistant.Assistant.engine(this) } catch (_: Throwable) {}
            }.start()
        }, delay)
    }

    // המקלדת הקולית של עזרים היא המקלדת שנבחרה עכשיו (לא רק מופעלת ברשימת המקלדות)
    private fun voiceKeyboardIsCurrent(): Boolean {
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: return false
        // משווים כרכיב ולא כמחרוזת: המערכת יכולה לשמור את השם בצורה המלאה או המקוצרת
        val me = android.content.ComponentName(this, app.luma.torch.dictation.VoiceKeyboardService::class.java)
        return android.content.ComponentName.unflattenFromString(current) == me
    }
}
