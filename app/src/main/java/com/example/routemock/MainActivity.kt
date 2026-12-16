package com.example.routemock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var map: MapView
    private lateinit var status: TextView
    private lateinit var speedInput: EditText
    private lateinit var loopBox: CheckBox
    private lateinit var roundTripBox: CheckBox
    private lateinit var modeGroup: RadioGroup
    private lateinit var startStop: Button

    private val waypoints = mutableListOf<GeoPoint>()
    private val waypointMarkers = mutableListOf<Marker>()
    private var path: List<GeoPoint> = emptyList()
    private lateinit var routeLine: Polyline
    private lateinit var posMarker: Marker

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var routeRequest = 0
    private var routing = false
    private var tileIndex = 0
    private val tileNames = arrayOf("기본", "Esri", "지형")
    private val tileSources = arrayOf(
        XYTileSource("Mapnik", 0, 19, 256, ".png",
            arrayOf("https://tile.openstreetmap.org/"), "© OpenStreetMap contributors"),
        object : OnlineTileSourceBase("EsriStreet", 0, 19, 256, "",
            arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/"),
            "Esri, © OpenStreetMap contributors") {
            override fun getTileURLString(index: Long): String =
                baseUrl + MapTileIndex.getZoom(index) + "/" + MapTileIndex.getY(index) + "/" + MapTileIndex.getX(index)
        },
        XYTileSource("OpenTopoMap", 0, 17, 256, ".png",
            arrayOf("https://a.tile.opentopomap.org/", "https://b.tile.opentopomap.org/", "https://c.tile.opentopomap.org/"),
            "© OpenStreetMap contributors, © OpenTopoMap")
    )

    private val refresher = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = "RouteMockApp/1.4 (+https://github.com/onetwo2008/route-mote-app)"
        Configuration.getInstance().additionalHttpRequestProperties["Referer"] = "https://github.com/onetwo2008/route-mote-app"
        setContentView(R.layout.activity_main)
        // Android 15부터 앱 화면이 하단 내비게이션 바 아래까지 그려지므로, 그만큼 띄운다
        findViewById<View>(R.id.root).setOnApplyWindowInsetsListener { v, insets ->
            val bottom: Int
            val left: Int
            val right: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                bottom = i.bottom; left = i.left; right = i.right
            } else {
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
            }
            v.setPadding(left, 0, right, bottom)
            insets
        }

        map = findViewById(R.id.map)
        status = findViewById(R.id.status)
        speedInput = findViewById(R.id.speed)
        loopBox = findViewById(R.id.loop)
        roundTripBox = findViewById(R.id.roundTrip)
        modeGroup = findViewById(R.id.modeGroup)
        startStop = findViewById(R.id.startStop)

        tileIndex = getSharedPreferences("app", MODE_PRIVATE).getInt("tiles", 0) % tileSources.size
        map.setTileSource(tileSources[tileIndex])
        map.isTilesScaledToDpi = true
        map.overlays.add(CopyrightOverlay(this))
        findViewById<Button>(R.id.tiles).apply {
            text = "지도: ${tileNames[tileIndex]}"
            setOnClickListener {
                tileIndex = (tileIndex + 1) % tileSources.size
                getSharedPreferences("app", MODE_PRIVATE).edit().putInt("tiles", tileIndex).apply()
                map.setTileSource(tileSources[tileIndex])
                text = "지도: ${tileNames[tileIndex]}"
            }
        }
        map.setMultiTouchControls(true)
        map.controller.setZoom(16.0)
        map.controller.setCenter(GeoPoint(36.3504, 127.3845)) // 대전시청

        routeLine = Polyline(map).apply {
            outlinePaint.color = Color.rgb(30, 110, 240)
            outlinePaint.strokeWidth = 10f
        }
        posMarker = Marker(map).apply {
            icon = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.RED)
                setStroke(4, Color.WHITE)
                setSize(44, 44)
            }
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            title = "현재 위치(모의)"
        }
        map.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                addWaypoint(p); return true
            }
            override fun longPressHelper(p: GeoPoint): Boolean = false
        }))
        map.overlays.add(routeLine)

        findViewById<Button>(R.id.undo).setOnClickListener {
            if (waypoints.isNotEmpty()) {
                waypoints.removeAt(waypoints.size - 1)
                map.overlays.remove(waypointMarkers.removeAt(waypointMarkers.size - 1))
                rebuildPath()
            }
        }
        findViewById<Button>(R.id.clear).setOnClickListener {
            waypoints.clear()
            waypointMarkers.forEach { map.overlays.remove(it) }
            waypointMarkers.clear()
            rebuildPath()
        }
        modeGroup.setOnCheckedChangeListener { _, _ -> rebuildPath() }
        startStop.setOnClickListener {
            if (MockLocationService.running) stopMoving() else startMoving()
        }

        requestNeededPermissions()
        centerOnRealLocation()
    }

    private fun addWaypoint(p: GeoPoint) {
        waypoints.add(p)
        val m = Marker(map).apply {
            position = p
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            title = "지점 ${waypoints.size}"
        }
        waypointMarkers.add(m)
        map.overlays.add(m)
        rebuildPath()
    }

    private fun rebuildPath() {
        val req = ++routeRequest
        val pts = waypoints.toList()
        when {
            pts.size < 2 || modeGroup.checkedRadioButtonId == R.id.modeStraight -> {
                routing = false
                setPath(pts)
            }
            else -> {
                routing = true
                val foot = modeGroup.checkedRadioButtonId == R.id.modeFoot
                refreshStatus()
                executor.execute {
                    val result = try {
                        Result.success(RoadRouter.fetch(pts, foot))
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    runOnUiThread {
                        if (req != routeRequest) return@runOnUiThread
                        routing = false
                        result.onSuccess { setPath(it) }.onFailure {
                            Toast.makeText(this, "도로 경로를 못 받아 직선으로 연결합니다: ${it.message}", Toast.LENGTH_LONG).show()
                            setPath(pts)
                        }
                    }
                }
            }
        }
    }

    private fun setPath(p: List<GeoPoint>) {
        path = p
        routeLine.setPoints(p)
        map.invalidate()
        refreshStatus()
    }

    private fun startMoving() {
        if (routing) { toast("경로를 계산하는 중입니다"); return }
        if (path.size < 2) { toast("지도를 눌러 지점을 2개 이상 찍어 주세요"); return }
        val kmh = speedInput.text.toString().toDoubleOrNull()
        if (kmh == null || kmh <= 0) { toast("속도를 입력해 주세요"); return }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions(); toast("위치 권한을 허용해 주세요"); return
        }
        var route = path
        if (roundTripBox.isChecked) route = path + path.reversed().drop(1)
        val intent = Intent(this, MockLocationService::class.java)
            .putExtra(MockLocationService.EXTRA_LATS, route.map { it.latitude }.toDoubleArray())
            .putExtra(MockLocationService.EXTRA_LONS, route.map { it.longitude }.toDoubleArray())
            .putExtra(MockLocationService.EXTRA_SPEED_MPS, kmh / 3.6)
            .putExtra(MockLocationService.EXTRA_LOOP, loopBox.isChecked)
        startForegroundService(intent)
        if (!map.overlays.contains(posMarker)) map.overlays.add(posMarker)
    }

    private fun stopMoving() {
        startService(Intent(this, MockLocationService::class.java).setAction(MockLocationService.ACTION_STOP))
        map.overlays.remove(posMarker)
        map.invalidate()
    }

    private fun refreshStatus() {
        MockLocationService.lastError?.let { err ->
            MockLocationService.lastError = null
            AlertDialog.Builder(this)
                .setTitle("모의 위치 설정 필요")
                .setMessage(err)
                .setPositiveButton("개발자 옵션 열기") { _, _ ->
                    try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                    catch (_: Exception) { toast("설정에서 개발자 옵션을 먼저 켜 주세요") }
                }
                .setNegativeButton("닫기", null)
                .show()
        }
        if (MockLocationService.running) {
            startStop.text = "정지"
            val cur = MockLocationService.current
            if (cur != null) {
                if (!map.overlays.contains(posMarker)) map.overlays.add(posMarker)
                posMarker.position = cur
                map.invalidate()
            }
            val total = MockLocationService.totalDistance
            val done = MockLocationService.travelled
            status.text = if (MockLocationService.arrived) "도착 (${fmtDist(total)}). 정지를 누르면 실제 위치로 돌아갑니다"
            else "이동 중: ${fmtDist(done)} / ${fmtDist(total)}"
        } else {
            startStop.text = "시작"
            map.overlays.remove(posMarker)
            status.text = when {
                routing -> "도로 경로 계산 중..."
                path.size < 2 -> "지도를 눌러 경로 지점을 추가하세요 (${waypoints.size}개)"
                else -> {
                    var total = RouteMath.cumulative(path).last()
                    if (roundTripBox.isChecked) total *= 2
                    val kmh = speedInput.text.toString().toDoubleOrNull()
                    val eta = if (kmh != null && kmh > 0) " · 약 ${fmtTime(total / (kmh / 3.6))}" else ""
                    "경로 ${fmtDist(total)}$eta"
                }
            }
        }
    }

    private fun fmtDist(m: Double) = if (m >= 1000) String.format("%.2fkm", m / 1000) else "${m.toInt()}m"

    private fun fmtTime(sec: Double): String {
        val s = sec.toInt()
        return if (s >= 3600) "${s / 3600}시간 ${(s % 3600) / 60}분" else "${s / 60}분 ${s % 60}초"
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        centerOnRealLocation()
    }

    private fun centerOnRealLocation() {
        if (MockLocationService.running) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val loc = try {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        } catch (_: SecurityException) { null }
        if (loc != null) map.controller.setCenter(GeoPoint(loc.latitude, loc.longitude))
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onResume() {
        super.onResume()
        map.onResume()
        handler.post(refresher)
    }

    override fun onPause() {
        handler.removeCallbacks(refresher)
        map.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
