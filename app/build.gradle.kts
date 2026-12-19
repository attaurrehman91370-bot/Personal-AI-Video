plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
 namespace="com.personal.aivideostudio"
 compileSdk=35
 defaultConfig { applicationId="com.personal.aivideostudio"; minSdk=23; targetSdk=35; versionCode=8; versionName="1.1.3" }
 signingConfigs {
  create("stableRelease") {
   val storePath = System.getenv("ANDROID_KEYSTORE_PATH")
   if (!storePath.isNullOrBlank()) {
    storeFile = file(storePath)
    storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
    keyAlias = System.getenv("ANDROID_KEY_ALIAS")
    keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
   }
  }
 }
 buildTypes {
  getByName("debug") {
   signingConfig = signingConfigs.getByName("debug")
  }
  release {
   isMinifyEnabled=false
   isDebuggable=false
   signingConfig=signingConfigs.getByName("stableRelease")
  }
 }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget="17" }
}
dependencies {
 implementation("androidx.webkit:webkit:1.12.1")
 implementation("androidx.activity:activity-ktx:1.9.3")
 implementation("androidx.media3:media3-exoplayer:1.5.1")
 implementation("androidx.media3:media3-ui:1.5.1")
 implementation("androidx.media3:media3-transformer:1.5.1")
 implementation("androidx.media3:media3-effect:1.5.1")
 implementation("com.google.mlkit:image-labeling:17.0.9")
}