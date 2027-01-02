import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The release key never lives in the repository: Codemagic hands it over in these variables.
val keystorePath: String? = System.getenv("SLOT17_KEYSTORE_PATH")

android {
    namespace = "nl.slot17.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "nl.slot17.app"
        minSdk = 26
        targetSdk = 36
        // The same numbers as the iPhone app, so update notices compare against one versions.json.
        versionCode = 40
        versionName = "1.16.0"
        buildConfigField("boolean", "FROM_PLAY", "false")
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SLOT17_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SLOT17_KEY_ALIAS")
                keyPassword = System.getenv("SLOT17_KEY_PASSWORD")
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        // For Google Play (src/play): with the page on the car's screen, without the app's own updater.
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("boolean", "FROM_PLAY", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The languages, one set of tables for both apps.
    sourceSets.getByName("main").assets.srcDir(rootDir.resolve("../shared/i18n"))

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("slot17.screens", layout.buildDirectory.dir("screenshots").get().asFile.absolutePath)
            it.maxHeapSize = "2g"
            // LanguageTest shares the languages over four classes.
            it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 4).coerceIn(1, 4)
            // Compose's captureToImage needs Robolectric's hardware PixelCopy.
            it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
        }
    }

    lint {
        // Reported in the build log, but never a reason to have no APK.
        checkReleaseBuilds = false
        abortOnError = false
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.car.app)
    implementation(libs.car.app.projected)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.car.app.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
