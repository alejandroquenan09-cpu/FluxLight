plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.luces.musica"
    compileSdk = 34
    defaultConfig { applicationId = "com.luces.musica"; minSdk = 29; targetSdk = 34; versionCode = 7; versionName = "3.2" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.palette:palette:1.0.0")
    implementation("androidx.core:core:1.12.0")
}
