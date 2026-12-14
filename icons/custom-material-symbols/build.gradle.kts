plugins {
    id("mihon.library")
    id("mihon.library.compose")
    kotlin("android")
}

android {
    namespace = "mihon.icons.custommaterialsymbols"
}

dependencies {
    api(compose.ui)
}
