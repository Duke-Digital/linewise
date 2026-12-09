package tech.dukedigital.linewise.model

import kotlin.math.max
import kotlin.math.min

/**
 * Which part of a cover picture shows (asked 2026-12-03, built 2026-12-05). The library banner (3:1) and the square
 * artwork for the car and lock screen share one crop: each is the largest region of its shape in the picture, made
 * [zoom] times smaller and centred on ([cx], [cy]) (fractions of the picture's width and height), then moved back
 * inside the picture where it would run over an edge. So zooming in on the banner zooms the square with it.
 */
data class CoverCrop(val cx: Float = 0.5f, val cy: Float = 0.5f, val zoom: Float = 1f) {
    /** A region of a picture, in pixels. */
    data class Region(val left: Float, val top: Float, val width: Float, val height: Float)

    /** The region of shape [aspect] (width over height) in a picture [w] by [h] pixels. */
    fun region(w: Int, h: Int, aspect: Float): Region {
        val (bw, bh) = if (w.toFloat() / h > aspect) h * aspect to h.toFloat() else w.toFloat() to w / aspect
        val z = zoom.coerceIn(1f, MAX_ZOOM)
        val rw = bw / z
        val rh = bh / z
        val left = (cx * w - rw / 2).coerceIn(0f, max(0f, w - rw))
        val top = (cy * h - rh / 2).coerceIn(0f, max(0f, h - rh))
        return Region(left, top, min(rw, w.toFloat()), min(rh, h.toFloat()))
    }

    /** The same crop with its centre moved where the region of shape [aspect] actually sits (after the edges). */
    fun settled(w: Int, h: Int, aspect: Float): CoverCrop {
        val r = region(w, h, aspect)
        return copy(cx = (r.left + r.width / 2) / w, cy = (r.top + r.height / 2) / h, zoom = zoom.coerceIn(1f, MAX_ZOOM))
    }

    fun encode(): String = "$cx,$cy,$zoom"

    companion object {
        val CENTRE = CoverCrop()
        const val MAX_ZOOM = 5f
        const val BANNER_ASPECT = 3f

        /** A stored crop; [CENTRE] for null or anything unreadable. */
        fun decode(s: String?): CoverCrop {
            val p = s?.split(',')?.mapNotNull { it.toFloatOrNull() } ?: return CENTRE
            if (p.size != 3 || p.any { it.isNaN() }) return CENTRE
            return CoverCrop(p[0].coerceIn(0f, 1f), p[1].coerceIn(0f, 1f), p[2].coerceIn(1f, MAX_ZOOM))
        }
    }
}
