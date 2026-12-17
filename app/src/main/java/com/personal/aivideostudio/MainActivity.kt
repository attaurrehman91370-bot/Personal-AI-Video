package com.personal.aivideostudio
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.webkit.*
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.webkit.WebViewAssetLoader
import java.io.OutputStream
class MainActivity:ComponentActivity(){
 private lateinit var web:WebView
 private var chooser:ValueCallback<Array<Uri>>?=null
 private var stream:OutputStream?=null
 private val saveReq=4102
 private val openReq=4103
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState);web=WebView(this);web.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
  web.settings.apply{javaScriptEnabled=true;domStorageEnabled=true;mediaPlaybackRequiresUserGesture=false;allowFileAccess=false;allowContentAccess=true;mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW}
  val loader=WebViewAssetLoader.Builder().addPathHandler("/assets/",WebViewAssetLoader.AssetsPathHandler(this)).build()
  web.webViewClient=object:WebViewClient(){override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest)=loader.shouldInterceptRequest(r.url)}
  web.addJavascriptInterface(SaveBridge(),"AndroidSave")
  web.webChromeClient=object:WebChromeClient(){override fun onShowFileChooser(v:WebView,cb:ValueCallback<Array<Uri>>,p:FileChooserParams):Boolean{
   chooser?.onReceiveValue(null);chooser=cb
   return try{val i=Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="*/*";putExtra(Intent.EXTRA_ALLOW_MULTIPLE,p.mode==FileChooserParams.MODE_OPEN_MULTIPLE)};startActivityForResult(i,openReq);true}catch(e:Exception){chooser=null;cb.onReceiveValue(null);false}
  }}
  setContentView(web);if(savedInstanceState==null)web.loadUrl("https://appassets.androidplatform.net/assets/index.html") else web.restoreState(savedInstanceState)
 }
 inner class SaveBridge{
  @JavascriptInterface fun saveBlobStart(name:String,mime:String){runOnUiThread{
   val safe=name.filter { it.isLetterOrDigit() || it in "._- " }.take(120).ifBlank { "export.bin" }
   val i=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type=mime.ifBlank{"application/octet-stream"};putExtra(Intent.EXTRA_TITLE,safe)}
   startActivityForResult(i,saveReq)
  }}
  @JavascriptInterface fun saveChunk(data:String){try{val bytes=Base64.decode(data,Base64.DEFAULT);synchronized(this@MainActivity){stream?.write(bytes)}}catch(e:Exception){runOnUiThread{Toast.makeText(this@MainActivity,"Save failed: "+e.message,Toast.LENGTH_LONG).show()}}}
  @JavascriptInterface fun saveFinish(){synchronized(this@MainActivity){try{stream?.flush();stream?.close()}catch(_:Exception){};stream=null}}
 }
 @Deprecated("Deprecated in Android")
 override fun onActivityResult(req:Int,res:Int,data:Intent?){super.onActivityResult(req,res,data)
  if(req==openReq){val arr=if(res==Activity.RESULT_OK&&data!=null){val c=data.clipData;if(c!=null)Array(c.itemCount){c.getItemAt(it).uri}else data.data?.let{arrayOf(it)}}else null;chooser?.onReceiveValue(arr);chooser=null}
  else if(req==saveReq){if(res==Activity.RESULT_OK&&data?.data!=null){try{stream=contentResolver.openOutputStream(data.data!!);web.evaluateJavascript("window.__nativeSaveReady&&window.__nativeSaveReady(true)",null)}catch(e:Exception){web.evaluateJavascript("window.__nativeSaveReady&&window.__nativeSaveReady(false)",null)}}else web.evaluateJavascript("window.__nativeSaveReady&&window.__nativeSaveReady(false)",null)}
 }
 override fun onSaveInstanceState(out:Bundle){web.saveState(out);super.onSaveInstanceState(out)}
 @Deprecated("Deprecated in Android") override fun onBackPressed(){if(::web.isInitialized&&web.canGoBack())web.goBack()else super.onBackPressed()}
 override fun onDestroy(){synchronized(this){try{stream?.close()}catch(_:Exception){};stream=null};web.destroy();super.onDestroy()}
}