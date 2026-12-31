package org.trailmesh.app.maps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import kotlin.math.*

internal fun hikingSeconds(km: Double, from: Double, to: Double): Double {
    val rise = to - from
    val altitude = (from + to) / 2
    val highKm = ((altitude - 1500) / 1000).coerceIn(0.0, 1.25)
    val alpine = ((altitude - 1900) / 600).coerceIn(0.0, 1.0)

    // Charge only the vertical metres beyond a 15% grade, in either direction.
    val steepMetres = max(0.0, abs(rise) - 150 * km)
    val walking = 690 * km + max(6 * rise, -3 * rise)
    val terrain = 3 * steepMetres + alpine * (100 * km + abs(rise))
    return (walking + terrain) * (1 + 0.15 * highKm)
}

private fun List<Double>.profileSeconds(km: Double, fractionLeft: Double): Double {
    val stepKm = km / lastIndex
    val start = (1 - fractionLeft) * lastIndex
    var time = 0.0
    for (i in start.toInt() + 1..lastIndex) {
        time += hikingSeconds(stepKm, this[i - 1], this[i]) * min(1.0, i - start)
    }
    return time
}

internal fun HikingRoute.withHikingTime(terrain: File): HikingRoute {
    val heights = if (elevation.size >= 2 && elevation.any { it != elevation.first() }) elevation else {
        try {
            RandomAccessFile(terrain, "r").use { Terrain(it).profile(points) }
        } catch (_: java.io.IOException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }
    if (heights.size < 2) return if (elevation.isEmpty()) this else copy(elevation = emptyList())
    val smooth = heights.mapIndexed { i, h ->
        if (i == 0 || i == heights.lastIndex) h
        else h.coerceIn(min(heights[i - 1], heights[i + 1]), max(heights[i - 1], heights[i + 1]))
    }
    return copy(seconds = smooth.profileSeconds(distanceKm, 1.0), elevation = smooth)
}

internal fun HikingRoute.remainingSeconds(km: Double): Double {
    if (distanceKm <= 0 || !km.isFinite()) return 0.0
    val fraction = (km / distanceKm).coerceIn(0.0, 1.0)
    if (elevation.size < 2) return seconds * fraction
    return elevation.profileSeconds(distanceKm, fraction)
}

// The region builder writes a flat PMTiles v3 directory of Terrarium PNGs.
private class Terrain(private val file: RandomAccessFile) {
    private data class Tile(val offset: Long, val length: Int)
    private val tiles = mutableMapOf<Int, Tile>()
    private val cache = linkedMapOf<Int, Bitmap>()

    init {
        val header = ByteBuffer.wrap(ByteArray(127).also { file.readFully(it) }).order(ByteOrder.LITTLE_ENDIAN)
        require(header.getLong(0) == 0x0373656c69544d50L && header.getLong(48) == 0L)
        require(header[97].toInt() == 2 && header[98].toInt() == 1 && header[99].toInt() == 2)
        val root = header.getLong(8)
        val size = header.getLong(16)
        val data = header.getLong(56)
        require(root >= 127 && size in 1..16384L && data in 127..file.length())
        file.seek(root)
        val bytes = ByteArray(size.toInt()).also { file.readFully(it) }
        GZIPInputStream(bytes.inputStream()).use { stream ->
            fun number(): Int {
                var value = 0
                for (shift in 0..28 step 7) {
                    val byte = stream.read()
                    require(byte >= 0 && (shift < 28 || byte < 8))
                    value = value or ((byte and 127) shl shift)
                    if (byte < 128) return value
                }
                throw IllegalArgumentException()
            }
            val count = number()
            require(count in 1..16384)
            var id = 0L
            val ids = IntArray(count) {
                id += number()
                require(id <= Int.MAX_VALUE)
                id.toInt()
            }
            val runs = IntArray(count) { number() }
            val lengths = IntArray(count) { number() }
            var end = data
            var total = 0L
            val limit = file.length()
            for (i in ids.indices) {
                val offset = number()
                val start = if (offset == 0) end else data + offset - 1
                end = start + lengths[i]
                total += runs[i]
                require(total <= 65536 && runs[i] > 0 && lengths[i] in 1..524288 && end <= limit)
                repeat(runs[i]) { tiles[ids[i] + it] = Tile(start, lengths[i]) }
            }
        }
    }

    private fun pixel(px: Int, py: Int): Double {
        var x = px shr 8
        var y = py shr 8
        // Zoom 12 Hilbert index, following the lower zoom levels.
        var id = (4096 * 4096 - 1) / 3
        var s = 2048
        while (s > 0) {
            val rx = if ((x and s) == 0) 0 else 1
            val ry = if ((y and s) == 0) 0 else 1
            id += s * s * ((3 * rx) xor ry)
            if (ry == 0) {
                val old = x
                x = if (rx == 1) 4095 - y else y
                y = if (rx == 1) 4095 - old else old
            }
            s /= 2
        }
        val bitmap = cache.getOrPut(id) {
            val tile = requireNotNull(tiles[id])
            file.seek(tile.offset)
            val bytes = ByteArray(tile.length).also { file.readFully(it) }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            require(options.outWidth == 256 && options.outHeight == 256)
            if (cache.size == 4) cache.remove(cache.keys.first())
            requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        }
        val rgb = bitmap.getPixel(px and 255, py and 255)
        val h = (rgb and 0xffffff) / 256.0 - 32768
        require(rgb ushr 24 == 255 && h > -499 && h <= 9000)
        return h
    }

    private fun height(lat: Double, lon: Double): Double {
        val x = (lon / 360 + 0.5) * 1048576 - 0.5
        val y = (1 - asinh(tan(Math.toRadians(lat))) / PI) * 524288 - 0.5
        val col = floor(x).toInt()
        val row = floor(y).toInt()
        fun line(r: Int) = pixel(col, r) * (1 - (x - col)) + pixel(col + 1, r) * (x - col)
        return line(row) * (1 - (y - row)) + line(row + 1) * (y - row)
    }

    fun profile(points: List<MapPoint>): List<Double> {
        val lengths = points.zipWithNext(RouteParser::distance)
        val total = lengths.sum()
        require(total > 0)
        val steps = ceil(total / 30).toInt().coerceIn(1, 9999)
        var segment = 0
        var walked = 0.0
        return List(steps + 1) { i ->
            val target = total * i / steps
            while (segment < lengths.lastIndex && walked + lengths[segment] < target) {
                walked += lengths[segment++]
            }
            val a = points[segment]
            val b = points[segment + 1]
            val f = if (lengths[segment] == 0.0) 0.0 else ((target - walked) / lengths[segment]).coerceIn(0.0, 1.0)
            height((a.latE7 + f * (b.latE7 - a.latE7)) / 1e7, (a.lonE7 + f * (b.lonE7 - a.lonE7)) / 1e7)
        }
    }
}
