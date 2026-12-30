package org.trailmesh.app.maps

import android.content.SharedPreferences

internal data class SavedPlan(val origin: String?, val stops: List<String>, val destination: String, val grade: Int) {
    val key get() = (listOf(origin.orEmpty()) + stops + destination + grade.toString()).joinToString("|")

    companion object {
        fun parse(key: String): SavedPlan? {
            val parts = key.split('|')
            val grade = parts.last().toIntOrNull() ?: return null
            if (parts.size < 3 || grade !in 0..6 || parts.drop(1).dropLast(1).any { it.isBlank() }) return null
            return SavedPlan(parts.first().ifEmpty { null }, parts.subList(1, parts.size - 2), parts[parts.size - 2], grade)
        }
    }
}

internal class SavedPlans(private val prefs: SharedPreferences) {
    fun all(): List<SavedPlan> {
        val routes = prefs.getString("routes", null)
        if (routes != null) return routes.lines().mapNotNull(SavedPlan::parse)
        val end = prefs.getString("destination", null) ?: return emptyList()
        return listOf(SavedPlan(prefs.getString("origin", null), emptyList(), end,
            prefs.getInt("grade", RouteParser.DEFAULT_HIKING_DIFFICULTY)))
    }

    fun toggle(plan: SavedPlan) {
        val current = all()
        val updated = if (plan in current) current - plan else listOf(plan) + current
        prefs.edit().remove("origin").remove("destination").remove("grade")
            .putString("routes", updated.joinToString("\n") { it.key }).apply()
    }
}
