package com.jarvis.nativeassistant
import android.Manifest
import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.*
class MainActivity : Activity() {
 private lateinit var key: EditText
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  val l=LinearLayout(this).apply { orientation=1; setPadding(28,36,28,24) }
  l.addView(TextView(this).apply { text="J.A.R.V.I.S"; textSize=30f })
  l.addView(TextView(this).apply { text="Native voice assistant • Xiaomi Pad 6\nPicovoice Console से AccessKey लें: https://console.picovoice.ai/"; textSize=16f })
  key=EditText(this).apply { hint="Picovoice AccessKey"; setSingleLine(true) }; l.addView(key)
  l.addView(Button(this).apply { text="START LISTENING"; setOnClickListener { startJarvis() } })
  l.addView(Button(this).apply { text="STOP JARVIS"; setOnClickListener { stopService(Intent(this@MainActivity,JarvisService::class.java)) } })
  setContentView(ScrollView(this).apply { addView(l) })
 }
 private fun startJarvis() {
  val k=key.text.toString().trim()
  if(k.isEmpty()){ Toast.makeText(this,"AccessKey डालें",Toast.LENGTH_LONG).show(); return }
  val p=mutableListOf(Manifest.permission.RECORD_AUDIO)
  if(Build.VERSION.SDK_INT>=33)p.add(Manifest.permission.POST_NOTIFICATIONS)
  val m=p.filter{checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED}
  if(m.isNotEmpty()){requestPermissions(m.toTypedArray(),44);return}
  getSharedPreferences("jarvis",MODE_PRIVATE).edit().putString("key",k).apply()
  if(Build.VERSION.SDK_INT>=26)startForegroundService(Intent(this,JarvisService::class.java)) else startService(Intent(this,JarvisService::class.java))
 }
 override fun onRequestPermissionsResult(r:Int,p:Array<out String>,g:IntArray){super.onRequestPermissionsResult(r,p,g);if(r==44&&g.all{it==PackageManager.PERMISSION_GRANTED})startJarvis()}
}
