plugins {
    id("com.android.application")
    alias(libs.plugins.compose.compiler)
}
// AGP's built-in Kotlin version can otherwise select an unpublished 2.2.10
// mapping tool; match the Compose compiler actually used by this project.
configurations.matching { it.name == "composeMappingProducerClasspath" }.configureEach {
    resolutionStrategy.force("org.jetbrains.kotlin:compose-group-mapping:${libs.versions.kotlin.get()}")
}
val liteOnly = providers.gradleProperty("liteOnly").orNull == "true"
android {
    sourceSets["main"].kotlin.srcDir(if (liteOnly) "src/lite/java" else "src/ai/java")
    if (!liteOnly) sourceSets["main"].assets.srcDir("src/ai/assets")
    if (!liteOnly) sourceSets["main"].jniLibs.srcDir("src/ai/jniLibs")
    namespace = "org.rivu.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.rivu.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 13
        versionName = "0.6.4"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        if (!liteOnly) {
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    buildTypes {
        // A separate ID can be used for device checks without replacing an existing installation.
        debug { applicationIdSuffix = providers.gradleProperty("rivuDebugSuffix").orElse(".debug").get() }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    if (!liteOnly) packaging.jniLibs.useLegacyPackaging = true
    packaging { resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES", "META-INF/INDEX.LIST", "META-INF/services/javax.script.ScriptEngineFactory") }
}
kotlin { jvmToolchain(17) }
dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.coil.compose)
    implementation(libs.newpipe.extractor)
    implementation(libs.androidx.work.runtime)
    implementation(libs.okhttp)
    if (!liteOnly) {
        implementation(libs.onnxruntime.android)
        testImplementation(libs.onnxruntime.jvm)
    }
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.session)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

androidComponents.onVariants { variant ->
    variant.instrumentation.transformClassesWith(
        org.rivu.build.ExtractorUrlCompatibility::class.java,
        com.android.build.api.instrumentation.InstrumentationScope.ALL
    ) {}
}
