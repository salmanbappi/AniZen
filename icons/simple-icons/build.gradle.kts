plugins {
    id("mihon.library")
    id("mihon.library.compose")
    kotlin("android")
}

android {
    namespace = "mihon.icons.simpleicons"
}

dependencies {
    api(compose.ui)
}
