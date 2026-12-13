package com.plugin.compass

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONException

object Countdown {
    private const val PREFS = "prayer_countdown"
    private const val SCHEDULE = "schedule"
    private const val CHANNEL = "prayer_countdown"
    private const val NOTIFICATION_ID = 43218
    private const val MINUTE = 60_000L
    private val handler = Handler(Looper.getMainLooper())
    private var refreshCallback: Runnable? = null

    private data class Prayer(val at: Long, val name: String, val time: String)

    @Synchronized
    fun sync(context: Context, schedule: String, enabled: Boolean) {
        val app = context.applicationContext
        val preferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        preferences.edit().apply {
            if (enabled) putString(SCHEDULE, schedule) else remove(SCHEDULE)
        }.apply()
        refresh(app)
    }

    @Synchronized
    internal fun refresh(context: Context) {
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val tick = PendingIntent.getBroadcast(
            context, 0, Intent(context, CountdownReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        refreshCallback?.let(handler::removeCallbacks)
        refreshCallback = null
        alarms.cancel(tick)

        val now = System.currentTimeMillis()
        val schedule = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SCHEDULE, null)
        val next = schedule?.let { nextPrayer(it, now) }
        if (next == null || !canNotify(context, notifications)) {
            notifications.cancel(NOTIFICATION_ID)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, "Namaz vakti geri sayımı", NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(false) },
            )
            if (notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
                notifications.cancel(NOTIFICATION_ID)
                return
            }
        }

        val remaining = next.at - now
        val minutes = (remaining - 1) / MINUTE + 1
        val nextChange = next.at - (minutes - 1).coerceAtMost(60) * MINUTE
        postNotification(context, notifications, next, minutes, remaining)
        scheduleRefresh(alarms, tick, nextChange)

        val callback = Runnable { refresh(context) }
        refreshCallback = callback
        handler.postDelayed(callback, (nextChange - System.currentTimeMillis()).coerceAtLeast(0))
    }

    private fun nextPrayer(schedule: String, now: Long): Prayer? {
        val entries = try {
            JSONArray(schedule)
        } catch (_: JSONException) {
            return null
        }
        var nearest: Prayer? = null
        for (index in 0 until entries.length()) {
            val entry = entries.optJSONObject(index) ?: continue
            val at = entry.optLong("at")
            val name = entry.optString("name")
            val time = entry.optString("time")
            if (at > now && (nearest == null || at < nearest.at) && name.isNotBlank() && time.isNotBlank()) {
                nearest = Prayer(at, name, time)
            }
        }
        return nearest
    }

    private fun canNotify(context: Context, notifications: NotificationManager): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.N || notifications.areNotificationsEnabled()
    }

    private fun scheduleRefresh(alarms: AlarmManager, tick: PendingIntent, at: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            try {
                // The status icon only needs a precise tick while the device is awake.
                alarms.setExact(AlarmManager.RTC, at, tick)
                return
            } catch (_: SecurityException) {
                // Exact-alarm access can be revoked between the check and the call.
            }
        }
        alarms.set(AlarmManager.RTC, at, tick)
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun postNotification(
        context: Context,
        notifications: NotificationManager,
        prayer: Prayer,
        minutes: Long,
        remaining: Long,
    ) {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL)
        } else {
            Notification.Builder(context).setPriority(Notification.PRIORITY_LOW)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            builder.setSmallIcon(Icon.createWithBitmap(drawIcon(minutes)))
        } else {
            builder.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
        }
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        if (launch != null) {
            builder.setContentIntent(PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE))
        }
        builder
            .setContentTitle(prayer.name)
            .setContentText("Sıradaki vakit · ${prayer.time}")
            .setWhen(prayer.at)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            builder.setUsesChronometer(true).setChronometerCountDown(true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) builder.setTimeoutAfter(remaining)
        notifications.notify(NOTIFICATION_ID, builder.build())
    }

    private fun drawIcon(minutes: Long): Bitmap {
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { scale(4f, 4f) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        if (minutes > 60) {
            val crescent = Path().apply {
                addCircle(12f, 12f, 9.5f, Path.Direction.CW)
                val cutout = Path().apply { addCircle(16f, 8.5f, 8f, Path.Direction.CW) }
                op(cutout, Path.Op.DIFFERENCE)
            }
            canvas.drawPath(crescent, paint)
        } else {
            // A shallow dome and minarets leave most of the mask to the minute digits.
            val mosque = Path().apply {
                moveTo(6f, 8f)
                lineTo(6f, 4.5f)
                lineTo(7.25f, 3f)
                lineTo(8.5f, 4.5f)
                lineTo(8.5f, 6f)
                quadTo(8.5f, 4.25f, 12f, 2.25f)
                quadTo(15.5f, 4.25f, 15.5f, 6f)
                lineTo(15.5f, 4.5f)
                lineTo(16.75f, 3f)
                lineTo(18f, 4.5f)
                lineTo(18f, 8f)
                close()
            }
            canvas.drawPath(mosque, paint)
            paint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            canvas.drawRoundRect(1f, 7f, 23f, 23f, 2f, 2f, paint)
            paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
            paint.textSize = 17f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(minutes.toString(), 12f, 21f, paint)
        }
        return bitmap
    }
}

class CountdownReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Countdown.refresh(context)
    }
}
