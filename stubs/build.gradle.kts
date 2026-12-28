// Compile-time signatures of platform classes that are not in the public SDK. Never packaged.
plugins { id("com.android.library") }

android {
    namespace = "io.github.kingofpoptart.duodock.stubs"
    compileSdk = 36
    defaultConfig { minSdk = 34 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
