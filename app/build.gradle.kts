plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.example.arkmobile"
    compileSdk {
        version = release(37)
    }

    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.example.arkmobile"
        minSdk = 26
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 1
        versionName = "1.0"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                // libzim needs the shared C++ runtime. ark_rename stays plain C.
                arguments += "-DANDROID_STL=c++_shared"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    val survivalDiagnostics = providers.gradleProperty("ark.survivalDiagnostics").orNull == "true"

    buildTypes {
        debug {
            // Present in debug, still off until the settings switch is on.
            buildConfigField("boolean", "SURVIVAL_DIAGNOSTICS", "true")
        }
        release {
            // Omitted unless this build is assembled with -Park.survivalDiagnostics=true.
            buildConfigField("boolean", "SURVIVAL_DIAGNOSTICS", survivalDiagnostics.toString())
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

// Placeholder cards live in src/debug/assets. A release build fails if one
// is copied into the assets that ship to users. The action closes over File
// paths only, so the configuration cache does not keep the build script.
val checkNoPlaceholderCards = tasks.register("checkNoPlaceholderCards") {
    val roots = listOf("src/main/assets", "src/release/assets").map { relative ->
        layout.projectDirectory.dir(relative).asFile
    }
    inputs.files(roots).optional().withPathSensitivity(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    doLast {
        val marker = Regex(""""placeholder"\s*:\s*true""")
        val offenders = mutableListOf<String>()
        for (root in roots) {
            if (!root.isDirectory) continue
            root.walkTopDown().filter { it.isFile }.forEach { candidate ->
                if (marker.containsMatchIn(candidate.readText())) {
                    offenders.add(candidate.path)
                }
            }
        }
        if (offenders.isNotEmpty()) {
            throw org.gradle.api.GradleException(
                "Release cannot ship placeholder cards:\n" + offenders.joinToString("\n"),
            )
        }
    }
}

tasks.configureEach {
    if (name == "mergeReleaseAssets" || name == "assembleRelease" || name == "lintVitalRelease") {
        dependsOn(checkNoPlaceholderCards)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.litertlm.android)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.mlkit.image.labeling)
    implementation(libs.onnxruntime.android)
    implementation(platform(libs.meshtastic.sdk.bom))
    implementation(libs.meshtastic.sdk.core)
    implementation(libs.meshtastic.sdk.transport.ble)
    implementation(libs.kable.core)
    implementation(libs.pdfbox.android)
    // FTS5 for packs and the library index. Other databases stay on the platform SQLite.
    implementation(libs.sqlite.android)
    implementation(libs.maplibre.android)
    implementation(libs.meshtastic.sdk.storage)
    // Locker feature
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.timber)
    implementation(libs.androidx.exifinterface)
    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
