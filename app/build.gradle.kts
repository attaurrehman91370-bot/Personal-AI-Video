plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
 namespace="com.personal.aivideostudio"
 compileSdk=35
 defaultConfig { applicationId="com.personal.aivideostudio"; minSdk=23; targetSdk=35; versionCode=1; versionName="1.0.0" }
 buildTypes { release { isMinifyEnabled=false; isDebuggable=false } }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget="17" }
}
dependencies {
 implementation("androidx.webkit:webkit:1.12.1")
 implementation("androidx.activity:activity-ktx:1.9.3")
}