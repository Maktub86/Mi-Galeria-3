package com.migaleria.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

// Lienzo del editor: enseña la imagen entera y permite recortar o dibujar encima.
// Los trazos y el recorte se guardan en píxeles de la imagen, no de la pantalla.
class EditCanvasView(c: Context) : View(c) {

    enum class Mode { VIEW, CROP, DRAW }

    class Stroke(val path: Path, val paint: Paint)

    var mode = Mode.VIEW
        set(v) {
            field = v
            invalidate()
        }

    var bitmap: Bitmap? = null
        set(v) {
            field = v
            strokes.clear()
            requestLayoutImage()
            resetCrop()
            invalidate()
        }

    var filter: ColorFilter? = null
        set(v) {
            field = v
            invalidate()
        }

    // Se ve más clarito (por ejemplo, una página de PDF marcada para borrar)
    var dimmed = false
        set(v) {
            field = v
            invalidate()
        }

    var penColor = Color.RED
    var penSizeDp = 6f
    var onChanged: (() -> Unit)? = null
    var onSwipe: ((Int) -> Unit)? = null

    val strokes = ArrayList<Stroke>()
    private var current: Stroke? = null

    // Recorte, en píxeles de la imagen. cropAspect = ancho/alto (0 = libre)
    val crop = RectF()
    var cropAspect = 0f
        set(v) {
            field = v
            resetCrop()
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val imgRect = RectF()
    private val toScreen = Matrix()
    private val toBitmap = Matrix()
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dimPaint = Paint().apply { color = 0x99000000.toInt() }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x88FFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private val swipe = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (e1 == null) return false
            val dx = e2.x - e1.x
            if (abs(dx) > 80 * density && abs(dx) > abs(e2.y - e1.y) * 1.5f) {
                onSwipe?.invoke(if (dx < 0) 1 else -1)
                return true
            }
            return false
        }
    })

    private var layoutDirty = true

    private fun requestLayoutImage() {
        layoutDirty = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutDirty = true
    }

    private fun layoutImage() {
        if (!layoutDirty) return
        val b = bitmap ?: return
        if (width == 0 || height == 0) return
        val pad = 16f * density
        val aw = width - 2 * pad
        val ah = height - 2 * pad
        val s = minOf(aw / b.width, ah / b.height)
        val dw = b.width * s
        val dh = b.height * s
        imgRect.set((width - dw) / 2f, (height - dh) / 2f, (width + dw) / 2f, (height + dh) / 2f)
        toScreen.setRectToRect(RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), imgRect, Matrix.ScaleToFit.FILL)
        toScreen.invert(toBitmap)
        layoutDirty = false
    }

    private fun scale(): Float {
        val b = bitmap ?: return 1f
        return if (b.width == 0) 1f else imgRect.width() / b.width
    }

    fun resetCrop() {
        val b = bitmap ?: return
        val bw = b.width.toFloat()
        val bh = b.height.toFloat()
        if (cropAspect <= 0f) {
            crop.set(0f, 0f, bw, bh)
        } else {
            var w = bw
            var h = w / cropAspect
            if (h > bh) {
                h = bh
                w = h * cropAspect
            }
            crop.set((bw - w) / 2f, (bh - h) / 2f, (bw + w) / 2f, (bh + h) / 2f)
        }
    }

    fun undoStroke(): Boolean {
        if (strokes.isEmpty()) return false
        strokes.removeAt(strokes.size - 1)
        invalidate()
        onChanged?.invoke()
        return true
    }

    // La imagen con los trazos pintados encima (o la misma si no hay trazos)
    fun bakeStrokes(): Bitmap? {
        val b = bitmap ?: return null
        if (strokes.isEmpty()) return b
        val out = b.copy(Bitmap.Config.ARGB_8888, true)
        val cv = Canvas(out)
        for (s in strokes) cv.drawPath(s.path, s.paint)
        return out
    }

    fun croppedBitmap(): Bitmap? {
        val b = bitmap ?: return null
        val l = crop.left.toInt().coerceIn(0, b.width - 1)
        val t = crop.top.toInt().coerceIn(0, b.height - 1)
        val w = crop.width().toInt().coerceIn(1, b.width - l)
        val h = crop.height().toInt().coerceIn(1, b.height - t)
        if (l == 0 && t == 0 && w == b.width && h == b.height) return b
        return Bitmap.createBitmap(b, l, t, w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = bitmap ?: return
        layoutImage()
        bmpPaint.colorFilter = filter
        bmpPaint.alpha = if (dimmed) 70 else 255
        canvas.drawBitmap(b, null, imgRect, bmpPaint)

        canvas.save()
        canvas.concat(toScreen)
        canvas.clipRect(0f, 0f, b.width.toFloat(), b.height.toFloat())
        for (s in strokes) canvas.drawPath(s.path, s.paint)
        current?.let { canvas.drawPath(it.path, it.paint) }
        canvas.restore()

        if (mode == Mode.CROP) {
            val r = RectF(crop)
            toScreen.mapRect(r)
            // Oscurece lo que se va a quitar
            canvas.drawRect(imgRect.left, imgRect.top, imgRect.right, r.top, dimPaint)
            canvas.drawRect(imgRect.left, r.bottom, imgRect.right, imgRect.bottom, dimPaint)
            canvas.drawRect(imgRect.left, r.top, r.left, r.bottom, dimPaint)
            canvas.drawRect(r.right, r.top, imgRect.right, r.bottom, dimPaint)
            // Cuadrícula de tercios
            for (i in 1..2) {
                val x = r.left + r.width() * i / 3f
                val y = r.top + r.height() * i / 3f
                canvas.drawLine(x, r.top, x, r.bottom, gridPaint)
                canvas.drawLine(r.left, y, r.right, y, gridPaint)
            }
            canvas.drawRect(r, framePaint)
            val hs = 7f * density
            for (p in listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom)) {
                canvas.drawCircle(p.first, p.second, hs, handlePaint)
            }
        }
    }

    // ----- Tocar -----
    private var dragHandle = -1 // 0..3 esquinas, 4 = mover todo
    private var lastBx = 0f
    private var lastBy = 0f

    private fun toBmp(x: Float, y: Float): FloatArray {
        val p = floatArrayOf(x, y)
        toBitmap.mapPoints(p)
        return p
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val b = bitmap ?: return false
        layoutImage()
        when (mode) {
            Mode.VIEW -> return swipe.onTouchEvent(e)
            Mode.DRAW -> handleDraw(e)
            Mode.CROP -> handleCrop(e, b)
        }
        return true
    }

    private fun handleDraw(e: MotionEvent) {
        val p = toBmp(e.x, e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                paint.color = penColor
                paint.style = Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeWidth = penSizeDp * density / scale()
                val path = Path()
                path.moveTo(p[0], p[1])
                path.lineTo(p[0] + 0.1f, p[1] + 0.1f)
                current = Stroke(path, paint)
                lastBx = p[0]
                lastBy = p[1]
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val s = current ?: return
                for (i in 0 until e.historySize) {
                    val hp = toBmp(e.getHistoricalX(i), e.getHistoricalY(i))
                    s.path.quadTo(lastBx, lastBy, (hp[0] + lastBx) / 2f, (hp[1] + lastBy) / 2f)
                    lastBx = hp[0]
                    lastBy = hp[1]
                }
                s.path.quadTo(lastBx, lastBy, (p[0] + lastBx) / 2f, (p[1] + lastBy) / 2f)
                lastBx = p[0]
                lastBy = p[1]
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val s = current ?: return
                s.path.lineTo(p[0], p[1])
                strokes.add(s)
                current = null
                invalidate()
                onChanged?.invoke()
            }
        }
    }

    private fun handleCrop(e: MotionEvent, b: Bitmap) {
        val p = toBmp(e.x, e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val r = RectF(crop)
                toScreen.mapRect(r)
                val touch = 32f * density
                val corners = listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom)
                dragHandle = -1
                var best = touch
                for (i in corners.indices) {
                    val d = Math.hypot((corners[i].first - e.x).toDouble(), (corners[i].second - e.y).toDouble()).toFloat()
                    if (d < best) {
                        best = d
                        dragHandle = i
                    }
                }
                if (dragHandle < 0 && r.contains(e.x, e.y)) dragHandle = 4
                lastBx = p[0]
                lastBy = p[1]
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragHandle < 0) return
                val dx = p[0] - lastBx
                val dy = p[1] - lastBy
                lastBx = p[0]
                lastBy = p[1]
                val bw = b.width.toFloat()
                val bh = b.height.toFloat()
                val minS = maxOf(bw, bh) * 0.06f
                if (dragHandle == 4) {
                    val mx = dx.coerceIn(-crop.left, bw - crop.right)
                    val my = dy.coerceIn(-crop.top, bh - crop.bottom)
                    crop.offset(mx, my)
                } else {
                    var l = crop.left
                    var t = crop.top
                    var r = crop.right
                    var bo = crop.bottom
                    when (dragHandle) {
                        0 -> { l = (l + dx).coerceIn(0f, r - minS); t = (t + dy).coerceIn(0f, bo - minS) }
                        1 -> { r = (r + dx).coerceIn(l + minS, bw); t = (t + dy).coerceIn(0f, bo - minS) }
                        2 -> { l = (l + dx).coerceIn(0f, r - minS); bo = (bo + dy).coerceIn(t + minS, bh) }
                        3 -> { r = (r + dx).coerceIn(l + minS, bw); bo = (bo + dy).coerceIn(t + minS, bh) }
                    }
                    if (cropAspect > 0f) {
                        // Mantener la proporción: manda el ancho, el alto se ajusta desde la esquina fija
                        var w = r - l
                        var h = w / cropAspect
                        val top = dragHandle == 0 || dragHandle == 1
                        val maxH = if (top) bo else bh - t
                        if (h > maxH) {
                            h = maxH
                            w = h * cropAspect
                            if (dragHandle == 0 || dragHandle == 2) l = r - w else r = l + w
                        }
                        if (top) t = bo - h else bo = t + h
                    }
                    crop.set(l, t, r, bo)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragHandle = -1
        }
    }
}
