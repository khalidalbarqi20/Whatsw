package com.example.wawidget

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** شاشة شفافة بدون واجهة: تنفّذ ضغطات الويدجت (فتح رابط، عرض وسيط، حفظ) ثم تقفل نفسها */
class OpenActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        try { handle(intent) } catch (e: Exception) { toast(applicationContext, "تعذّر تنفيذ الأمر") }
        finish()
    }

    private fun toast(c: Context, m: String) =
        Handler(Looper.getMainLooper()).post { Toast.makeText(c, m, Toast.LENGTH_LONG).show() }

    private fun handle(i: Intent) {
        val ctx = applicationContext
        when (i.getStringExtra("act")) {
            "detail" -> {
                val chat = i.getStringExtra("chat") ?: return
                Cfg.setDetail(ctx, chat, i.getLongExtra("t", 0L))
                UnreadWidget.refresh(ctx)
            }
            "link" -> {
                val u = i.getStringExtra("url") ?: return
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Links.fix(u))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: ActivityNotFoundException) {
                    toast(ctx, "ما فيه تطبيق يفتح هذا الرابط")
                }
            }
            "view" -> {
                Player.stop()
                Cfg.setViewMedia(ctx, i.getLongExtra("mid", -1L))
                UnreadWidget.refresh(ctx)
            }
            "open" -> {
                val id = i.getLongExtra("mid", -1L)
                if (Media.find(ctx, id) == null) return
                startActivity(
                    Intent(ctx, MediaActivity::class.java).putExtra("mid", id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            "dl" -> {
                val m = Media.find(ctx, i.getLongExtra("mid", -1L)) ?: return
                if (m.pub) { toast(ctx, "محفوظة في المعرض مسبقاً («WhatsApp Saved»)"); return }
                Thread {
                    if (Media.pubCopy(ctx, m)) toast(ctx, "تم الحفظ في «WhatsApp Saved»") else toast(ctx, "تعذّر الحفظ")
                }.start()
            }
        }
    }
}
