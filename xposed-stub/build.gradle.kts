plugins { id("com.android.library") }
android { namespace = "de.robv.android.xposed"; compileSdk = 36; defaultConfig { minSdk = 34 }
  compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 } }
