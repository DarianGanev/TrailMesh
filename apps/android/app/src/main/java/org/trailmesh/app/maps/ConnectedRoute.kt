package org.trailmesh.app.maps

internal data class RouteLeg(val id: String, val from: MapPoint, val to: MapPoint)

internal fun routeOptions(
    bounds: Map<String, BoundsE7>,
    crossings: Map<String, List<MapPoint>>,
    from: MapPoint,
    to: MapPoint,
): List<List<RouteLeg>> {
    val starts = bounds.filterValues { it.contains(from) }.keys
    val ends = bounds.filterValues { it.contains(to) }.keys
    val direct = starts.intersect(ends)
    if (direct.isNotEmpty()) return direct.map { listOf(RouteLeg(it, from, to)) }
    need(starts.isNotEmpty() && ends.isNotEmpty() && "rila" in bounds, MapError.OUTSIDE_COVERAGE)

    fun candidates(id: String, endpoint: MapPoint): List<MapPoint> {
        if (id == "rila") return listOf(endpoint)
        return crossings[id].orEmpty()
            .filter { bounds.getValue(id).contains(it) && bounds.getValue("rila").contains(it) }
            .sortedBy { RouteParser.distance(from, it) + RouteParser.distance(it, to) }.take(3)
    }

    val start = if ("rila" in starts) "rila" else starts.first()
    val end = if ("rila" in ends) "rila" else ends.first()
    val left = candidates(start, from)
    val right = candidates(end, to)
    need(left.isNotEmpty() && right.isNotEmpty(), MapError.OUTSIDE_COVERAGE)
    return List(maxOf(left.size, right.size)) { i ->
        val a = left[i % left.size]
        val b = right[i % right.size]
        buildList {
            if (start != "rila") add(RouteLeg(start, from, a))
            add(RouteLeg("rila", a, b))
            if (end != "rila") add(RouteLeg(end, b, to))
        }
    }
}

internal fun joinRoute(legs: List<HikingRoute>): HikingRoute? {
    if (legs.size == 1) return legs.single()
    val points = mutableListOf<MapPoint>()
    val turns = mutableListOf<HikingManeuver>()
    val heights = mutableListOf<Double>()
    for ((i, leg) in legs.withIndex()) {
        if (i > 0 && points.last() != leg.points.first()) return null
        val offset = maxOf(0, points.size - 1)
        points += if (i == 0) leg.points else leg.points.drop(1)
        for (turn in leg.maneuvers) {
            if (turn.arrival && i != legs.lastIndex) continue
            turns += turn.copy(beginIndex = turn.beginIndex + offset, endIndex = turn.endIndex + offset)
        }
        heights += if (i == 0) leg.elevation else leg.elevation.drop(1)
    }
    val profile = if (legs.all { it.elevation.isNotEmpty() } && heights.size <= 10000) heights else emptyList()
    return HikingRoute(points, legs.sumOf { it.distanceKm }, legs.sumOf { it.seconds }, turns, profile)
}
