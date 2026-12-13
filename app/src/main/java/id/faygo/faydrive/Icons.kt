package id.faygo.faydrive

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/**
 * Ikon garis gaya Feather (stroke 2, viewBox 24) digambar sendiri —
 * aplikasi ini tidak memakai emoji sebagai ikon.
 */
class IconView(ctx: Context, private val name: String, private val color: Int = Color.WHITE,
               sizeDp: Int = 24) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = color
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; this.color = color
    }
    init {
        val s = (sizeDp * resources.displayMetrics.density).toInt()
        minimumWidth = s; minimumHeight = s
        layoutParams = android.widget.LinearLayout.LayoutParams(s, s)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = minOf(width, height) / 24f
        canvas.save()
        canvas.scale(scale, scale)
        paint.strokeWidth = 2f
        fun line(vararg pts: Float) {
            val p = Path()
            p.moveTo(pts[0], pts[1])
            var i = 2
            while (i < pts.size) { p.lineTo(pts[i], pts[i + 1]); i += 2 }
            canvas.drawPath(p, paint)
        }
        fun circle(cx: Float, cy: Float, r: Float) = canvas.drawCircle(cx, cy, r, paint)
        fun rect(x: Float, y: Float, w: Float, h: Float) =
            canvas.drawRoundRect(x, y, x + w, y + h, 2f, 2f, paint)
        fun dot(cx: Float, cy: Float) = canvas.drawCircle(cx, cy, 1.4f, fill)

        when (name) {
            "cloud" -> {
                val p = Path()
                p.moveTo(6f, 19f); p.lineTo(17.5f, 19f)
                p.cubicTo(20.5f, 19f, 22f, 17f, 22f, 14.8f)
                p.cubicTo(22f, 12.3f, 20f, 10.6f, 17.8f, 10.4f)
                p.cubicTo(17f, 7.4f, 14.4f, 5.5f, 11.3f, 5.5f)
                p.cubicTo(8f, 5.5f, 5.6f, 7.8f, 5.3f, 10.8f)
                p.cubicTo(3.4f, 11.3f, 2f, 13f, 2f, 15.2f)
                p.cubicTo(2f, 17.4f, 3.8f, 19f, 6f, 19f)
                canvas.drawPath(p, paint)
            }
            "folder" -> line(3f,7f, 3f,19f, 21f,19f, 21f,9f, 11f,9f, 9f,7f, 3f,7f)
            "bookmark" -> line(6f,3f, 18f,3f, 18f,21f, 12f,16f, 6f,21f, 6f,3f)
            "file" -> { line(14f,3f, 7f,3f, 7f,21f, 17f,21f, 17f,7f, 14f,3f); line(14f,3f, 14f,7f, 17f,7f) }
            "image" -> { rect(3f,4f,18f,16f); circle(8.5f,9.5f,1.8f); line(3f,17f, 9f,12f, 13f,15f, 16f,12f, 21f,17f) }
            "film" -> { rect(3f,4f,18f,16f); line(7f,4f,7f,20f); line(17f,4f,17f,20f); line(3f,9f,7f,9f); line(3f,15f,7f,15f); line(17f,9f,21f,9f); line(17f,15f,21f,15f) }
            "music" -> { line(9f,18f, 9f,5f, 20f,3f, 20f,16f); circle(6f,18f,3f); circle(17f,16f,3f) }
            "archive" -> { rect(3f,3f,18f,5f); line(5f,8f, 5f,21f, 19f,21f, 19f,8f); line(10f,12f,14f,12f) }
            "settings" -> {
                circle(12f,12f,3.2f)
                for (a in 0 until 8) {
                    val ang = Math.toRadians(a * 45.0)
                    val x1 = 12 + 6.2 * kotlin.math.cos(ang); val y1 = 12 + 6.2 * kotlin.math.sin(ang)
                    val x2 = 12 + 8.6 * kotlin.math.cos(ang); val y2 = 12 + 8.6 * kotlin.math.sin(ang)
                    line(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat())
                }
            }
            "upload" -> { line(12f,16f, 12f,4f); line(6f,9f, 12f,3f, 18f,9f); line(4f,20f, 20f,20f) }
            "download" -> { line(12f,4f, 12f,16f); line(6f,11f, 12f,17f, 18f,11f); line(4f,20f, 20f,20f) }
            "search" -> { circle(11f,11f,7f); line(16.5f,16.5f, 21f,21f) }
            "grid" -> { rect(3f,3f,7f,7f); rect(14f,3f,7f,7f); rect(3f,14f,7f,7f); rect(14f,14f,7f,7f) }
            "list" -> { line(9f,6f,21f,6f); line(9f,12f,21f,12f); line(9f,18f,21f,18f); dot(4.5f,6f); dot(4.5f,12f); dot(4.5f,18f) }
            "play" -> { val p = Path(); p.moveTo(7f,4f); p.lineTo(20f,12f); p.lineTo(7f,20f); p.close(); canvas.drawPath(p, fill) }
            "pause" -> { canvas.drawRect(6f,4f,10f,20f,fill); canvas.drawRect(14f,4f,18f,20f,fill) }
            "heart" -> {
                val p = Path()
                p.moveTo(12f,20.5f)
                p.cubicTo(5f,15.5f, 3f,11.5f, 3f,8.5f)
                p.cubicTo(3f,5.8f, 5.2f,4f, 7.7f,4f)
                p.cubicTo(9.6f,4f, 11.2f,5f, 12f,6.4f)
                p.cubicTo(12.8f,5f, 14.4f,4f, 16.3f,4f)
                p.cubicTo(18.8f,4f, 21f,5.8f, 21f,8.5f)
                p.cubicTo(21f,11.5f, 19f,15.5f, 12f,20.5f)
                canvas.drawPath(p, paint)
            }
            "heart-fill" -> {
                val p = Path()
                p.moveTo(12f,20.5f)
                p.cubicTo(5f,15.5f, 3f,11.5f, 3f,8.5f)
                p.cubicTo(3f,5.8f, 5.2f,4f, 7.7f,4f)
                p.cubicTo(9.6f,4f, 11.2f,5f, 12f,6.4f)
                p.cubicTo(12.8f,5f, 14.4f,4f, 16.3f,4f)
                p.cubicTo(18.8f,4f, 21f,5.8f, 21f,8.5f)
                p.cubicTo(21f,11.5f, 19f,15.5f, 12f,20.5f)
                canvas.drawPath(p, fill)
            }
            "pin" -> { line(9f,4f, 15f,4f, 14f,10f, 18f,14f, 6f,14f, 10f,10f, 9f,4f); line(12f,14f, 12f,21f) }
            "edit" -> { line(17f,3f, 21f,7f, 8f,20f, 3f,21f, 4f,16f, 17f,3f) }
            "trash" -> { line(4f,7f, 20f,7f); line(9f,7f, 9f,4f, 15f,4f, 15f,7f); line(6f,7f, 7f,21f, 17f,21f, 18f,7f); line(10f,11f,10f,17f); line(14f,11f,14f,17f) }
            "info" -> { circle(12f,12f,9f); line(12f,11f,12f,16f); dot(12f,8f) }
            "x" -> { line(5f,5f,19f,19f); line(19f,5f,5f,19f) }
            "check" -> line(4f,12.5f, 9.5f,18f, 20f,6f)
            "chevron-left" -> line(15f,5f, 8f,12f, 15f,19f)
            "chevron-right" -> line(9f,5f, 16f,12f, 9f,19f)
            "more" -> { dot(12f,5f); dot(12f,12f); dot(12f,19f) }
            "eye" -> { val p = Path(); p.moveTo(2f,12f); p.cubicTo(5f,6f, 9f,4f, 12f,4f); p.cubicTo(15f,4f, 19f,6f, 22f,12f); p.cubicTo(19f,18f, 15f,20f, 12f,20f); p.cubicTo(9f,20f, 5f,18f, 2f,12f); canvas.drawPath(p, paint); circle(12f,12f,3f) }
            "external" -> { line(14f,4f, 20f,4f, 20f,10f); line(20f,4f, 11f,13f); line(19f,13f, 19f,20f, 4f,20f, 4f,5f, 11f,5f) }
            "wifi" -> {
                for (r in listOf(5f, 8.5f, 12f)) {
                    canvas.drawArc(12f - r, 15f - r, 12f + r, 15f + r, 225f, 90f, false, paint)
                }
                dot(12f, 18.5f)
            }
            "smartphone" -> { rect(7f,2f,10f,20f); dot(12f,18.5f) }
            "hard-drive" -> { line(4f,13f, 6f,5f, 18f,5f, 20f,13f, 20f,19f, 4f,19f, 4f,13f); line(4f,13f,20f,13f); dot(7f,16f) }
            "key" -> { circle(8f,15f,4.5f); line(11.2f,11.8f, 20f,3f); line(16f,7f, 19f,10f) }
            "log-out" -> { line(15f,4f, 20f,4f, 20f,20f, 15f,20f); line(4f,12f, 15f,12f); line(11f,7f, 16f,12f, 11f,17f) }
            "plus" -> { line(12f,5f,12f,19f); line(5f,12f,19f,12f) }
            "refresh" -> { canvas.drawArc(4f,4f,20f,20f, -60f, 270f, false, paint); line(20f,3f, 20f,8f, 15f,8f) }
            "star" -> line(12f,3f, 14.7f,9f, 21f,9.5f, 16.2f,13.8f, 17.8f,20f, 12f,16.6f, 6.2f,20f, 7.8f,13.8f, 3f,9.5f, 9.3f,9f, 12f,3f)
            "user" -> { circle(12f,8f,4f); val p = Path(); p.moveTo(4f,21f); p.cubicTo(5f,16.5f, 8.5f,14.5f, 12f,14.5f); p.cubicTo(15.5f,14.5f, 19f,16.5f, 20f,21f); canvas.drawPath(p, paint) }
            "lock" -> { rect(5f,11f,14f,10f); val p = Path(); p.moveTo(8f,11f); p.lineTo(8f,7.5f); p.cubicTo(8f,4.5f, 10f,3f, 12f,3f); p.cubicTo(14f,3f, 16f,4.5f, 16f,7.5f); p.lineTo(16f,11f); canvas.drawPath(p, paint) }
            else -> circle(12f,12f,8f)
        }
        canvas.restore()
    }
}
