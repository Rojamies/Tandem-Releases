import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// GitHub numbers its builds and the app compares them to find updates. The public copy of the source records the
// number in version.properties, so that others build the same version. Other local builds are build 0.
val recorded = Properties().apply {
    val f = rootProject.file("version.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val build = System.getenv("BUILD_NUMBER")?.toIntOrNull() ?: recorded.getProperty("versionCode")?.toInt()?.minus(100) ?: 0

// -Pfdroid is for app stores that do the updating themselves: it leaves out Tandem's own updater.
val fdroid = project.hasProperty("fdroid")

// Test builds are a separate app, so they install next to the released one.
val testBuild = System.getenv("TEST_BUILD") == "true"

// Where released copies look for updates, as "owner/name". Empty means this private repository, with a token.
val publicRepo = System.getenv("PUBLIC_RELEASES_REPO").orEmpty().trim()
require(publicRepo.isEmpty() || publicRepo.matches(Regex("""[\w.-]+/[\w.-]+"""))) { "PUBLIC_RELEASES_REPO must look like owner/name" }

// Signing details live outside version control, in keystore.properties.
val signing = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.tandem.player"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.tandem.player"
        minSdk = 23
        targetSdk = 35
        versionCode = 100 + build
        // The version people see. Raise it for every release.
        versionName = "0.8.1a"
        buildConfigField("int", "BUILD", "$build")
        buildConfigField("boolean", "TEST_BUILD", "$testBuild")
        // Test builds always stay with the private repository.
        buildConfigField("String", "PUBLIC_REPO", "\"${if (testBuild) "" else publicRepo}\"")
        buildConfigField("boolean", "SELF_UPDATE", "${!fdroid}")
        if (testBuild) applicationIdSuffix = ".test"
        manifestPlaceholders["appName"] = if (testBuild) "Tandem Test" else "Tandem"
        // Phones and TVs are all ARM. -Pemulator adds the PC emulators' type, which would only waste space.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") + if (project.hasProperty("emulator")) listOf("x86", "x86_64") else emptyList() }
    }

    // Removes the permissions that only the updater needs.
    if (fdroid) sourceSets.getByName("release").manifest.srcFile("src/fdroid/AndroidManifest.xml")

    // Casting to a TV needs Google's library, which F-Droid doesn't accept, so that build gets a stand-in.
    sourceSets.getByName("main").java.srcDir(if (fdroid) "src/nocast/java" else "src/cast/java")
    if (!fdroid) listOf("debug", "release").forEach { sourceSets.getByName(it).manifest.srcFile("src/cast/AndroidManifest.xml") }

    // Leaves out a list of libraries that only Google can read, which F-Droid doesn't accept.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    signingConfigs {
        if (signing.containsKey("storeFile")) {
            create("release") {
                storeFile = rootProject.file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // Compresses VLC's large libraries, which halves the download for updates.
        jniLibs.useLegacyPackaging = true
    }
}

// Puts the finished APK in <project>/release, so nobody has to dig through app/build/outputs.
val copyReleaseApk by tasks.registering(Copy::class) {
    from(layout.buildDirectory.dir("outputs/apk/release")) { include("*.apk") }
    into(rootProject.layout.projectDirectory.dir("release"))
    val version = android.defaultConfig.versionName
    rename { name -> if ("unsigned" in name) "tandem-$version-unsigned.apk" else "tandem-$version.apk" }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(copyReleaseApk) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")

    implementation("org.videolan.android:libvlc-all:3.6.5")

    // Pairing codes. The scanner alone needs Android 7, so it gets the older core that runs on 6.
    implementation("com.journeyapps:zxing-android-embedded:4.3.0") { isTransitive = false }
    implementation("com.google.zxing:core:3.3.0")
    implementation("androidx.appcompat:appcompat:1.7.0")

    if (!fdroid) implementation("com.google.android.gms:play-services-cast-framework:21.5.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
