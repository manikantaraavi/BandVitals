package com.repvitals

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels

class MainActivity : ComponentActivity() {
    private val vm by viewModels<MainViewModel>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RepLog.watch(this)
        enableEdgeToEdge()
        if (savedInstanceState == null) open(intent)
        setContent { App(vm) }
    }
    /** A widget opens its own screen. */
    private fun open(i: android.content.Intent?) { i?.getIntExtra("tab", -1)?.takeIf { it in 0..4 }?.let { vm.date = java.time.LocalDate.now(); vm.show(it) } }
    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); open(intent) }
    fun bars(light: Boolean, colours: Colours = Colours.CLASSIC) {
        val clear = android.graphics.Color.TRANSPARENT
        val s = if (light) SystemBarStyle.light(clear, clear) else SystemBarStyle.dark(clear)
        enableEdgeToEdge(s, s)
        window.decorView.setBackgroundColor(colours.skin(light).paper.toInt())
    }
    /** Lets go of the band before the next app is on screen: NoiseFit may want it, and a late "stop" would silence it. */
    override fun onPause() { super.onPause(); vm.hidden(isChangingConfigurations) }
    /** In split screen both apps stay resumed, so follow the one being touched. */
    override fun onTopResumedActivityChanged(top: Boolean) { super.onTopResumedActivityChanged(top); if (top) enter() else vm.hidden(isChangingConfigurations) }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) LocalAi.left++ }
    override fun onResume() { super.onResume(); enter() }
    private fun enter() {
        vm.shown(); vm.lookForUpdate()
        vm.sync()
        if (blePermissions().all { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) vm.syncBand(quiet = true)
    }
}
