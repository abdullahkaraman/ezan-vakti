package com.plugin.compass

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.Permission
import app.tauri.annotation.PermissionCallback
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Channel
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

@InvokeArg
class CompassStartArgs {
    lateinit var channel: Channel
}

class UpdateProvider : androidx.core.content.FileProvider()

@InvokeArg
class CountdownArgs {
    lateinit var schedule: String
    var enabled = false
    var userInitiated = false
}

@InvokeArg
class CheckArgs {
    var manual = false
}

@TauriPlugin(
    permissions = [
        Permission(alias = "notifications", strings = [Manifest.permission.POST_NOTIFICATIONS]),
        Permission(
            alias = "location",
            strings = [
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ],
        ),
    ],
)
class CompassPlugin(private val activity: Activity) : Plugin(activity), SensorEventListener {
    @Command
    fun update(invoke: Invoke) {
        val manual = invoke.parseArgs(CheckArgs::class.java).manual
        ApkUpdates.check(activity, manual) { invoke.resolveObject(it) }
    }

    @Command
    fun install(invoke: Invoke) {
        ApkUpdates.install(activity) { invoke.resolveObject(it) }
    }

    @Command
    fun alarms(invoke: Invoke) {
        if (Build.VERSION.SDK_INT >= 31) {
            val intent = android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                android.net.Uri.parse("package:" + activity.packageName))
            try {
                activity.startActivity(intent)
            } catch (_: android.content.ActivityNotFoundException) {
                invoke.reject("Alarm izinleri bu cihazda açılamadı.")
                return
            }
        }
        invoke.resolve()
    }

    @Command
    fun countdown(invoke: Invoke) {
        val args = invoke.parseArgs(CountdownArgs::class.java)
        if (args.enabled && args.userInitiated && Build.VERSION.SDK_INT >= 33 &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            requestPermissionForAlias("notifications", invoke, "notificationResult")
        } else {
            notificationResult(invoke)
        }
    }

    @PermissionCallback
    private fun notificationResult(invoke: Invoke) {
        val args = invoke.parseArgs(CountdownArgs::class.java)
        Countdown.sync(activity, args.schedule, args.enabled)
        val manager = activity.getSystemService(android.app.NotificationManager::class.java)
        if (args.enabled && (!manager.areNotificationsEnabled() || (Build.VERSION.SDK_INT >= 26 &&
            manager.getNotificationChannel("prayer_countdown")?.importance == android.app.NotificationManager.IMPORTANCE_NONE))) {
            invoke.reject("Geri sayım için cihaz ayarlarından Ezan Vakti bildirimlerini aç.")
            return
        }
        val exact = Build.VERSION.SDK_INT < 31 ||
            activity.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()
        invoke.resolve(JSObject().put("exact", exact))
    }

    private val sensors = activity.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val locations = activity.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private val rotationVector = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: sensors.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    private val rotationMatrix = FloatArray(9)
    private val displayMatrix = FloatArray(9)
    private val orientation = FloatArray(3)
    private var channel: Channel? = null
    private var permissionRequest: Invoke? = null
    private var paused = false
    private var locationListener: LocationListener? = null
    private var locationTimeout: Runnable? = null
    private var direction: Direction? = null

    private data class Direction(val declination: Float, val bearing: Double)

    @Command
    fun start(invoke: Invoke) {
        val updates = invoke.parseArgs(CompassStartArgs::class.java).channel
        activity.runOnUiThread {
            stopUpdates()
            channel = updates
            when {
                rotationVector == null -> {
                    fail("Bu cihazda pusula sensörü bulunamadı.")
                    invoke.resolve()
                }
                permissionRequest != null -> invoke.resolve()
                !hasLocationPermission() -> {
                    permissionRequest = invoke
                    try {
                        requestPermissionForAlias("location", invoke, "locationPermissionResult")
                    } catch (_: IllegalStateException) {
                        permissionRequest = null
                        fail("Konum izni istenemedi.")
                        invoke.resolve()
                    }
                }
                else -> {
                    if (!paused) startUpdates()
                    invoke.resolve()
                }
            }
        }
    }

    @PermissionCallback
    private fun locationPermissionResult(invoke: Invoke) {
        if (permissionRequest !== invoke) return
        permissionRequest = null
        if (channel != null) {
            if (!hasLocationPermission()) {
                fail("Kıble yönü için konum izni gerekli.")
            } else if (!paused) {
                startUpdates()
            }
        }
        invoke.resolve()
    }

    @Command
    fun stop(invoke: Invoke) {
        activity.runOnUiThread {
            channel = null
            stopUpdates()
            invoke.resolve()
        }
    }

    override fun onPause(activity: AppCompatActivity) {
        if (activity !== this.activity) return
        paused = true
        stopUpdates()
    }

    override fun onResume(activity: AppCompatActivity) {
        if (activity !== this.activity) return
        paused = false
        if (channel != null && permissionRequest == null) startUpdates()
    }

    override fun onDestroy(activity: AppCompatActivity) {
        if (activity !== this.activity) return
        channel = null
        stopUpdates()
        permissionRequest?.resolve()
        permissionRequest = null
    }

    private fun hasLocationPermission(): Boolean =
        hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ||
            hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED

    @Suppress("MissingPermission")
    private fun startUpdates() {
        if (!hasLocationPermission()) {
            fail("Kıble yönü için konum izni gerekli.")
            return
        }

        if (!sensors.registerListener(this, rotationVector, SensorManager.SENSOR_DELAY_UI, handler)) {
            fail("Pusula sensörü başlatılamadı.")
            return
        }

        val fineLocation = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val providers = locations.getProviders(true).filter {
            it != LocationManager.PASSIVE_PROVIDER &&
                (it != LocationManager.GPS_PROVIDER || fineLocation)
        }
        val listener = object : LocationListener {
            private var lastFix: Location? = null

            override fun onLocationChanged(location: Location) {
                if (locationListener !== this) return
                val previous = lastFix
                if (previous != null && location.elapsedRealtimeNanos < previous.elapsedRealtimeNanos) return
                lastFix = location
                val kaabaLatitude = Math.toRadians(21.4225)
                val longitudeDelta = Math.toRadians(39.8262 - location.longitude)
                val latitude = Math.toRadians(location.latitude)
                val bearing = atan2(
                    sin(longitudeDelta) * cos(kaabaLatitude),
                    cos(latitude) * sin(kaabaLatitude) -
                        sin(latitude) * cos(kaabaLatitude) * cos(longitudeDelta),
                )
                val field = GeomagneticField(
                    location.latitude.toFloat(),
                    location.longitude.toFloat(),
                    location.altitude.toFloat(),
                    System.currentTimeMillis(),
                )
                direction = Direction(field.declination, degrees(Math.toDegrees(bearing)))
                locationTimeout?.let(handler::removeCallbacks)
                locationTimeout = null
            }

            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) {
                if (locationListener === this && providers.none(locations::isProviderEnabled)) {
                    fail("Kıble yönü için konum hizmetlerini açın.")
                }
            }

            @Deprecated("Android no longer sends provider status updates")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        locationListener = listener
        var listening = false
        for (provider in providers) {
            try {
                locations.requestLocationUpdates(provider, 15_000L, 50f, listener, Looper.getMainLooper())
                listening = true
            } catch (_: SecurityException) {
                // The available providers can require different location permissions.
            } catch (_: IllegalArgumentException) {
                // A provider can disappear between enumeration and registration.
            }
        }
        if (!listening) {
            fail("Kıble yönü için konum hizmetlerini açın.")
            return
        }
        val timeout = Runnable { fail("Konum alınamadı. Konum hizmetlerini kontrol edip tekrar deneyin.") }
        locationTimeout = timeout
        handler.postDelayed(timeout, 30_000L)
    }

    private fun stopUpdates() {
        sensors.unregisterListener(this)
        locationListener?.let(locations::removeUpdates)
        locationListener = null
        locationTimeout?.let(handler::removeCallbacks)
        locationTimeout = null
        direction = null
    }

    private fun fail(message: String) {
        stopUpdates()
        val updates = channel
        channel = null
        updates?.send(JSObject().put("error", message))
    }

    override fun onSensorChanged(event: SensorEvent) {
        val updates = channel ?: return
        val current = direction ?: return
        if (event.accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE) {
            updates.send(JSObject().put("error", "Pusula ölçümü güvenilir değil. Metal eşyalardan uzaklaşıp telefonu sekiz çizerek hareket ettirin."))
            return
        }
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        @Suppress("DEPRECATION")
        val rotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display?.rotation ?: Surface.ROTATION_0
        } else {
            activity.windowManager.defaultDisplay.rotation
        }
        val (x, y) = when (rotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        if (!SensorManager.remapCoordinateSystem(rotationMatrix, x, y, displayMatrix)) return
        SensorManager.getOrientation(displayMatrix, orientation)
        val heading = degrees(Math.toDegrees(orientation[0].toDouble()) + current.declination)
        updates.send(JSObject().put("heading", heading).put("bearing", current.bearing))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun degrees(angle: Double): Double = (angle + 360.0) % 360.0
}
