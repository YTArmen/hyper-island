plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
  namespace = "kg.umar.island"; compileSdk = 36
  defaultConfig { applicationId = "kg.umar.island"; minSdk = 34; targetSdk = 36; versionCode = 1; versionName = "0.1" }
  buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("debug") } }
  compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
  packaging { resources { excludes += "/META-INF/**" } }
}
kotlin { jvmToolchain(21); compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
  compileOnly(project(":xposed-stub"))
  testImplementation("junit:junit:4.13.2")
}
