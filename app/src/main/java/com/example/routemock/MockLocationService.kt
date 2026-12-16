package com.example.routemock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import org.osmdroid.util.GeoPoint

/** 경로를 따라 일정한 속도로 모의 위치를 보내는 포그라운드 서비스 */
class MockLocationService : Service() {

    companion object {
        const val EXTRA_LATS = "lats"
        const val EXTRA_LONS = "lons"
        const val EXTRA_SPEED_MPS = "speed_mps"
        const val EXTRA_LOOP = "loop"
        const val ACTION_STOP = "com.example.routemock.STOP"

        private const val CHANNEL_ID = "mock_route"
        private const val NOTIFICATION_ID = 1
        private const val TICK_MS = 1000L

        @Volatile var running = false
        @Volatile var current: GeoPoint? = null
        @Volatile var travelled = 0.0
        @Volatile var totalDistance = 0.0
        @Volatile var arrived = false
        @Volatile var lastError: String? = null
    }

    private lateinit var lm: LocationManager
    private val handler = Handler(Looper.getMainLooper())
    private var points: List<GeoPoint> = emptyList()
    private var cum = DoubleArray(0)
    private var speedMps = 1.4
    private var loop = false
    private var startElapsed = 0L
    private val activeProviders = mutableListOf<String>()
    private var fused: FusedLocationProviderClient? = null

    private val tick = object : Runnable {
        override fun run() {
            val elapsedSec = (SystemClock.elapsedRealtime() - startElapsed) / 1000.0
            var d = speedMps * elapsedSec
            val total = cum.last()
            var done = false
            if (loop && total > 0) {
                d %= total
            } else if (d >= total) {
                d = total
                done = true
            }
            val (pos, bearing) = RouteMath.pointAt(points, cum, d)
            push(pos, bearing, if (done) 0f else speedMps.toFloat())
            current = pos
            travelled = d
            arrived = done
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val lats = intent.getDoubleArrayExtra(EXTRA_LATS)
        val lons = intent.getDoubleArrayExtra(EXTRA_LONS)
        if (lats == null || lons == null || lats.size < 2) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()

        handler.removeCallbacks(tick)
        points = lats.indices.map { GeoPoint(lats[it], lons[it]) }
        cum = RouteMath.cumulative(points)
        speedMps = intent.getDoubleExtra(EXTRA_SPEED_MPS, 1.4)
        loop = intent.getBooleanExtra(EXTRA_LOOP, false)
        totalDistance = cum.last()
        travelled = 0.0
        arrived = false

        lm = getSystemService(LOCATION_SERVICE) as LocationManager
        if (!setupProviders()) {
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        startElapsed = SystemClock.elapsedRealtime()
        handler.post(tick)
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun setupProviders(): Boolean {
        removeProviders()
        val names = mutableListOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        if (Build.VERSION.SDK_INT >= 31) names.add(LocationManager.FUSED_PROVIDER)
        for (p in names) {
            try {
                try { lm.removeTestProvider(p) } catch (_: Exception) {}
                lm.addTestProvider(
                    p, false, false, false, false, true, true, true,
                    Criteria.POWER_LOW, Criteria.ACCURACY_FINE
                )
                lm.setTestProviderEnabled(p, true)
                activeProviders.add(p)
            } catch (e: SecurityException) {
                lastError = "이 앱이 '모의 위치 앱'으로 선택되어 있지 않습니다.\n" +
                    "설정 > 개발자 옵션 > 모의 위치 앱 선택에서 '경로 위치 이동'을 고르세요."
                removeProviders()
                return false
            } catch (_: Exception) {
                // 네트워크 제공자 등 일부 기기에서 지원하지 않으면 건너뜀
            }
        }
        if (activeProviders.isEmpty()) {
            lastError = "모의 위치를 설정할 수 없습니다."
            return false
        }
        // 구글 지도 등 Google Play 서비스의 통합 위치를 쓰는 앱에도 모의 위치를 넣는다
        try {
            fused = LocationServices.getFusedLocationProviderClient(this).also { it.setMockMode(true) }
        } catch (_: Exception) {
            fused = null
        }
        return true
    }

    private fun push(pos: GeoPoint, bearing: Float, speed: Float) {
        for (p in activeProviders) {
            val loc = Location(p).apply {
                latitude = pos.latitude
                longitude = pos.longitude
                altitude = 30.0
                accuracy = 3f
                this.speed = speed
                this.bearing = bearing
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                bearingAccuracyDegrees = 1f
                speedAccuracyMetersPerSecond = 0.3f
                verticalAccuracyMeters = 3f
            }
            try {
                lm.setTestProviderLocation(p, loc)
            } catch (_: Exception) {
            }
            if (p == LocationManager.GPS_PROVIDER) {
                try { fused?.setMockLocation(loc) } catch (_: Exception) {}
            }
        }
    }

    private fun removeProviders() {
        try { fused?.setMockMode(false) } catch (_: Exception) {}
        fused = null
        if (!::lm.isInitialized) return
        for (p in activeProviders) {
            try { lm.setTestProviderEnabled(p, false) } catch (_: Exception) {}
            try { lm.removeTestProvider(p) } catch (_: Exception) {}
        }
        activeProviders.clear()
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "경로 이동", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MockLocationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("경로 따라 위치 이동 중")
            .setContentText("눌러서 앱 열기")
            .setContentIntent(openApp)
            .addAction(Notification.Action.Builder(null, "정지", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        removeProviders()
        running = false
        current = null
        arrived = false
        super.onDestroy()
    }
}
