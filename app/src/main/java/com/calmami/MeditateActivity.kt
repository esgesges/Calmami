
package com.calmami

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.drawable.AnimationDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.setPadding
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class MeditateActivity : AppCompatActivity() {

    // Stopwatch variables
    private var stopwatchJob: Job? = null
    private var stopwatchStartTime = 0L
    private var elapsedBeforeStart = 0L

    // Meditation guidance coroutine
    private var guidanceJob: Job? = null

    // Animation
    private var animatorSet: AnimatorSet? = null

    private var stopped = true

    override fun onCreate(savedInstanceState: Bundle?) {

        AppCompatDelegate.setDefaultNightMode(
            AppCompatDelegate.MODE_NIGHT_NO
        )

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_meditate)

        // 1. Background Gradient Cross-Fade Animation

        val rootLayout =
            findViewById<ConstraintLayout>(R.id.rootLayout)

        (rootLayout.background as? AnimationDrawable)?.apply {
            setEnterFadeDuration(2000)
            setExitFadeDuration(2000)
            start()
        }

        // 2. UI Elements

        val startBtn =
            findViewById<FrameLayout>(R.id.startBtn)

        val guide1Txt =
            findViewById<TextView>(R.id.guide1Txt)

        val guide2Txt =
            findViewById<TextView>(R.id.guide2Txt)

        val guide3Txt =
            findViewById<TextView>(R.id.guide3Txt)

        val startBtnImg =
            findViewById<ImageView>(R.id.startBtnImg)

        val hintTxt =
            findViewById<TextView>(R.id.hintTxt)

        // Initial text visibility

        guide1Txt.alpha = 0f
        guide2Txt.alpha = 0f
        guide3Txt.alpha = 0f

        // 3. Rhythmic Breathing Animation

        val scaleX = ObjectAnimator.ofFloat(
            startBtn,
            View.SCALE_X,
            1.0f,
            1.18f,
            1.0f
        ).apply {
            duration = 3500
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
        }

        val scaleY = ObjectAnimator.ofFloat(
            startBtn,
            View.SCALE_Y,
            1.0f,
            1.18f,
            1.0f
        ).apply {
            duration = 3500
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
        }

        val alphaPulse = ObjectAnimator.ofFloat(
            startBtn,
            View.ALPHA,
            0.7f,
            1.0f,
            0.7f
        ).apply {
            duration = 3500
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
        }

        animatorSet = AnimatorSet().apply {
            playTogether(scaleX, scaleY, alphaPulse)
            start()
        }

        // 4. Start / Stop Button

        startBtn.setOnClickListener {

            if (stopped) {

                // START MEDITATION

                stopped = false

                startStopwatch()

                startBtnImg.setPadding(60)
                startBtnImg.setImageResource(R.drawable.stop)

                hintTxt.animate()
                    .alpha(0f)
                    .setDuration(400)
                    .start()

                // Start breathing guidance

                guidanceJob?.cancel()

                guidanceJob = lifecycleScope.launch {

                    while (isActive && !stopped) {

                        // Guide 1
                        guide1Txt.animate()
                            .alpha(1f)
                            .setDuration(400)
                            .start()

                        delay(4000)

                        if (!isActive || stopped) break

                        guide1Txt.animate()
                            .alpha(0f)
                            .setDuration(400)
                            .start()

                        // Guide 2
                        guide2Txt.animate()
                            .alpha(1f)
                            .setDuration(400)
                            .start()

                        delay(5000)

                        if (!isActive || stopped) break

                        guide2Txt.animate()
                            .alpha(0f)
                            .setDuration(400)
                            .start()

                        // Guide 3
                        guide3Txt.animate()
                            .alpha(1f)
                            .setDuration(400)
                            .start()

                        delay(7000)

                        if (!isActive || stopped) break

                        guide3Txt.animate()
                            .alpha(0f)
                            .setDuration(400)
                            .start()

                        delay(2000)

                        if (!isActive || stopped) break
                    }
                }

            } else {

                // STOP MEDITATION

                stopped = true

                // Cancel guidance coroutine
                guidanceJob?.cancel()
                guidanceJob = null

                // Hide all guidance text
                guide1Txt.animate()
                    .alpha(0f)
                    .setDuration(400)
                    .start()

                guide2Txt.animate()
                    .alpha(0f)
                    .setDuration(400)
                    .start()

                guide3Txt.animate()
                    .alpha(0f)
                    .setDuration(400)
                    .start()

                // Restore button
                startBtnImg.setPaddingRelative(
                    65, 60, 60, 60
                )

                startBtnImg.setImageResource(R.drawable.play)

                // Stop stopwatch
                stopStopwatch()
            }
        }
    }

    // ==========================================
    // STOPWATCH
    // ==========================================

    private fun startStopwatch() {

        // Prevent multiple stopwatch coroutines
        stopwatchJob?.cancel()

        // Reset timer for a new meditation session
        elapsedBeforeStart = 0L

        stopwatchStartTime = SystemClock.elapsedRealtime()

        val stopwatchTxt =
            findViewById<TextView>(R.id.stopwatchTxt)

        stopwatchJob = lifecycleScope.launch {

            while (isActive) {

                val elapsed =
                    SystemClock.elapsedRealtime() - stopwatchStartTime

                val totalSeconds = (elapsed / 1000).toInt()

                val minutes = totalSeconds / 60
                val seconds = totalSeconds % 60

                stopwatchTxt.text = String.format(
                    Locale.getDefault(),
                    "%02d:%02d",
                    minutes,
                    seconds
                )

                delay(100)
            }
        }
    }

    private fun stopStopwatch() {

        val stopwatchTxt =
            findViewById<TextView>(R.id.stopwatchTxt)

        if (stopwatchJob != null) {

            elapsedBeforeStart =
                SystemClock.elapsedRealtime() - stopwatchStartTime

            stopwatchJob?.cancel()
            stopwatchJob = null
        }

        val totalSeconds =
            (elapsedBeforeStart / 1000).toInt()

        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60

        stopwatchTxt.text = String.format(
            Locale.getDefault(),
            "%02d:%02d",
            minutes,
            seconds
        )
    }

    // ==========================================
    // LIFECYCLE CLEANUP
    // ==========================================

    override fun onDestroy() {

        stopwatchJob?.cancel()
        guidanceJob?.cancel()

        animatorSet?.cancel()

        super.onDestroy()
    }
}
