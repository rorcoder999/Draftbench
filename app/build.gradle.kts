plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.draftbench"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.draftbench"
        minSdk = 28
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0-alpha"

        // Spec IV.1: the app ships no network code, so no locales are fetched either.
        resourceConfigurations += listOf("en")
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // Spec VII.5.2 trap #4: never ship a fat universal APK once native libs land.
    // No native dependencies exist yet, so splitting would only produce identical
    // copies. Flip this on in the same PR that introduces OpenCV.
    splits {
        abi {
            isEnable = false
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // The engines covered by unit tests are deliberately free of Android types, so
    // they run on the JVM without Robolectric. This flag only stops an accidental
    // android.util.Log call in a future test from throwing "not mocked".
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "META-INF/*.version",
                "kotlin/**",
                "DebugProbesKt.bin",
            )
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.4")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    // Spec VII.5.2 trap #1: material-icons-EXTENDED is banned. Core only.
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.documentfile:documentfile:1.0.1")

    // Barcode encode/decode. Pure Java, ~530 KB, no network and no model files —
    // it is an algorithm, which is why it passes the IV.3 gates (spec VII.1).
    implementation("com.google.zxing:core:3.5.3")

    // PDF read/write for Category B. ~6 MB, offline, no models. Spec VII.5 budgeted
    // for writing our own parser instead; at the agreed 100 MB ceiling that trade
    // is not worth several weeks and hand-rolled AES on the critical path.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // PKCS#7/CMS for PAdES signing (feature 14). The jdk15to18 variants are the
    // ones built for Android's Java level. Spec VII.5.5 warned against hand-rolling
    // CMS: signature generation is exactly the code you do not improvise.
    implementation("org.bouncycastle:bcprov-jdk15to18:1.78.1")
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.78.1")

    // OCR (feature 58). The BUNDLED variant on purpose: the model ships inside the
    // APK and runs on device, so this does not need Play Services and does not make
    // a network call. The app still declares no INTERNET permission — see the
    // manifest gate below, which is unchanged and still enforced.
    //
    // This is a deliberate reversal of spec IV.2's zero-ML rule, agreed with the
    // project owner. What it costs is real and is stated in the UI rather than
    // buried: output is a guess rather than a deterministic transform, Latin script
    // only, printed text only. See OcrEngine's documentation.
    implementation("com.google.mlkit:text-recognition:16.0.1")

    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.ui:ui-tooling-preview")

    // JUnit 4 only. The pure-logic engines need no mocking framework, and a test
    // dependency that pulls a network or ML transitive would fail the IV.3 gates
    // like any other — the blocklist scans unit-test classpaths too.
    testImplementation("junit:junit:4.13.2")
}

// ---------------------------------------------------------------------------
// Spec IV.3 — build gates. These are the guarantees. They run before `check`
// and are meant to fail the build, not warn.
// ---------------------------------------------------------------------------

/** IV.3 gate 1 — the app must not be able to reach the network, or the microphone. */
val verifyNoNetworkPermission by tasks.registering {
    group = "verification"
    description = "Fails if INTERNET / ACCESS_NETWORK_STATE / RECORD_AUDIO appear in any manifest."

    val manifests = fileTree(projectDir) {
        include("src/**/AndroidManifest.xml")
    }
    val mergedDir = layout.buildDirectory.dir("intermediates/merged_manifests")
    inputs.files(manifests)

    doLast {
        val banned = setOf(
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.RECORD_AUDIO",
        )
        val androidNs = "http://schemas.android.com/apk/res/android"

        // Parse the XML rather than grepping the text. A substring scan also matches
        // the permission name inside a comment explaining why it is absent, which
        // makes the gate fire on its own documentation.
        val parser = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }

        fun permissionsIn(f: java.io.File): List<String> {
            val doc = runCatching { parser.newDocumentBuilder().parse(f) }
                .getOrElse { throw GradleException("Cannot parse ${f.relativeTo(rootDir)}: ${it.message}") }
            return listOf("uses-permission", "uses-permission-sdk-23")
                .flatMap { tag ->
                    val nodes = doc.getElementsByTagName(tag)
                    (0 until nodes.length).mapNotNull { i ->
                        (nodes.item(i) as? org.w3c.dom.Element)
                            ?.getAttributeNS(androidNs, "name")
                            ?.takeIf { it.isNotEmpty() }
                    }
                }
        }

        val toCheck = manifests.files.toMutableList()
        mergedDir.get().asFile.walkTopDown()
            .filter { it.name == "AndroidManifest.xml" }
            .forEach { toCheck += it }

        val violations = mutableListOf<String>()
        toCheck.filter { it.isFile }.forEach { f ->
            permissionsIn(f).filter { it in banned }.forEach { perm ->
                violations += "${f.relativeTo(rootDir)} declares $perm"
            }
        }
        if (violations.isNotEmpty()) {
            throw GradleException(
                "OFFLINE GUARANTEE VIOLATED (spec IV.1):\n  " + violations.joinToString("\n  ") +
                    "\nA dependency may have merged a permission in. Find it with:\n" +
                    "  ./gradlew :app:processDebugMainManifest --info"
            )
        }
        logger.lifecycle("[gate] offline guarantee: no INTERNET / NETWORK_STATE / RECORD_AUDIO. OK")
    }
}

/** IV.3 gates 2+3 — no network client and no ML runtime may enter the dependency graph. */
val verifyDependencyBlocklist by tasks.registering {
    group = "verification"
    description = "Fails if a banned network or ML dependency is on the runtime classpath."

    doLast {
        val bannedFragments = listOf(
            // network clients. These stay banned: the app has no INTERNET
            // permission, so any of them would be dead weight that also implies a
            // capability the app does not have.
            "okhttp", "retrofit", "ktor-client", "firebase",
            "volley", "apache.httpcomponents",
            // Machine learning is no longer banned outright — OCR (feature 58) uses
            // the bundled ML Kit recognizer. The runtimes below remain blocked
            // because nothing here needs them, and each is tens of megabytes that
            // would arrive without anyone deciding to add it.
            "onnxruntime", "tensorflow", "pytorch", "whisper",
        )
        // ML Kit's bundled text recognition pulls play-services-* artifacts for its
        // task and basement plumbing. They ship no network capability the app can
        // use without INTERNET, which the manifest gate still forbids.
        val allowed = listOf(
            "play-services-basement", "play-services-base", "play-services-tasks",
            "play-services-mlkit", "play-services-vision",
        )

        val found = mutableSetOf<String>()
        configurations
            .filter { it.name.endsWith("RuntimeClasspath") && it.isCanBeResolved }
            .forEach { cfg ->
                runCatching {
                    cfg.resolvedConfiguration.lenientConfiguration.allModuleDependencies.forEach { dep ->
                        val id = "${dep.moduleGroup}:${dep.moduleName}"
                        bannedFragments.forEach { frag ->
                            if (id.contains(frag, ignoreCase = true) && allowed.none { id.contains(it) }) {
                                found += "$id (matched '$frag') via ${cfg.name}"
                            }
                        }
                    }
                }
            }
        if (found.isNotEmpty()) {
            throw GradleException(
                "BANNED DEPENDENCY (spec IV.3):\n  " + found.joinToString("\n  ")
            )
        }
        logger.lifecycle("[gate] dependency blocklist: clean. OK")
    }
}

/**
 * IV.3 gate 3b — no model weights may be checked into first-party sources.
 *
 * The zero-ML rule was dropped for OCR (feature 58), but the model that arrived
 * with it is a *declared dependency* the owner agreed to. This gate now guards a
 * narrower and still useful line: nobody drops a loose model file into `src/` by
 * hand, where it would ship with no coordinate, no version and no licence trail.
 * Adding a model means adding a dependency and saying so out loud.
 */
val verifyNoMlArtifacts by tasks.registering {
    group = "verification"
    description = "Fails if loose model weights are checked into app sources."

    doLast {
        val bannedExt = setOf("onnx", "tflite", "pt", "pth", "gguf", "traineddata", "caffemodel", "pb")
        val hits = fileTree(projectDir) { include("src/**") }
            .filter { it.extension.lowercase() in bannedExt }
            .map { it.relativeTo(rootDir).path }
        if (hits.isNotEmpty()) {
            throw GradleException(
                "LOOSE MODEL FILE IN SOURCES:\n  " + hits.joinToString("\n  ") +
                    "\nModels belong to a declared dependency, not to src/."
            )
        }
        logger.lifecycle("[gate] no loose model files in sources. OK")
    }
}

/** VII.5.4 — the size budget only holds if a gate enforces it. */
val verifySizeBudget by tasks.registering {
    group = "verification"
    description = "Fails if the release APK exceeds the agreed budget."

    // User-agreed ceiling: 100 MB. Spec VII.5 target for Core is 24 MB; the gap is
    // deliberate headroom for LibreOfficeKit-adjacent work landing in-package.
    val budgetMb = (project.findProperty("draftbench.sizeBudgetMb") as String?)?.toInt() ?: 100

    doLast {
        val apks = layout.buildDirectory.dir("outputs/apk/release").get().asFile
            .walkTopDown().filter { it.extension == "apk" }.toList()
        if (apks.isEmpty()) {
            logger.lifecycle("[gate] size budget: no release APK built yet, skipping.")
            return@doLast
        }
        apks.forEach { apk ->
            val mb = apk.length() / 1_048_576.0
            logger.lifecycle("[gate] ${apk.name}: %.1f MB (budget %d MB)".format(mb, budgetMb))
            if (mb > budgetMb) {
                throw GradleException(
                    "SIZE BUDGET EXCEEDED (spec VII.5.4): ${apk.name} is %.1f MB, budget is %d MB."
                        .format(mb, budgetMb)
                )
            }
        }
    }
}

tasks.named("check") {
    dependsOn(verifyNoNetworkPermission, verifyDependencyBlocklist, verifyNoMlArtifacts)
}

tasks.matching { it.name == "assembleRelease" }.configureEach {
    finalizedBy(verifySizeBudget)
}

tasks.matching { it.name.startsWith("assemble") }.configureEach {
    dependsOn(verifyNoNetworkPermission, verifyNoMlArtifacts)
}
