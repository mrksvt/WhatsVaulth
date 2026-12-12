import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Locale
import java.util.Properties
import kotlin.time.Duration.Companion.milliseconds

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.materialthemebuilder)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.kspPlugin)
}

val donaturProps = Properties().apply {
    val f = rootProject.file("donatur.properties")
    if (f.exists()) load(f.inputStream())
}
fun donaturToken() = donaturProps.getProperty("TELEGRAM_BOT_TOKEN", "")
fun donaturChatId() = donaturProps.getProperty("TELEGRAM_CHAT_ID", "")

// Kredensial keystore stable. File ini tidak di-commit (lihat .gitignore).
// Dipakai hanya oleh buildType release. BuildType debug tetap memakai
// debug keystore bawaan Android, yang dipakai untuk build beta/prerelease.
val signingProps = Properties().apply {
    val f = rootProject.file("signing.properties")
    if (f.exists()) load(f.inputStream())
}
fun signingProp(key: String): String? = signingProps.getProperty(key)?.takeIf { it.isNotBlank() }

fun getGitHashCommit(): String {
    return try {
        val processBuilder = ProcessBuilder("git", "rev-parse", "HEAD")
        val process = processBuilder.start()
        process.inputStream.bufferedReader().readText().trim().substring(0,8)
    } catch (_: Exception) {
        "unknown"
    }
}

val gitHash: String = getGitHashCommit().uppercase(Locale.getDefault())
val versionSuffix: String = if (project.hasProperty("versionSuffix")) "-${project.property("versionSuffix")}" else ""

fun getBuildTypeSuffix(buildType: String): String = when (buildType) {
    "debug" -> "-debug"
    else -> "-release"
}

android {
    namespace = "com.mrksvt.waen"
    //noinspection GradleDependency
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    flavorDimensions += "version"

    productFlavors {
        create("whatsapp") {
            dimension = "version"
            applicationIdSuffix = ""
            isDefault = true
        }
        create("business") {
            dimension = "version"
            applicationIdSuffix = ".w4b"
        }
    }

    defaultConfig {
        applicationId = "com.mrksvt.waen"
        minSdk = 28
        //noinspection OldTargetApi
        targetSdk = 34
        // Dinaikkan bertahap supaya build debug bisa dipasang sebagai pembaruan
        // (bukan install ulang) di perangkat yang sudah memakai versi sebelumnya.
        versionCode = 16
        versionName = "1.7.0$versionSuffix ($gitHash)_mrksvt"
        // versionName final ditentukan per buildType di applicationVariants.all
        multiDexEnabled = true

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        signingConfigs.create("config") {
            val androidStoreFile = signingProp("androidStoreFile")
            if (!androidStoreFile.isNullOrEmpty()) {
                storeFile = rootProject.file(androidStoreFile)
                storePassword = signingProp("androidStorePassword")
                keyAlias = signingProp("androidKeyAlias")
                keyPassword = signingProp("androidKeyPassword")
            }
        }

        ndk {
            abiFilters.add("armeabi-v7a")
            abiFilters.add("arm64-v8a")
            abiFilters.add("x86_64")
        }

        buildConfigField("Boolean", "RESET_ON_INSTALL", "false")
        buildConfigField("Boolean", "DISABLE_ANTI_UPDATER", "false")

    }

    packaging {
        resources {
            excludes += "META-INF/**"
            excludes += "okhttp3/**"
            excludes += "kotlin/**"
            excludes += "org/**"
            excludes += "**.properties"
            excludes += "**.bin"
        }

        jniLibs {
            useLegacyPackaging = false
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {

        debug {
            isMinifyEnabled = true  // Minify debug untuk mengurangi ukuran
            isShrinkResources = true  // Shrink resources di debug
            // Beta/prerelease memakai keystore stabil dari signing.properties kalau ada.
            // Sebelumnya selalu signingConfigs["debug"], dan di GitHub Actions keystore
            // debug dibuat acak per runner, jadi tiap build punya signature berbeda dan
            // harus uninstall dulu. Fallback ke debug keystore hanya untuk build lokal
            // yang memang tidak punya signing.properties.
            signingConfig =
                if (signingConfigs["config"].storeFile != null) signingConfigs["config"] else signingConfigs["debug"]
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            buildConfigField("Boolean", "DONATUR", "false")
            buildConfigField("String", "BUILD_VERSION_NAME", "\"1.7.0${versionSuffix} ($gitHash)_mrksvt\"")
            buildConfigField("String", "TELEGRAM_BOT_TOKEN", "\"\"")
            buildConfigField("String", "TELEGRAM_CHAT_ID", "\"\"")
            // buildConfigField("Boolean", "DISABLE_ANTI_UPDATER", "true")  // Nonaktifkan jika tidak diperlukan
        }

        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Stable: keystore dari signing.properties. Kalau file kredensial
            // belum ada, jatuh ke debug keystore supaya build tidak gagal.
            signingConfig =
                if (signingConfigs["config"].storeFile != null) signingConfigs["config"] else signingConfigs["debug"]
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            buildConfigField("Boolean", "DONATUR", "true")
            buildConfigField("String", "BUILD_VERSION_NAME", "\"1.7.0${versionSuffix} ($gitHash)_mrksvt\"")
            buildConfigField("String", "TELEGRAM_BOT_TOKEN", "\"${donaturToken()}\"")
            buildConfigField("String", "TELEGRAM_CHAT_ID", "\"${donaturChatId()}\"")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
        aidl = true
        resValues = true
    }


    lint {
        disable += "SelectedPhotoAccess"
        baseline = file("lint-baseline.xml")
    }

    // Ship only the languages the app is translated to; libraries bring many others
    androidResources.localeFilters += listOf(
        "en", "ar", "de", "es", "fr", "id", "in", "it", "pt", "ru", "tr", "zh"
    )

    applicationVariants.all {
        val isBusiness = flavorName == "business"
        val appName = if (isBusiness) "WhatsVault Business" else "WhatsVault"
        resValue("string", "app_name", appName)

        val buildSuffix = getBuildTypeSuffix(buildType.name)
        val baseVersion = "1.7.0$versionSuffix-beta$buildSuffix ($gitHash)_mrksvt"

        outputs.all {
            val apkName = if (isBusiness) "WhatsVault-Business" else "WhatsVault"
            (this as BaseVariantOutputImpl).outputFileName = "$apkName-$baseVersion.apk"
        }
    }

    materialThemeBuilder {
        themes {
            for ((name, color) in listOf(
                "Green" to "4FAF50",
                "Blue" to "3B82F6",
                "Cyan" to "06B6D4",
                "Purple" to "8B5CF6",
                "Orange" to "F97316",
                "Red" to "EF4444",
                "Pink" to "EC4899"
            )) {
                create("Material$name") {
                    lightThemeFormat = "ThemeOverlay.Light.%s"
                    darkThemeFormat = "ThemeOverlay.Dark.%s"
                    primaryColor = "#$color"
                }
            }
        }
        // Add Material Design 3 color tokens (such as palettePrimary100) in generated theme
        // rikka.material >= 2.0.0 provides such attributes
        generatePalette = true
    }

}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.colorpicker)
    implementation(libs.androidsvg)
    implementation(libs.dexkit)
    implementation(libs.flatbuffers)
    compileOnly(libs.libxposed.legacy)
    ksp(libs.androidx.room.compiler)

    implementation(libs.core)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.navigation.fragment)
    implementation(libs.androidx.navigation.ui)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.rikkax.appcompat)
    implementation(libs.rikkax.core)
    implementation(libs.material)
    implementation(libs.rikkax.material)
    implementation(libs.rikkax.material.preference)
    implementation(libs.rikkax.widget.borderview)
    implementation(libs.jstyleparser)
    implementation(libs.okhttp)
    implementation(libs.filepicker)
    implementation(libs.betterypermissionhelper)
    implementation(libs.bcpkix.jdk18on)
    implementation(libs.arscblamer)
    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    implementation(libs.markwon.core)
    implementation(libs.androidx.work.runtime)

    testImplementation(libs.junit)
}


configurations.all {
    exclude("androidx.appcompat", "appcompat")
    exclude("org.jetbrains.kotlin", "kotlin-stdlib-jdk7")
    exclude("org.jetbrains.kotlin", "kotlin-stdlib-jdk8")
    resolutionStrategy {
        force("com.google.guava:guava:33.3.1-jre")
        eachDependency {
            if (requested.group == "com.google.guava" && requested.name == "guava" && requested.version == "+") {
                useVersion("33.3.1-jre")
            }
        }
    }
}

tasks.configureEach {
    if (name.endsWith("ReleaseArtProfile")) {
        enabled = false
    }
}

interface InjectedExecOps {
    @get:Inject val execOps: ExecOperations
}


afterEvaluate {
    listOf("installWhatsappDebug", "installWhatsappRelease").forEach { taskName ->
        tasks.findByName(taskName)?.doLast {
            runCatching {
                val injected  = project.objects.newInstance<InjectedExecOps>()
                runBlocking {
                    delay(500.milliseconds)
                    injected.execOps.exec {
                        commandLine(
                            "adb",
                            "shell",
                            "am",
                            "force-stop",
                            project.properties["debug_package_name"]?.toString()
                        )
                    }
                    injected.execOps.exec {
                        commandLine(
                            "adb",
                            "shell",
                            "monkey",
                            "-p",
                            project.properties["debug_package_name"].toString(),
                            "1"
                        )
                    }
                }
            }
        }
    }
}
