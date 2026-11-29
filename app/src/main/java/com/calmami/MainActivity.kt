package com.calmami

import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.ImageButton
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AppCompatDelegate

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val medBtn = findViewById<ImageButton>(R.id.medBtn)
        medBtn.setOnClickListener {
            val fadeOptions = ActivityOptions.makeCustomAnimation(this, R.anim.fade_in, R.anim.fade_out)
            val nextPage = Intent(this, MeditateActivity::class.java)
            startActivity(nextPage, fadeOptions.toBundle())
        }
        val bpmBtn = findViewById<ImageButton>(R.id.bpmBtn)
        bpmBtn.setOnClickListener {
            val fadeOptions = ActivityOptions.makeCustomAnimation(this, R.anim.fade_in, R.anim.fade_out)
            val nextPage = Intent(this, MainActivity::class.java)
            startActivity(nextPage, fadeOptions.toBundle())
        }
    }
}