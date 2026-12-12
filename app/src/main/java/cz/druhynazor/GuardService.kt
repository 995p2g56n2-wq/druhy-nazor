package cz.druhynazor

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log

/**
 * Běží na pozadí a sleduje, kdy hovor začne a skončí.
 * Hovor s neznámým číslem: po X minutách zpráva rodině, po zavěšení otázka ANO / NE.
 */
class GuardService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var inUnknownCall = false
    private var wasRinging = false
    private var answered = false
    private var unknownNumber = ""
    private var callStart = 0L
    private var telephony: TelephonyManager? = null
    private var callback: Any? = null

    private val longCall = Runnable {
        val prefs = Prefs(this)
        val minutes = ((System.currentTimeMillis() - callStart) / 60_000).coerceAtLeast(1)
        Family.notify(this, "${prefs.seniorName} mluví $minutes min s neznámým číslem",
            "Číslo: ${unknownNumber.ifBlank { "skryté" }}. Až zavěsí, zkuste jí zavolat.", urgent = false)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        alive = true
        Notify.setup(this)
        val tap = Notify.pending(this, Intent(this, MainActivity::class.java), 0)
        val n = Notification.Builder(this, Notify.CH_GUARD)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Druhý názor hlídá")
            .setContentText("Ochrana před podvody je zapnutá.")
            .setContentIntent(tap)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(Notify.ID_GUARD, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(Notify.ID_GUARD, n)
            }
        } catch (e: Exception) {
            Log.w("DruhyNazor", "Hlídání se nepodařilo spustit", e)
            stopSelf()
            return
        }
        listen()
        SharedList.startUpdates(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun listen() {
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            Log.w("DruhyNazor", "Chybí oprávnění ke stavu telefonu")
            return
        }
        val tm = getSystemService(TelephonyManager::class.java) ?: return
        telephony = tm
        if (Build.VERSION.SDK_INT >= 31) {
            val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) = onState(state)
            }
            tm.registerTelephonyCallback(mainExecutor, cb)
            callback = cb
        } else {
            @Suppress("DEPRECATION")
            val l = object : PhoneStateListener() {
                @Suppress("OVERRIDE_DEPRECATION")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) = onState(state)
            }
            @Suppress("DEPRECATION")
            tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
            callback = l
        }
    }

    private fun onState(state: Int) {
        val prefs = Prefs(this)
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> {
                wasRinging = true
                answered = false
            }
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (wasRinging) answered = true
                val recentUnknown = System.currentTimeMillis() - prefs.lastUnknownTime < 120_000
                // Jen přijatý příchozí hovor, ne když babička sama volá
                if (!inUnknownCall && recentUnknown && wasRinging) {
                    inUnknownCall = true
                    unknownNumber = prefs.lastUnknownNumber
                    callStart = System.currentTimeMillis()
                    handler.postDelayed(longCall, prefs.longCallMinutes * 60_000L)
                    Log.i("DruhyNazor", "Probíhá hovor s neznámým číslem $unknownNumber")
                }
            }
            TelephonyManager.CALL_STATE_IDLE -> {
                handler.removeCallbacks(longCall)
                ScamCallActivity.close()
                if (wasRinging && !answered && prefs.ringingScam &&
                    System.currentTimeMillis() - prefs.lastUnknownTime < 120_000) {
                    missedScamWarning(prefs.lastUnknownNumber)
                }
                wasRinging = false
                answered = false
                prefs.ringingScam = false
                if (inUnknownCall) {
                    inUnknownCall = false
                    prefs.lastUnknownTime = 0L
                    QuestionActivity.launch(this, unknownNumber)
                }
            }
        }
    }

    private fun missedScamWarning(number: String) {
        val tap = Intent(this, ScamCallActivity::class.java)
            .putExtra(ScamCallActivity.EXTRA_NUMBER, number)
            .putExtra(ScamCallActivity.EXTRA_OUTGOING, ScamCallActivity.REASON_MISSED)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        Notify.show(this, Notify.ID_CALL_WARN, Notify.CH_WARN,
            "⚠️ Volal podvodník – NEVOLEJTE ZPÁTKY",
            "Zmeškaný hovor z čísla $number je od podvodníka. Nevolejte mu zpátky.", tap, android.graphics.Color.RED)
    }

    override fun onDestroy() {
        alive = false
        handler.removeCallbacks(longCall)
        val tm = telephony
        val cb = callback
        if (tm != null && cb != null) {
            if (Build.VERSION.SDK_INT >= 31 && cb is TelephonyCallback) {
                tm.unregisterTelephonyCallback(cb)
            } else if (cb is PhoneStateListener) {
                @Suppress("DEPRECATION")
                tm.listen(cb, PhoneStateListener.LISTEN_NONE)
            }
        }
        SharedList.stopUpdates()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
            try {
                if (!alive) startedAt = System.currentTimeMillis()
                context.startForegroundService(Intent(context, GuardService::class.java))
            } catch (e: Exception) {
                Log.w("DruhyNazor", "Hlídání nejde spustit z pozadí", e)
            }
        }

        /** Hlídání běží v tomto procesu. Oznámení samo nestačí: na Androidu 14 ho jde odsunout prstem. */
        @Volatile var alive = false

        /**
         * Kdy jsme hlídání naposledy pouštěli. Po aktualizaci nebo restartu aplikace chvilku nabíhá:
         * do té doby ho brát jako běžící, ať na úvodní obrazovce na vteřinu neblikne
         * „Ochrana není celá zapnutá“ (Staňa 12. 12.). Jestli se opravdu nespustí,
         * kontrola po [STARTUP_GRACE] to ukáže.
         */
        @Volatile var startedAt = 0L
        const val STARTUP_GRACE = 4000L

        fun isRunning(context: Context): Boolean = alive ||
            System.currentTimeMillis() - startedAt in 0 until STARTUP_GRACE ||
            context.getSystemService(NotificationManager::class.java)
                .activeNotifications.any { it.id == Notify.ID_GUARD }
    }
}
