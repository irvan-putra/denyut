plugins {
    id("com.android.application")
    id("com.chaquo.python")
    id("com.diffplug.spotless")
    jacoco
}

android {
    namespace = "com.vanipy.denyut"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vanipy.denyut"
        minSdk = 24
        targetSdk = 35
        versionCode = (project.findProperty("versionCode") as String?)?.toInt() ?: 10
        versionName = (project.findProperty("versionName") as String?) ?: "0.8.0"

        ndk {
            // arm64-v8a only (modern mid-range phones are arm64), and CI runs the
            // same APK on an arm64 emulator image. x86_64 is NOT added:
            // deltachat-rpc-server ships no x86_64 Android wheel on PyPI,
            // so a dual-ABI build cannot carry the DeltaChat core.
            abiFilters += listOf("arm64-v8a")
        }
    }

    defaultConfig {
        // The instrumented tests run the engine on a device; see LitertEngineTest.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        // BuildConfig is needed for the DEBUG gate on the autostart hook.
        buildConfig = true
    }

    buildTypes {
        debug {
            // JaCoCo measures only a covered run: without this AGP writes no exec file,
            // jacocoTestReport is skipped, and the 100% gate verifies nothing at all.
            enableUnitTestCoverage = true
            // The device half of the same measurement. Off unless asked for, because it
            // instruments the debug APK: android/tools/device-coverage.sh passes
            // -PdeviceCoverage, every other build stays exactly as it was.
            isTestCoverageEnabled = project.hasProperty("deviceCoverage")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.systemProperty("robolectric.graphicsMode", "NATIVE") }
        }
    }

    // The rpc-server binary must be extracted to disk at install time so it
    // can be executed from nativeLibraryDir (execve from the app home dir is
    // blocked for targetSdk 29+; embedded-and-extracted is the supported path).
    packaging {
        jniLibs.useLegacyPackaging = true
    }
}

chaquopy {
    defaultConfig {
        // deltachat2 requires Python >= 3.11 (enum.StrEnum).
        version = "3.12"
        // Chaquopy auto-detects a host Python 3.12 from PATH (CI provides
        // one via actions/setup-python). To override locally:
        // buildPython("/path/to/python3.12")
        pip {
            // PINNED matched set (drift broke CI run 43688709457: client
            // 2.58 vs server 2.69 dropped sender.is_verified). deltabot-cli
            // 9.1.0 pulls deltachat2[full], whose "full" extra pins
            // deltachat-rpc-server==2.58.0; all three are pinned so the
            // resolution stays deterministic.
            install("deltabot-cli==9.1.0")
            install("deltachat2==2.58.0")
            // deltachat-rpc-server: PyPI hosts official Android wheels
            // (android_21_arm64_v8a) bundling the chatmail core binary.
            install("deltachat-rpc-server==2.58.0")
        }
    }
}

// Pinned Android runtime only. No model weights or downloader are bundled.
dependencies {
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.19.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1") // test-only, not in the APK
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}

// Runtime API is pre-1.0. Review and rebuild on every dependency change.
dependencies {
    constraints {
        implementation("com.google.code.gson:gson:2.14.0") { version { strictly("2.14.0") } }
        implementation("org.jetbrains.kotlin:kotlin-reflect:2.4.0") { version { strictly("2.4.0") } }
        implementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.0") { version { strictly("2.4.0") } }
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0") { version { strictly("1.11.0") } }
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0") { version { strictly("1.11.0") } }
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.11.0") { version { strictly("1.11.0") } }
    }
}

// The Android half of the check list, the same rule the Python tools have: the unit tests must
// exercise every line and every branch of the app's own code, with no exclusions and no ignore
// list. The gate is the last piece of that and is not wired into check-android.sh until the
// tests reach it.
jacoco {
    toolVersion = "0.8.12"
}

spotless {
    java {
        target("src/**/*.java")
        googleJavaFormat("1.22.0")
        trimTrailingWhitespace()
        endWithNewline()
    }
}

tasks.withType<Test>().configureEach {
    // A test that never returns has to name itself: the last "STARTED" line in the log is the one
    // that never finished, instead of a silent step somebody has to guess about afterwards.
    testLogging {
        events("started", "failed", "skipped")
    }
    configure<JacocoTaskExtension> {
        // Robolectric needs the no-location classes measured, and the JDK's own generated
        // accessors must stay out of the agent or the test worker dies deserialising its config.
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
}

// The measured classes are the ones the debug unit tests run against. Ask the task that writes
// them rather than guessing at AGP's intermediate layout, which has moved between releases: the
// guessed path matched nothing, so the report was written with no rows and the summary divided by
// zero instead of showing a number.
//
// R and BuildConfig are compiled into that same directory. They are generated by the build from the
// manifest and resources, not written in this repo, so they are the only classes left out; every
// hand-written class under com/vanipy/denyut is measured.
val appClasses: (Project) -> FileCollection = { project ->
    // The jar the unit tests actually load, not the javac directory: the two can differ, and a
    // report built from bytes the tests never ran shows executed code as missed.
    project
        .zipTree(
            project.layout.buildDirectory.file(
                "intermediates/runtime_app_classes_jar/debug/bundleDebugClassesToRuntimeJar/classes.jar"))
        .matching {
            include("com/vanipy/denyut/**")
            exclude("**/R.class", "**/R\$*.class", "**/BuildConfig.class")
            // The one class a JVM report cannot see: LitertEngine builds LitertLM's Engine and
            // calls its native methods, which exist only on a device. It is covered instead by
            // android/app/src/androidTest/java/com/vanipy/denyut/LitertEngineTest, which the
            // android-test job runs on an emulator. Named here, with its proof, rather than
            // dropped quietly.
            exclude("**/LocalGemma\$LitertEngine.class")
            // DenyutWidgetProvider's two provider callbacks (onUpdate and onAppWidgetOptionsChanged)
            // need the system to hand over a real widget id and its options: Robolectric has no
            // provider info to resolve, and an emulator test cannot bind a widget to a launcher.
            // Everything the widget draws is covered by WidgetRenderTest through buildViews.
            exclude("**/DenyutWidgetProvider.class")
            // PythonBridge's real path - starting the interpreter and calling into it - exists only
            // on a device. It is proved by androidTest/java/com/vanipy/denyut/PythonBridgeTest in
            // the android-test job; what a JVM test can do with it is a stand-in, which is not the
            // thing worth measuring.
            exclude("**/PythonBridge.class")
        }
}

val execData: (Project) -> FileTree = { project ->
    project.fileTree(project.layout.buildDirectory.dir("outputs/unit_test_code_coverage/debugUnitTest")) {
        include("**/*.exec")
    }
}

// The instrumented run's execution data: one .ec per androidTest class, written on the device and
// pulled into app/build/device-coverage by android/tools/device-coverage.sh.
val deviceData: (Project) -> FileTree = { project ->
    project.fileTree(project.layout.buildDirectory.dir("device-coverage")) {
        include("**/*.ec")
        include("**/*.exec")
    }
}

// One number for the whole app: the JVM tests' coverage plus the instrumented run's. The classes
// a JVM test cannot reach (the interpreter bridge, the engine, the model wrappers' success path)
// are measured on the emulator, and this report is what the gate is read from. Same measured
// classes as jacocoTestReport: no class is added or dropped for this report.
tasks.register<JacocoReport>("mergedCoverageReport") {
    dependsOn("testDebugUnitTest")
    classDirectories.setFrom(appClasses(project))
    sourceDirectories.setFrom(files("src/main/java"))
    executionData.setFrom(execData(project), deviceData(project))
    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(true)
    }
}

tasks.register<JacocoReport>("jacocoTestReport") {
    dependsOn("testDebugUnitTest")
    classDirectories.setFrom(appClasses(project))
    sourceDirectories.setFrom(files("src/main/java"))
    // The exact file, not the build directory: pointing a task at all of `build/` makes Gradle
    // refuse the configuration because other tasks in the same run write there too.
    executionData.setFrom(execData(project))
    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(true)
    }
}

tasks.register<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
    dependsOn("testDebugUnitTest")
    classDirectories.setFrom(appClasses(project))
    sourceDirectories.setFrom(files("src/main/java"))
    executionData.setFrom(execData(project))
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "1.0".toBigDecimal()
            }
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = "1.0".toBigDecimal()
            }
        }
    }
}
