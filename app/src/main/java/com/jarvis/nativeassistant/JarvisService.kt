package com.jarvis.nativeassistant
import android.app.*
import android.content.Intent
import android.os.*
import android.speech.*
import android.speech.tts.TextToSpeech
import android.content.pm.ServiceInfo
import ai.picovoice.porcupine.*
import java.util.Locale
class JarvisService:Service(),TextToSpeech.OnInitListener{
 private var porcupine:PorcupineManager?=null
 private var tts:TextToSpeech?=null
 private var recognizer:SpeechRecognizer?=null
 private var commandActive=false
 private val channel="jarvis_channel"
 override fun onCreate(){
  super.onCreate()
  if(Build.VERSION.SDK_INT>=26)getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(channel,"JARVIS listening",NotificationManager.IMPORTANCE_LOW))
  val n=Notification.Builder(this,channel).setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("JARVIS is listening").setContentText("Wake word: Jarvis").setOngoing(true).build()
  if(Build.VERSION.SDK_INT>=29)startForeground(7,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(7,n)
  tts=TextToSpeech(this,this)
  val k=getSharedPreferences("jarvis",MODE_PRIVATE).getString("key",null)
  try{
   if(k.isNullOrBlank()){stopSelf();return}
   porcupine=PorcupineManager.Builder().setAccessKey(k).setKeyword(Porcupine.BuiltInKeyword.JARVIS).build(applicationContext){
    if(!commandActive){commandActive=true;say("जी सर?");Handler(Looper.getMainLooper()).postDelayed({listen()},700)}
   }
   porcupine?.start()
  }catch(e:Exception){say("Wake word शुरू नहीं हुआ। AccessKey जाँचें।");stopSelf()}
 }
 private fun listen(){
  if(!SpeechRecognizer.isRecognitionAvailable(this)){commandActive=false;return}
  recognizer?.destroy();recognizer=SpeechRecognizer.createSpeechRecognizer(this)
  recognizer?.setRecognitionListener(object:RecognitionListener{
   override fun onResults(b:Bundle?){val s=b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty();reply(s);commandActive=false}
   override fun onError(e:Int){commandActive=false}
   override fun onReadyForSpeech(p:Bundle?){};override fun onBeginningOfSpeech(){};override fun onRmsChanged(v:Float){};override fun onBufferReceived(b:ByteArray?){};override fun onEndOfSpeech(){};override fun onPartialResults(b:Bundle?){};override fun onEvent(t:Int,b:Bundle?){}
  })
  val i=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE,"hi-IN")
  recognizer?.startListening(i)
 }
 private fun reply(s:String){
  val q=s.lowercase(Locale.ROOT)
  val a=when{q.contains("time")||q.contains("समय")||q.contains("टाइम")->"अभी समय है "+java.text.SimpleDateFormat("hh:mm a",Locale("hi","IN")).format(java.util.Date())
  q.contains("date")||q.contains("तारीख")->"आज "+java.text.SimpleDateFormat("EEEE, d MMMM yyyy",Locale("hi","IN")).format(java.util.Date())
  q.contains("battery")||q.contains("बैटरी")->"बैटरी "+(registerReceiver(null,android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra("level",-1)?:-1)+" प्रतिशत है"
  else->"मैंने सुना: $s"};say(a)
 }
 private fun say(s:String){Handler(Looper.getMainLooper()).post{tts?.speak(s,TextToSpeech.QUEUE_FLUSH,null,"reply")}}
 override fun onInit(s:Int){if(s==TextToSpeech.SUCCESS)tts?.language=Locale("hi","IN")}
 override fun onDestroy(){try{porcupine?.stop();porcupine?.delete()}catch(_:Exception){};recognizer?.destroy();tts?.shutdown();super.onDestroy()}
 override fun onBind(i:Intent?)=null
}
