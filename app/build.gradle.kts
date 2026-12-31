plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val tvKeystorePath = providers.environmentVariable("TV_KEYSTORE_PATH").orNull

// A regular SDK-only build still works on non-Realtek devices. Enable the
// optional ARM decoder when building with an NDK (including our TV builds).
val tvNdk = providers.environmentVariable("ANDROID_NDK_HOME").orNull
val buildTvSr by tasks.registering(Exec::class) {
    inputs.files(rootProject.file("scripts/build-tv-sr.sh"), fileTree("src/main/cpp/sr"))
    inputs.property("ndk", tvNdk.orEmpty())
    outputs.dir(layout.buildDirectory.dir("tvSr/jniLibs"))
    commandLine("bash", rootProject.file("scripts/build-tv-sr.sh"))
}

android {
    namespace = "com.jing.sakura"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.codex.ciyuanbox.tv"
        minSdk = 21
        targetSdk = 34
        val macPreview = providers.gradleProperty("macPreview").orNull == "true"
        manifestPlaceholders["appLabel"] = if (macPreview) "Aulama Anime TV · Mac" else "@string/app_name"
        if (macPreview) applicationIdSuffix = ".macpreview"
        versionCode = 1064
        versionName = "4.1.0-beta.11"
        buildConfigField("boolean", "TV_SR_PACKAGED", (!tvNdk.isNullOrEmpty()).toString())
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (!tvNdk.isNullOrEmpty()) {
        sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("tvSr/jniLibs"))
        tasks.named("preBuild").configure { dependsOn(buildTvSr) }
    }

    packaging {
        jniLibs {
            excludes.add("META-INF/*")
        }
        resources {
            // JAAD's desktop service provider has no Android implementation.
            excludes.add("META-INF/services/javax.sound.sampled.spi.AudioFileReader")
        }
    }
    signingConfigs {
        create("release") {
            if (!tvKeystorePath.isNullOrBlank()) {
                storeFile = file(tvKeystorePath)
                storePassword = providers.environmentVariable("TV_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("TV_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("TV_KEY_PASSWORD").get()
            }
        }
    }
    buildTypes {
        debug {
            if (providers.gradleProperty("englishPreview").orNull == "true") {
                applicationIdSuffix = ".englishpreview"
                versionNameSuffix = "-preview.20261229"
                manifestPlaceholders["appLabel"] = "Aulama Anime TV · English"
            }
        }
        release {
            signingConfig = if (tvKeystorePath.isNullOrBlank()) {
                signingConfigs.getByName("debug")
            } else {
                signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        if (providers.gradleProperty("englishPreview").orNull == "true") {
            create("preview") {
                initWith(getByName("release"))
                matchingFallbacks += "release"
                signingConfig = signingConfigs.getByName("debug")
                applicationIdSuffix = ".englishpreview"
                versionNameSuffix = "-preview.20261229"
                manifestPlaceholders["appLabel"] = "Aulama Anime TV · English"
            }
        }
    }


    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    kotlin {
        jvmToolchain(17)
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.4"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
        compose = true
    }
}

dependencies {

    val roomVersion = "2.6.1"
    val composeTvMaterialVersion = "1.0.1"
    val media3Version = "1.4.1"

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.0")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.leanback:leanback:1.0.0")
    implementation("androidx.leanback:leanback-tab:1.1.0-beta01")
    implementation("androidx.leanback:leanback-paging:1.1.0-alpha09") {
        exclude(group = "androidx.leanback", module = "leanback")
    }

    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.5.4")

    // paging
    implementation("androidx.paging:paging-compose:3.3.0-alpha02")

    // compose tv
    implementation("androidx.tv:tv-material:$composeTvMaterialVersion")

    // room
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")
    implementation("androidx.room:room-paging:$roomVersion")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.7.3")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")

    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-ui-leanback:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-datasource-okhttp:$media3Version")
    implementation("androidx.media3:media3-effect:$media3Version")
    implementation("de.sfuhrm:jaad:0.8.7")

    implementation("io.coil-kt:coil:2.4.0")
    implementation("io.coil-kt:coil-compose:2.4.0")
    // 升级jsoup会导致android6中崩溃
    implementation("org.jsoup:jsoup:1.16.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")


    // koin
    implementation("io.insert-koin:koin-core:3.5.0")
    implementation("io.insert-koin:koin-android:3.5.0")
    implementation("io.insert-koin:koin-androidx-compose:3.4.5")

    // https://mvnrepository.com/artifact/com.google.zxing/core
    implementation("com.google.zxing:core:3.5.1")

    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("org.nanohttpd:nanohttpd-websocket:2.3.1")

    implementation("androidx.paging:paging-common-ktx:3.2.1")
    implementation("androidx.paging:paging-runtime-ktx:3.2.1")

    implementation("com.google.code.gson:gson:2.10.1")
    implementation("com.github.houbb:opencc4j:1.7.2")

    implementation("androidx.webkit:webkit:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.09.03"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")

}
