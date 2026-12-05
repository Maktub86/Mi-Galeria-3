package com.migaleria.app

import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView

// Imagen que se puede ampliar con dos dedos, con doble toque, y mover con un dedo
// cuando está ampliada. Si no está ampliada, deja pasar el gesto para cambiar de foto.
class ZoomImageView(c: Context) : ImageView(c) {

    var zoomEnabled = true
    var onTap: (() -> Unit)? = null
    // Igual que onTap pero diciendo dónde se tocó (para pasar página tocando los bordes)
    var onTapAt: ((Float) -> Unit)? = null

    private val maxZoom = 5f
    private val doubleTapZoom = 2.5f

    private var ready = false
    private val m = Matrix()
    private val rect = RectF()
    private var zoom = 1f

    private val scaleDetector = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            if (!zoomEnabled || drawable == null) return false
            val target = (zoom * d.scaleFactor).coerceIn(1f, maxZoom)
            val f = target / zoom
            zoom = target
            m.postScale(f, f, d.focusX, d.focusY)
            fixBounds()
            return true
        }
    })

    private val gestures = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onTap?.invoke()
            onTapAt?.invoke(e.x)
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (!zoomEnabled || drawable == null) return false
            if (zoom > 1.05f) {
                resetZoom()
            } else {
                val f = doubleTapZoom / zoom
                zoom = doubleTapZoom
                m.postScale(f, f, e.x, e.y)
                fixBounds()
            }
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!zoomEnabled || zoom <= 1.01f) return false
            currentRect()
            // En el borde de la foto ampliada, se deja pasar a la foto de al lado
            val atLeft = rect.left >= -1f && dx < 0
            val atRight = rect.right <= width + 1f && dx > 0
            if ((atLeft || atRight) && Math.abs(dx) > Math.abs(dy)) {
                parent?.requestDisallowInterceptTouchEvent(false)
                return false
            }
            m.postTranslate(-dx, -dy)
            fixBounds()
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
        ready = true
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        if (ready) resetZoom()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetZoom()
    }

    fun isZoomed(): Boolean = zoom > 1.01f

    // Vuelve a la foto entera y centrada
    fun resetZoom() {
        if (!ready) return
        zoom = 1f
        m.reset()
        val d = drawable
        if (d == null || width == 0 || height == 0 || d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) {
            imageMatrix = m
            return
        }
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        val s = minOf(width / dw, height / dh)
        m.postScale(s, s)
        m.postTranslate((width - dw * s) / 2f, (height - dh * s) / 2f)
        imageMatrix = m
    }

    private fun currentRect() {
        val d = drawable ?: return
        rect.set(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        m.mapRect(rect)
    }

    // Que la foto no se salga: si es más pequeña que la pantalla se centra, si no, sin huecos en los bordes
    private fun fixBounds() {
        if (drawable == null) return
        currentRect()
        var tx = 0f
        var ty = 0f
        if (rect.width() <= width) {
            tx = (width - rect.width()) / 2f - rect.left
        } else if (rect.left > 0) {
            tx = -rect.left
        } else if (rect.right < width) {
            tx = width - rect.right
        }
        if (rect.height() <= height) {
            ty = (height - rect.height()) / 2f - rect.top
        } else if (rect.top > 0) {
            ty = -rect.top
        } else if (rect.bottom < height) {
            ty = height - rect.bottom
        }
        m.postTranslate(tx, ty)
        imageMatrix = m
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            // Con la foto ampliada, o con dos dedos, el gesto es para la foto y no para pasar de foto
            MotionEvent.ACTION_DOWN ->
                if (zoomEnabled && isZoomed()) parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_POINTER_DOWN ->
                if (zoomEnabled) parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (zoomEnabled) scaleDetector.onTouchEvent(event)
        if (!scaleDetector.isInProgress) gestures.onTouchEvent(event)
        return true
    }
}
