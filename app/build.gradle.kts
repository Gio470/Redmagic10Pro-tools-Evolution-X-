plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

/**
 * Our own signing key. On a PC its four values live in ~/.gradle/gradle.properties, on CI in the
 * environment, never in this repository. Without them the builds fall back to a public test key.
 */
fun signingValue(name: String): String? =
    (providers.gradleProperty(name).orNull ?: System.getenv(name))?.takeIf { it.isNotBlank() }

val hasSigning = listOf(
    "SIGNING_STORE_FILE",
    "SIGNING_STORE_PASSWORD",
    "SIGNING_KEY_ALIAS",
    "SIGNING_KEY_PASSWORD"
).all { signingValue(it) != null }

android {
    namespace = "com.elitedarkkaiser.redmagic"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        // The id the phone installs this under. The Kotlin namespace above is deliberately left
        // alone: it is where every source file lives and what R is generated into, and it has no
        // bearing on what the package manager calls the app.
        applicationId = "com.evolution.redmagictools"
        minSdk = 28
        targetSdk = 35
        versionCode = 6
        versionName = "3.0.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    packaging { jniLibs.useLegacyPackaging = true }

    signingConfigs {
        // AOSP's public test key (build/make/target/product/security/testkey). Not a secret.
        create("aosp") {
            storeFile = file("signing/aosp-testkey.p12")
            storeType = "PKCS12"
            storePassword = "android"
            keyAlias = "testkey"
            keyPassword = "android"
        }
        if (hasSigning) {
            create("release") {
                storeFile = file(signingValue("SIGNING_STORE_FILE")!!)
                storePassword = signingValue("SIGNING_STORE_PASSWORD")
                keyAlias = signingValue("SIGNING_KEY_ALIAS")
                keyPassword = signingValue("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName(if (hasSigning) "release" else "aosp")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // Small, installable phone-test build: our key where it is set up, else the AOSP test key.
        create("preview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName(if (hasSigning) "release" else "aosp")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // Full stack traces in the CI log, so a failure says where it happened.
            test.testLogging {
                events("failed")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }

    buildFeatures {
        compose = true
        // CrashLog stamps the build into the report it writes.
        buildConfig = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    // Spring physics for Material 3 Expressive's motion (press/selection settle).
    implementation("androidx.dynamicanimation:dynamicanimation:1.0.0")

    // Compose draws the glass bar and controls, the sliders, the choices and the animated
    // backgrounds, each in a ComposeView inside an otherwise classic-Views UI.
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    // Material 3 Expressive's LoadingIndicator (the loading overlay), pinned rather than taken from
    // the BOM: the component is not in material3 1.4.0 stable -- it landed in the 1.4.0 alphas, was
    // pulled before 1.4.0-beta01, and returned in the 1.5.0 alphas. This alpha is the version that
    // carries it without moving the Compose runtime; 1.5.0-alpha would drag ui/foundation to
    // 1.12.0-beta01 underneath the glass bar, which is built on 1.10.3. The first-run guide uses its
    // MaterialShapes.
    implementation("androidx.compose.material3:material3:1.4.0-alpha18")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("io.github.kyant0:backdrop:1.0.6")
    // Settings' animated backgrounds (ported from MorpheApp/morphe-manager) gate their frame
    // loop on the host's lifecycle state via repeatOnLifecycle/LocalLifecycleOwner.
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    // compileOnly: the Xposed framework provides these classes at runtime, so they must not be
    // packaged. Stubs of our own, since the real artifact is on neither repository used here:
    // see xposed-api/README.md.
    compileOnly(project(":xposed-api"))

}
