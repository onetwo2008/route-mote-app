package com.example.routemock

import org.osmdroid.util.GeoPoint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object RouteMath {
    private const val EARTH_RADIUS_M = 6_371_000.0

    /** 두 지점 사이 거리(m) */
    fun distance(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * atan2(sqrt(h), sqrt(1 - h))
    }

    /** 진행 방향(0~360도, 북쪽 0) */
    fun bearing(a: GeoPoint, b: GeoPoint): Float {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return ((Math.toDegrees(atan2(y, x)) + 360.0) % 360.0).toFloat()
    }

    /** 각 지점까지의 누적 거리 */
    fun cumulative(points: List<GeoPoint>): DoubleArray {
        val cum = DoubleArray(points.size)
        for (i in 1 until points.size) cum[i] = cum[i - 1] + distance(points[i - 1], points[i])
        return cum
    }

    /** 출발점에서 d(m) 떨어진 경로 위의 지점과 그 구간의 진행 방향 */
    fun pointAt(points: List<GeoPoint>, cum: DoubleArray, d: Double): Pair<GeoPoint, Float> {
        if (points.size == 1) return points[0] to 0f
        val total = cum.last()
        val dist = d.coerceIn(0.0, total)
        var lo = 0
        var hi = points.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (cum[mid] <= dist) lo = mid else hi = mid
        }
        val a = points[lo]
        val b = points[hi]
        val seg = cum[hi] - cum[lo]
        val t = if (seg > 0) (dist - cum[lo]) / seg else 0.0
        val p = GeoPoint(
            a.latitude + (b.latitude - a.latitude) * t,
            a.longitude + (b.longitude - a.longitude) * t
        )
        return p to bearing(a, b)
    }
}
