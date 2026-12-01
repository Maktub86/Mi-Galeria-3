package com.migaleria.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView

class VideoActivity : Activity() {

    private lateinit var video: VideoView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        video = VideoView(this)
        frame.addView(video, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
        setContentView(frame)

        val uri = intent.data
        if (uri == null) {
            finish()
            return
        }

        val controller = MediaController(this)
        controller.setAnchorView(video)
        video.setMediaController(controller)
        video.setVideoURI(uri)
        video.setOnPreparedListener { it.start() }
        video.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, "No se pudo reproducir este vídeo", Toast.LENGTH_LONG).show()
            finish()
            true
        }
    }

    override fun onPause() {
        super.onPause()
        if (video.isPlaying) video.pause()
    }
}
