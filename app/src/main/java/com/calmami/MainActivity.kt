package com.calmami

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Realistic "Heartbeat" Double-Pulse Animation for heart ImageView
        val heart = findViewById<ImageView>(R.id.heart)

        // Double-thump scale values: 1.0 -> 1.08 -> 1.02 -> 1.15 -> 1.0
        val scaleX = ObjectAnimator.ofFloat(heart, View.SCALE_X, 1.0f, 1.08f, 1.0f).apply {
            duration = 2000 // Realistic heartbeat pulse timing (~67 BPM)
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }

        val scaleY = ObjectAnimator.ofFloat(heart, View.SCALE_Y, 1.0f, 1.08f, 1.0f).apply {
            duration = 2000
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }

        AnimatorSet().apply {
            playTogether(scaleX, scaleY)
            start()
        }

        // Navigation setup
        val nextBtn = findViewById<FrameLayout>(R.id.nextBtn)
        nextBtn.setOnClickListener {
            val fadeOptions = ActivityOptions.makeCustomAnimation(this, R.anim.fade_in, R.anim.fade_out)
            val nextPage = Intent(this, MeditateActivity::class.java)
            startActivity(nextPage, fadeOptions.toBundle())
        }

        val settingsBtn = findViewById<FrameLayout>(R.id.settingsBtn)
        settingsBtn.setOnClickListener {
            val fadeOptions = ActivityOptions.makeCustomAnimation(this, R.anim.fade_in, R.anim.fade_out)
            val nextPage = Intent(this, MainActivity::class.java)
            startActivity(nextPage, fadeOptions.toBundle())
        }
    }
}