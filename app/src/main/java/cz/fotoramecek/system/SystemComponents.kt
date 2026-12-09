package cz.fotoramecek.system

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import cz.fotoramecek.R
import cz.fotoramecek.core.NightSchedule
import cz.fotoramecek.data.NightMode
import cz.fotoramecek.frameApp
import cz.fotoramecek.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** Periodický sken složek (WorkManager, nejméně po 15 minutách). */
class RescanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return runCatching { applicationContext.frameApp.photos.scan() }
            .fold(onSuccess = { Result.success() }, onFailure = {
                applicationContext.frameApp.log.log("Periodický sken selhal", it)
                Result.retry()
            })
    }

    companion object {
        private const val NAME = "rescan"

        fun schedule(context: Context, intervalMin: Int) {
            val request = PeriodicWorkRequestBuilder<RescanWorker>(intervalMin.coerceAtLeast(15).toLong(), TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}

/** Spuštění rámečku z pozadí (po startu, ráno). Na Androidu 10+ jen s výjimkou od systému. */
object FrameLauncher {
    fun canStartFromBackground(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(context) || HomeMode.isEnabled(context)

    fun launchIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)

    /** Spustí rámeček; když to systém nedovolí, ukáže upozornění „Klepnutím spustíte Fotorámeček“. */
    fun startOrNotify(context: Context) {
        if (canStartFromBackground(context)) {
            val started = runCatching { context.startActivity(launchIntent(context)) }.isSuccess
            if (started) return
        }
        Notifications.showTapToStart(context)
    }
}

object Notifications {
    private const val CHANNEL = "start"
    private const val ID_START = 1

    @SuppressLint("MissingPermission") // oprávnění se ověřuje na začátku funkce
    fun showTapToStart(context: Context) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            context.frameApp.log.log("Rámeček nešel spustit a upozornění není povolené")
            return
        }
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(context.getString(R.string.notification_channel_start))
                .build(),
        )
        val pending = PendingIntent.getActivity(
            context, 0, FrameLauncher.launchIntent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.notification_tap_to_start))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        manager.notify(ID_START, notification)
    }
}

/** Po startu tabletu: naplánovat úlohy a spustit rámeček. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val app = context.frameApp
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                val s = app.settings.current()
                RescanWorker.schedule(context, s.scanIntervalMin)
                NightScheduler.schedule(context, s.nightMode, s.nightStartMinutes, s.nightEndMinutes)
                app.log.log("Start zařízení (${intent.action}), autostart=${s.autostartOnBoot}")
                // V režimu domácí aplikace spustí rámeček sám systém.
                if (intent.action == Intent.ACTION_BOOT_COMPLETED && s.autostartOnBoot && s.onboardingDone && !HomeMode.isEnabled(context)) {
                    FrameLauncher.startOrNotify(context)
                }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Ranní probuzení displeje v režimu „Vypnout displej“. */
object NightScheduler {
    private const val REQUEST = 7
    private const val WINDOW_MILLIS = 5 * 60 * 1000L

    fun schedule(context: Context, mode: NightMode, startMin: Int, endMin: Int) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, REQUEST, Intent(context, NightAlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        alarm.cancel(intent)
        if (mode != NightMode.SCREEN_OFF) return
        val start = LocalTime.of(startMin / 60, startMin % 60)
        val end = LocalTime.of(endMin / 60, endMin % 60)
        val now = ZonedDateTime.now()
        // Nejbližší konec noci (ranní probuzení).
        var next = NightSchedule.nextChange(now, start, end) ?: return
        if (NightSchedule.isNight(next, start, end)) next = NightSchedule.nextChange(next, start, end) ?: return
        // Nepřesný alarm s oknem: na Androidu 12+ nepotřebuje oprávnění pro přesné alarmy.
        alarm.setWindow(AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), WINDOW_MILLIS, intent)
    }
}

class NightAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.frameApp
        app.log.log("Ranní probuzení displeje")
        val power = context.getSystemService(PowerManager::class.java)
        @Suppress("DEPRECATION")
        val wake = power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "fotoramecek:morning",
        )
        wake.acquire(10_000)
        FrameLauncher.startOrNotify(context)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                val s = app.settings.current()
                NightScheduler.schedule(context, s.nightMode, s.nightStartMinutes, s.nightEndMinutes)
            } finally {
                pending.finish()
            }
        }
    }
}

/** Režim domácí aplikace: zapíná/vypíná alias s kategorií HOME. */
object HomeMode {
    private fun component(context: Context) = ComponentName(context, "cz.fotoramecek.HomeAlias")

    fun isEnabled(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(component(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun setEnabled(context: Context, enabled: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            component(context),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    /** Otevře systémovou volbu výchozí domovské aplikace. */
    fun openHomeSettings(context: Context) {
        val intents = listOf(
            Intent(Settings.ACTION_HOME_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (i in intents) {
            if (runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
    }
}
