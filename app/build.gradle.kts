import java.util.Properties
import java.io.FileInputStream
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "sk.pdf.app"
    // Compose 1.12 / Material3 1.5.0-alpha require compiling against API 37 (targetSdk stays 36)
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.mod3123.pdfandroid"
        minSdk = 28
        targetSdk = 37
        // Version code and name are read from gradle.properties for F-Droid compatibility
        versionCode = project.property("APP_VERSION_CODE").toString().toInt()
        versionName = project.property("APP_VERSION_NAME").toString()

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        // Play Store requirements
        multiDexEnabled = true
    }

    // Keep resources only for supported locales (strips untranslated
    // resources bundled by libraries like AppCompat/Play Services).
    // Replaces the removed defaultConfig.resConfigs(...) in AGP 9.
    androidResources {
        localeFilters.addAll(
            listOf("en", "ar", "de", "es", "fr", "hi", "id", "ja", "ko", "pt-rBR", "ru", "tk", "tr", "uz", "zh", "sk")
        )
    }

    signingConfigs {
        create("release") {
            val isCi = System.getenv("CI") == "true"
            if (isCi) {
                println("Configuring signing for CI...")
                val keystorePath = System.getenv("ANDROID_KEYSTORE_FILE") ?: "keystore.jks"
                val keystoreFile = file(keystorePath)

                if (keystoreFile.exists()) {
                    println("Keystore file found at: ${keystoreFile.absolutePath}")
                    storeFile = keystoreFile
                } else {
                    println("ERROR: Keystore file NOT found at: ${keystoreFile.absolutePath}")
                    // Don't throw here, let gradle fail naturally or subsequent checks fail
                }

                val kPassword = System.getenv("KEYSTORE_PASSWORD")
                val kAlias = System.getenv("KEY_ALIAS")
                val kKeyPassword = System.getenv("KEY_PASSWORD")

                println("KEYSTORE_PASSWORD present: ${!kPassword.isNullOrEmpty()}")
                println("KEY_ALIAS present: ${!kAlias.isNullOrEmpty()}")
                println("KEY_PASSWORD present: ${!kKeyPassword.isNullOrEmpty()}")
                // Mask alias for safety in logs though usually public
                println("KEY_ALIAS value: '${if (kAlias.isNullOrEmpty()) "null/empty" else kAlias}'")

                if (!kPassword.isNullOrEmpty() && !kAlias.isNullOrEmpty() && !kKeyPassword.isNullOrEmpty()) {
                    storePassword = kPassword
                    keyAlias = kAlias
                    keyPassword = kKeyPassword
                } else {
                    println("ERROR: One or more signing secrets are missing in CI environment.")
                    // Initialize with empty strings to verify if NPE comes from null values
                    storePassword = kPassword ?: ""
                    keyAlias = kAlias ?: ""
                    keyPassword = kKeyPassword ?: ""
                }
            } else {
                val keystorePropertiesFile = rootProject.file("keystore.properties")
                if (keystorePropertiesFile.exists()) {
                    val properties = Properties()
                    properties.load(FileInputStream(keystorePropertiesFile))
                    storeFile = rootProject.file(properties["storeFile"] as String)
                    storePassword = properties["storePassword"] as String
                    keyAlias = properties["keyAlias"] as String
                    keyPassword = properties["keyPassword"] as String
                }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Enable signing for CI builds or when keystore exists
            val isCi = System.getenv("CI") == "true"
            val keystorePath = System.getenv("ANDROID_KEYSTORE_FILE") ?: "keystore.jks"
            val keystoreFile = file(keystorePath)

            if (isCi && keystoreFile.exists()) {
                println("CI build detected with keystore - enabling signing")
                signingConfig = signingConfigs.getByName("release")
            } else if (keystoreFile.exists() && !isCi) {
                println("Local build with keystore - enabling signing")
                signingConfig = signingConfigs.getByName("release")
            } else {
                println("No keystore found or F-Droid build - skipping signing")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            // Play Store optimization
            isDebuggable = false
            isJniDebuggable = false

        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // composeOptions { kotlinCompilerExtensionVersion } is obsolete now that the
    // Compose Compiler ships as its own Kotlin plugin (org.jetbrains.kotlin.plugin.compose,
    // applied above) — its version is tied directly to the Kotlin version instead.

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/DEPENDENCIES"
            excludes += "META-INF/LICENSE"
            excludes += "META-INF/NOTICE"
            excludes += "META-INF/LICENSE.md"
            excludes += "META-INF/NOTICE.md"
            excludes += "META-INF/versions/9/module-info.class"
            // Apache POI / xmlbeans metadata clashes
            excludes += "META-INF/LICENSE.txt"
            excludes += "META-INF/NOTICE.txt"
            excludes += "META-INF/*.SF"
            excludes += "META-INF/*.DSA"
            excludes += "META-INF/*.RSA"
            // BouncyCastle post-quantum tables (pulled via pdfbox-android):
            // ~8MB of lattice parameter files for PQC algorithms the app
            // never uses (PDF encryption/signatures use AES/RSA only)
            excludes += "org/bouncycastle/pqc/**"
        }
        // 16 KB page alignment: store native libs uncompressed & page-aligned
        jniLibs {
            useLegacyPackaging = false
        }
    }

    bundle {
        language {
            enableSplit = false
        }
        density {
            enableSplit = true
        }
        abi {
            enableSplit = true
        }
    }
}

// Kotlin is built into AGP 9 (no org.jetbrains.kotlin.android plugin needed).
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // AndroidX Core & Lifecycle
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.documentfile:documentfile:1.0.1")

    // AppCompat for uCrop compatibility
    implementation("androidx.appcompat:appcompat:1.6.1")

    // RecyclerView for PDF viewer page management
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // ExifInterface for EXIF metadata reading (Apache 2.0)
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    // Compose BOM 2023.10.01 - Stable version
    implementation(platform("androidx.compose:compose-bom:2026.08.00"))
    // Requested: newest possible Material — overriding just material3 to the current
    // alpha/dev train on top of an otherwise-stable BOM. This is intentionally the
    // riskiest single line in this upgrade (alpha APIs can change or break between
    // releases); drop back to the BOM-managed stable 1.4.0 by deleting this line if
    // it causes trouble.
    implementation("androidx.compose.material3:material3:1.5.0-alpha27")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // Using extended icons - consider switching to subset for smaller APK
    implementation("androidx.compose.material:material-icons-extended")

    // Compose Navigation & ViewModel
    implementation("androidx.navigation:navigation-compose:2.7.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")

    // PDF Tools - PdfBox-Android for PDF manipulation
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // Office documents: DOCX view + DOCX-to-PDF (Apache 2.0, FOSS-safe all flavors)
    implementation("org.apache.poi:poi:5.2.5")
    implementation("org.apache.poi:poi-ooxml:5.2.5")
    implementation("org.apache.poi:poi-scratchpad:5.2.5")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // Coil for image loading (Apache 2.0) - lightweight (~2MB)
    implementation("io.coil-kt:coil-compose:2.5.0")

    // Glide for advanced image loading with EXIF rotation support (BSD-like license)
    // v4.16.0+ AVIF decoder is 16KB page-aligned
    implementation("com.github.bumptech.glide:glide:4.16.0")
    ksp("com.github.bumptech.glide:ksp:4.16.0")

    // uCrop for lightweight image cropping (Apache 2.0)
    // v2.2.9+ includes 16KB page-aligned native libraries
    implementation("com.github.yalantis:ucrop:2.2.9")

    // Room Database
    val roomVersion = "2.8.5" // 2.6.1 crashes on KSP2: "unexpected jvm signature V"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // DataStore for preferences
    implementation("androidx.datastore:datastore-preferences:1.0.0")
    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.11.1")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.08.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")

    // Debug
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // Fragment KTX (used by legacy viewer and other components)
    implementation("androidx.fragment:fragment-ktx:1.8.5")
}
dependencies {
    testImplementation("androidx.test:core-ktx:1.5.0")
    testImplementation("androidx.test.ext:junit-ktx:1.1.5")
}