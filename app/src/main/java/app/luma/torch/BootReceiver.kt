package app.luma.torch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Torch.init(c)
        if (Torch.shake) c.startForegroundService(Intent(c, FlashService::class.java))
        // המקלדת הקולית מופעלת אוטומטית (גם אחרי עדכון של עזרים), אלא אם כובתה ידנית
        try { app.luma.torch.dictation.VoiceIme.ensureDefault(c) } catch (_: Exception) {}
        try { app.luma.torch.assistant.Assistant.rearm(c) } catch (_: Exception) {}
        try { app.luma.torch.assistant.Assistant.ensureDefault(c) } catch (_: Exception) {}
        try { app.luma.torch.assistant.Hotword.sync(c) } catch (_: Exception) {}
        // אחרי החלפת מצלמה: מתן הרשאות האחסון למצלמה (פעם אחת, ברקע)
        if (i.action == Intent.ACTION_BOOT_COMPLETED) {
            // אנדרואיד נותן לשידור הזה עד כדקה: משחררים אותו אחרי 40 שניות לכל היותר (הפעולה ממשיכה ברקע),
            // כדי ש-root איטי בהדלקה לא יגרום למערכת לסגור את עזרים
            val done = goAsync()
            val once = java.util.concurrent.atomic.AtomicBoolean(false)
            val finish = { if (once.compareAndSet(false, true)) done.finish() }
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ finish() }, 40_000)
            Thread { try { CustomizationActivity.onBoot(c) } catch (_: Exception) {} finally { finish() } }.start()
        }
    }
}
