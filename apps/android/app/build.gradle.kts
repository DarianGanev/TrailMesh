plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

// Git runs the shared shell script on Windows as well as macOS and Linux.
val (appVersion, buildNumber) = providers.exec {
    commandLine("git", "-c", "alias.trailmesh-version=!sh apps/version.sh", "trailmesh-version")
}.standardOutput.asText.get().trim().split(" ")

android {
    namespace = "org.trailmesh.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.trailmesh.app"
        minSdk = 26
        targetSdk = 36
        versionCode = buildNumber.toInt()
        versionName = appVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    sourceSets {
        getByName("main").assets.srcDir("../../shared")
        getByName("test").resources.srcDirs("../../../protocol", "schemas")
        getByName("test").java.srcDir("src/sharedTest/java")
        getByName("androidTest").assets.srcDirs("../../../protocol", "schemas")
        getByName("androidTest").java.srcDir("src/sharedTest/java")
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

// Resolve the API 28 runtime once through Gradle, including on fresh CI runners.
val robolectricSdk by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
val prepareRobolectricSdk by tasks.registering(Sync::class) {
    from(robolectricSdk)
    into(layout.buildDirectory.dir("robolectric-sdk"))
}
tasks.withType<Test>().configureEach {
    dependsOn(prepareRobolectricSdk)
    systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric-sdk").get().asFile.absolutePath)
}

dependencies {
    robolectricSdk("org.robolectric:android-all-instrumented:9-robolectric-4913185-2-i7")
    implementation("org.maplibre.gl:android-sdk-opengl:13.5.4")
    implementation("io.github.rallista:valhalla-mobile:0.6.6")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.code.gson:gson:2.13.2")
    implementation("com.google.android.gms:play-services-nearby:19.5.1")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    implementation("com.google.crypto.tink:tink-android:1.24.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    ksp("androidx.room:room-compiler:2.8.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.room:room-testing:2.8.5")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("com.squareup.okhttp3:okhttp:4.12.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.room:room-testing:2.8.5")
}
