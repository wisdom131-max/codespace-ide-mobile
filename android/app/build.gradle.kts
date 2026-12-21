import java.util.Properties
import java.util.Date
import java.text.SimpleDateFormat
import java.io.FileInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
    id("com.google.gms.google-services")
}

// Read signing config from keystore.properties if present (not committed)
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) load(FileInputStream(keystorePropsFile))
}

android {
    namespace = "com.codespace.ide"
    compileSdk = 34

    // Advisor follow-up (2026-10-15, CI hygiene): the FULL unit-test task now
    // executes every suite. Pure-JVM suites whose production classes call
    // android.util.Log need default-value stubs (a stubbed Log call throws
    // "not mocked" otherwise), and org.json (JSONObject/JSONArray) needs a REAL
    // JVM implementation on the test classpath — the Android framework stub
    // throws. Both only affect the test environment; nothing ships.
    testOptions {
        unitTests.isReturnDefaultValues = true
        // G31 (2026-12-21): owner asked for the simulation to run with a REAL Android context, not
        // stubs, because a JVM test with stub android.jar cannot tell him what his phone will do.
        // Robolectric gives the JVM a real Context, real files and real SharedPreferences.
        unitTests.isIncludeAndroidResources = true
    }

    // Keep this at or above any versionCode an owner device may already have installed.
    // Owner ruling 2026-11-10: every APK must be ABOVE 3684. 3,685 is the floor, so even a
    // truncated checkout that cannot count commits produces an installable build.
    val VERSION_CODE_FLOOR = 3_685

    defaultConfig {
        applicationId = "com.codespace.ide"
        minSdk = 26
        targetSdk = 28
        // Auto-increments on every commit so Android always accepts the APK as a
        // newer version — no "downgrade blocked" or "version already installed" errors.
        // FLOOR (owner report 2026-11-08): his installed build reports Build 3679 while this
        // repository's commit count for that same build was 859, so the APK's code is NOT
        // explained by this scheme alone - that discrepancy is still UNVERIFIED at the APK
        // level. What is certain is the install rule: Android refuses a versionCode lower than
        // the installed one. The floor makes every future APK installable over 3679 no matter
        // which scheme produced it, and the count still drives it upward from there.
        versionCode = maxOf(
            providers.exec {
                commandLine("git", "rev-list", "--count", "HEAD")
            }.standardOutput.asText.get().trim().toIntOrNull() ?: 0,
            VERSION_CODE_FLOOR,
        )
        versionName = "1.0.0"
        // P32: Expose git commit hash for Settings/About display — identifies exact build
        val gitHash = providers.exec {
            commandLine("git", "rev-parse", "--short", "HEAD")
        }.standardOutput.asText.get().trim()
        buildConfigField("String", "GIT_HASH", "\"$gitHash\"")
        // BATCH10-P00 (advisor addendum 2026-10-18): BUILD STAMP — the app prints
        // commit + CI run + build time at startup and in Settings/About, so the
        // owner's saved Output logs always identify WHICH APK produced them.
        // GITHUB_RUN_NUMBER is a default env var in every Actions step (no workflow
        // change needed); local builds print "local" + the wall clock so the stamp
        // is never absent.
        val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER") ?: "local"
        // NOTE (CI red 39168284365 + 39170020459): QUALIFIED java.* references do NOT
        // resolve inside the defaultConfig receiver ("Unresolved reference: time/util" —
        // `java` is shadowed there). Top-level import + simple name works (the file's
        // own Properties idiom).
        val buildTime = try {
            SimpleDateFormat("yyyy-MM-dd HH:mm").format(Date())
        } catch (_: Exception) { "unknown" }
        buildConfigField("String", "CI_RUN_NUMBER", "\"$ciRunNumber\"")
        buildConfigField("String", "BUILD_TIME", "\"$buildTime\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
        // abiFilters removed — splits abi block controls which ABIs are built
        // Having both ndk abiFilters AND splits abi causes Gradle conflict:
        // "Conflicting configuration: abiFilters cannot be present when splits abi filters are set"
        externalNativeBuild {
            cmake {
                cppFlags += ""
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    ndkVersion = "26.1.10909125"

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            if (keystorePropsFile.exists()) {
                storeFile = file(keystoreProps["storeFile"] as String)
                storePassword = keystoreProps["storePassword"] as String
                keyAlias = keystoreProps["keyAlias"] as String
                keyPassword = keystoreProps["keyPassword"] as String
            } else {
                // CI: read from environment variables
                System.getenv("KEYSTORE_FILE")?.let { storeFile = file(it) }
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        getByName("debug") {
            // No applicationIdSuffix — same ID as release so debug APKs can update
            // directly over the installed release without needing an uninstall first.
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    flavorDimensions += "env"
    productFlavors {
        create("dev") {
            dimension = "env"
            buildConfigField("String", "API_BASE_URL", "\"http://10.0.2.2:8080/api/v1\"")
        }
        create("staging") {
            dimension = "env"
            buildConfigField("String", "API_BASE_URL", "\"https://codespace-ide-backend.onrender.com/api/v1\"")
        }
        create("prod") {
            dimension = "env"
            buildConfigField("String", "API_BASE_URL", "\"https://codespace-ide-backend.onrender.com/api/v1\"")
        }
    }

    // Keep per-ABI APKs small for 3-8 GB devices
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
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
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }

    sourceSets {
        getByName("main") {
            jniLibs.srcDirs("src/main/jniLibs")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            // BUILD 4080/4082: "2 files found with path 'lib/x86/libonnxruntime.so'". The vendored
            // sherpa AAR carries a shared onnxruntime for x86 and onnxruntime-android carries its own,
            // so the merge cannot choose. The split below ships arm64-v8a, armeabi-v7a and x86_64 -
            // x86 is not built at all - so dropping x86 natives here removes the clash without
            // touching a single architecture a phone runs. (An ndk abiFilters block was tried first
            // and cannot be used: it conflicts with the splits block that already exists.)
            excludes += setOf("lib/x86/**")
        }
        resources {
            excludes += setOf(
                "META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/INDEX.LIST"
            )
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)

    // WP2: the rebuilt pure-JVM chat engine (adapters, budget guard, SSE).
    implementation(project(":engine"))

    // Project 2.12 (OCR): ML Kit Latin text recognition, BUNDLED on purpose. The unbundled path
    // downloads its model through Google Play Services on first use, which is exactly the silent
    // download the owner forbids; ~4MB per architecture buys an offline-from-first-launch reader.
    implementation("com.google.mlkit:text-recognition:16.0.1")

    // PROJECT NINE 10.26: the trained embedding model runs on ONNX Runtime. Chosen over a
    // Play-Services downloader because the model must be verifiable and stored where we say.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.17.1")
    // OWNER DECISION (2026-11-23): vendor the OFFICIAL prebuilt library, pinned by checksum, rather
    // than inventing Maven coordinates or adopting a third-party repackage. sherpa-onnx 2.0.3,
    // static-linked onnxruntime, so it cannot fight the onnxruntime-android used by the embedder:
    // its classes.jar carries 135 com.k2fsa classes and ZERO ai.onnxruntime ones.
    // sha256 7744a3a8f08f017d59c2d8ed8d9b700345561f5abe9f4e06dc6eaef3a0b977b4 (39MB, 4 ABIs).
    implementation(files("libs/sherpa-onnx-2.0.3-static.aar"))

    // Firebase BOM — manages all Firebase lib versions
    implementation(platform("com.google.firebase:firebase-bom:33.1.0"))
    implementation("com.google.firebase:firebase-auth-ktx")
    implementation("com.google.firebase:firebase-analytics-ktx")

    // Google Sign-In — Credential Manager (modern, replaces legacy GoogleSignIn)
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // Compose + Material 3
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.webkit:webkit:1.14.0")  // P48: WebSettingsCompat.setUserAgentMetadata for Sec-CH-UA override
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")

    // DI
    implementation("com.google.dagger:hilt-android:2.52")
    ksp("com.google.dagger:hilt-compiler:2.52")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")
    implementation("androidx.hilt:hilt-work:1.2.0")
    ksp("androidx.hilt:hilt-compiler:1.2.0")

    // Room
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // DataStore
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // AndroidX annotation
    implementation("androidx.annotation:annotation:1.8.0")

    // jtokkit — REAL BPE tokenizer (o200k_base / cl100k_base) for chat context counting.
    // Exact for OpenAI-family models; close proxy for DeepSeek/xAI/custom OpenAI-compatible.
    implementation("com.knuddels:jtokkit:1.1.0")

    // Tar/XZ extraction for Ubuntu rootfs
    implementation("org.apache.commons:commons-compress:1.26.0")
    // C12 Stage 3 U4 (advisor GO 2026-10-20): PDF text extraction. Apache-2.0
    // port of Apache PDFBox 2.0.27 to Android (TomRoush/PdfBox-Android), latest
    // stable release (2.0.27.0, 2023-01-02), min API 19 (our minSdk 26), no
    // native parts, ships its own R8/ProGuard consumer rules. PINNED: the CI
    // "Verify pinned pdfbox-android checksum" step fails the build on any
    // change to the artifact bytes. BouncyCastle (bcprov/bcpkix/bcutil) is
    // EXCLUDED on purpose: it is only needed to DECRYPT encrypted PDFs, which
    // we honestly refuse anyway ("encrypted or password-protected — not
    // supported yet"); an encrypted PDF surfaces as a NoClassDefFoundError
    // that we classify into that same honest refusal.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0") {
        exclude(group = "org.bouncycastle")
    }
    implementation("org.tukaani:xz:1.9")
    implementation("androidx.core:core-splashscreen:1.0.1")
    // P2.C: Zstandard decoding for .zst and .tar.zst. The PLAIN JAR is unusable on Android - it
    // carries desktop .so files only (linux/, darwin/, win/) and loading it throws
    // UnsatisfiedLinkError on device. The @aar variant carries jni/{arm64-v8a,armeabi-v7a,x86,x86_64},
    // which Gradle packages into the APK as normal native libs, so the coordinate asks for the aar.
    // zstd-jni: BSD-2-Clause; the bundled zstd C library: BSD-3-Clause.
    implementation("com.github.luben:zstd-jni:1.5.6-4@aar")
    // P2.C: RAR reading (1.4, 4.x, 5.x). Pure Java, no native parts, Java 8 bytecode.
    // LICENSE: UnRAR licence - free to use for HANDLING RAR archives, forbidden for building a
    // RAR-compatible archiver. VN Code only ever reads RAR (RarEngine), so the restriction holds by
    // construction: there is no RAR creation path anywhere in this app.
    implementation("com.github.junrar:junrar:8.1.2")
    // junrar logs through slf4j. Without a provider it prints "No SLF4J providers were found" into
    // the terminal stream on first use; slf4j-nop (4 KB, no runtime) keeps that noise out of the
    // agent's own output.
    implementation("org.slf4j:slf4j-nop:2.0.17")
    // The @aar above carries ANDROID natives only, so JVM unit tests would fail at the first decode
    // with UnsatisfiedLinkError. This classifier jar is the desktop (CI = linux/amd64) native and is
    // TEST-SCOPED: it never reaches the APK. The binding classes still come from the aar.
    testImplementation("com.github.luben:zstd-jni:1.5.6-4:linux_amd64@jar")

    // Network
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    // IG09 (2026-09-27): retrofit + its kotlinx converter DELETED from the build —
    // the dead ApiService surface was the last Kotlin consumer (zero imports remain).

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // WorkManager
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // DocumentFile for SAF folder picker
    implementation("androidx.documentfile:documentfile:1.0.1")

    // Security (Keystore-backed encrypted storage)
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.biometric:biometric:1.2.0-alpha05")
    implementation("androidx.fragment:fragment-ktx:1.8.2")

    // Git (on-device)
    implementation("org.eclipse.jgit:org.eclipse.jgit:6.10.0.202406032230-r")
    implementation("org.jruby.joni:joni:2.2.6")
    implementation("org.jruby.jcodings:jcodings:1.0.61")
    implementation("com.google.code.gson:gson:2.11.0")

    // IG06 (P3d): the orphaned SSHJ+TOFU stack was deleted along with this dependency —
    // the live ssh-CLI path (rootfs openssh, accept-new) is the app's only SSH transport,
    // and its trust store is the rootfs known_hosts, now visible in SshManagerSheet.

    // Tests
    testImplementation("junit:junit:4.13.2")
    // G31: a real Android Context for the end-to-end simulation (see the testOptions note above).
    testImplementation("org.robolectric:robolectric:4.13")
    // Real org.json for JVM unit tests (SessionStateStoreTest legacy-blob reader,
    // DAPClientTest DAP-message codec) — the Android stub throws.
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    // C12-U6-b fix 4 (advisor item 4, 2026-10-23): the REAL upstream PDFBox
    // 2.0.27 parser for JVM tests (PdfTruncatedFixtureUpstreamTest) — upstream
    // of the pinned com.tom-roush:pdfbox-android:2.0.27.0 port, same parsing
    // code line (COSParser/PDDocument/PDFTextStripper). No classpath
    // collision: the port lives under com.tom_roush.pdfbox.*, this under
    // org.apache.pdfbox.*. JVM tests only, never packaged.
    testImplementation("org.apache.pdfbox:pdfbox:2.0.27")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

