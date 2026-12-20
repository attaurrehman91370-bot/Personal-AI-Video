plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
 namespace="com.personal.aivideostudio"
 compileSdk { version = release(37) { minorApiLevel = 0 } }
 defaultConfig { applicationId="com.personal.aivideostudio"; minSdk=23; targetSdk=35; versionCode=providers.gradleProperty("APP_VERSION_CODE").get().toInt(); versionName=providers.gradleProperty("APP_VERSION_NAME").get() }
 val stableStorePath = System.getenv("ANDROID_KEYSTORE_PATH")
 val stableStorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
 val stableKeyAlias = System.getenv("ANDROID_KEY_ALIAS")
 val stableKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")
 val stableSigningConfigured = listOf(
  stableStorePath, stableStorePassword, stableKeyAlias, stableKeyPassword
 ).all { !it.isNullOrBlank() }
 if (stableSigningConfigured) {
  signingConfigs {
   create("stableRelease") {
    storeFile = file(requireNotNull(stableStorePath))
    storePassword = requireNotNull(stableStorePassword)
    keyAlias = requireNotNull(stableKeyAlias)
    keyPassword = requireNotNull(stableKeyPassword)
   }
  }
 }
 buildTypes {
  getByName("debug") {
   signingConfig = signingConfigs.getByName("debug")
  }
  release {
   isMinifyEnabled=true
   isShrinkResources=true
   proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
   isDebuggable=false
   if (stableSigningConfigured) signingConfig=signingConfigs.getByName("stableRelease")
  }
 }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
}
dependencies {
 implementation("androidx.webkit:webkit:1.12.1")
 implementation("androidx.core:core-ktx:1.15.0")
 implementation("androidx.core:core-splashscreen:1.0.1")
 implementation("androidx.activity:activity-ktx:1.9.3")
 implementation("androidx.media3:media3-exoplayer:1.9.4")
 implementation("androidx.media3:media3-ui:1.9.4")
 implementation("androidx.media3:media3-transformer:1.9.4")
 implementation("androidx.media3:media3-effect:1.9.4")
 implementation("cn.enaium.rnnoise:rnnoise-kmp:1.0.2-fixed.0.2.0")
 implementation("com.google.mlkit:image-labeling:17.0.9")
 implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v2.0.4")
 implementation("org.apache.commons:commons-compress:1.27.1")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.json:json:20240303")
}