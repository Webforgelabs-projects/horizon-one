plugins {
    id("com.android.application")
}

android {
    namespace = "app.horizon.one"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "app.horizon.one"
        minSdk = 29
        targetSdk = 36
        versionCode = 10
        versionName = "1.2.4"
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf("META-INF/DEPENDENCIES")
    }
}

dependencies {
    implementation("androidx.webkit:webkit:1.15.0")
    implementation("androidx.core:core:1.19.1")
    implementation("org.jsoup:jsoup:1.24.1")
    testImplementation("junit:junit:4.13.2")
}

tasks.named("preBuild") {
    doFirst {
        for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")) {
            check(file("src/main/jniLibs/$abi/libadblock_ffi.so").isFile) {
                "Missing $abi filter library. Run ./native/build.sh before building the APK."
            }
        }
    }
}
