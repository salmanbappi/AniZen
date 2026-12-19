// ANZ -->
plugins {
    id("mihon.library")
    kotlin("android")
    kotlin("plugin.serialization")
}

android {
    namespace = "anizen.core.downloader"
}

dependencies {
    implementation(projects.core.common)
    implementation(libs.injekt)
    implementation(libs.unifile)
    implementation(aniyomilibs.ffmpeg.kit)

    testImplementation(libs.bundles.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}
// ANZ <--
