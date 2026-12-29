plugins {
    id("com.android.application")
}

android {
    namespace = "pl.tanitagarmin.sync"
    compileSdk = 36

    defaultConfig {
        applicationId = "pl.tanitagarmin.sync"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "0.4.1"

        testInstrumentationRunner = "android.test.InstrumentationTestRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

base {
    archivesName.set("TanitaGarminSync")
}

dependencies {
    implementation("com.google.android.material:material:1.13.0")
    implementation("androidx.work:work-runtime:2.11.2")
    testImplementation("junit:junit:4.13.2")
}
