plugins {
    id("mihon.library")
    id("mihon.library.compose")
}

android {
    namespace = "mihon.icons.simpleicons"
}

dependencies {
    api(compose.ui)
}
