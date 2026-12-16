package com.example.routemock

import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.net.HttpURLConnection
import java.net.URL

/** OpenStreetMap 기반 무료 길찾기 서버(OSRM)로 도로를 따르는 경로를 받아온다. */
object RoadRouter {
    fun fetch(waypoints: List<GeoPoint>, foot: Boolean): List<GeoPoint> {
        val base = if (foot) "https://routing.openstreetmap.de/routed-foot"
        else "https://routing.openstreetmap.de/routed-car"
        val coords = waypoints.joinToString(";") { "${it.longitude},${it.latitude}" }
        val url = URL("$base/route/v1/driving/$coords?overview=full&geometries=geojson")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("User-Agent", "RouteMock/1.0 (Android)")
        try {
            if (conn.responseCode != 200) throw IllegalStateException("서버 응답 ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            if (json.optString("code") != "Ok") throw IllegalStateException(json.optString("message", "경로 없음"))
            val coordsArr = json.getJSONArray("routes").getJSONObject(0)
                .getJSONObject("geometry").getJSONArray("coordinates")
            val result = ArrayList<GeoPoint>(coordsArr.length())
            for (i in 0 until coordsArr.length()) {
                val c = coordsArr.getJSONArray(i)
                result.add(GeoPoint(c.getDouble(1), c.getDouble(0)))
            }
            return result
        } finally {
            conn.disconnect()
        }
    }
}
