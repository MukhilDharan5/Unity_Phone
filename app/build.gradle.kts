import java.time.Duration
plugins { id("com.android.application"); id("org.jetbrains.kotlin.plugin.compose") }
android {
    namespace = "org.unityconnect.phone"
    compileSdk = 37
    defaultConfig {
        applicationId = "org.unityconnect.phone"
        minSdk = 31
        targetSdk = 37
        versionCode = 6
        versionName = "1.2.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildTypes { release { isMinifyEnabled = false } }
    // Reuse a development identity across machines without copying a private key into source.
    System.getenv("UNITY_PHONE_DEBUG_KEYSTORE")?.let { path ->
        signingConfigs.getByName("debug") {
            storeFile = file(path)
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}
tasks.register("dependencyInventory") {
    doLast {
        val components = configurations.getByName("debugRuntimeClasspath").incoming.resolutionResult.allComponents
        val output = rootProject.file("docs/runtime-dependencies.txt")
        output.parentFile.mkdirs()
        output.writeText(components.mapNotNull { it.moduleVersion?.toString() }.distinct().sorted().joinToString("\n",postfix="\n"))
        println("Wrote ${output.absolutePath}")
    }
}
dependencies {
    implementation(project(":ipc"))
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}
tasks.withType<Test>().configureEach {
    timeout.set(Duration.ofMinutes(6))
    systemProperty("unity.phone.screenshots",rootProject.file("docs/screenshots").absolutePath)
}
