plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    id("org.jetbrains.kotlin.plugin.parcelize")
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// versionCode = liczba commitów na HEAD, liczona tak samo lokalnie i w GitHub Actions.
// Każdy push na main daje więc wyższy numer, a aplikacja porównuje go z tagiem releasu v<versionCode>.
val gitCommitCount: Int = runCatching {
    providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
        .standardOutput.asText.get().trim().toInt()
}.getOrElse {
    logger.warn("versionCode: nie udało się policzyć commitów (git w PATH?), używam 1")
    1
}

android {
    namespace   = "com.example.animelist"
    compileSdk  = 34

    signingConfigs {
        // W CI podpisujemy tym samym kluczem debug co na tym PC (sekret DEBUG_KEYSTORE_B64),
        // żeby APK z GitHuba instalował się jako aktualizacja obecnej aplikacji. Lokalnie bez zmian.
        getByName("debug") {
            providers.environmentVariable("CI_DEBUG_KEYSTORE").orNull?.let { storeFile = file(it) }
        }
    }

    defaultConfig {
        applicationId          = "com.example.animelist"
        minSdk                 = 31
        targetSdk              = 34
        versionCode            = gitCommitCount
        versionName            = "1.$gitCommitCount"
        testInstrumentationRunner = "com.example.animelist.HiltTestRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { viewBinding = true }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.constraintlayout)
    implementation(libs.recyclerview)
    implementation(libs.fragment.ktx)
    implementation(libs.activity.ktx)
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.lifecycle.livedata.ktx)
    implementation(libs.lifecycle.runtime.ktx)
    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Image loading
    implementation(libs.coil)
    implementation(libs.viewpager2)

    // Networking
    implementation(libs.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.moshi)
    implementation(libs.moshi.kotlin)
    ksp(libs.moshi.codegen)

    // Security
    implementation(libs.security.crypto)

    // DI
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // WorkManager
    implementation(libs.work.runtime.ktx)
    implementation(libs.hilt.work)
    ksp(libs.hilt.work.compiler)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.mockk)
    testImplementation(libs.room.testing)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.hilt.android.testing)
    kspAndroidTest(libs.hilt.compiler)
}

// unitTestClasses was removed in AGP 7+; Android Studio may still invoke it
tasks.register("unitTestClasses") {
    dependsOn("compileDebugUnitTestSources")
}
