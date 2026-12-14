plugins {
    id("mihon.library")
    id("mihon.library.compose")
    kotlin("android")
}

android {
    namespace = "mihon.icons.materialsymbols"
}

dependencies {
    api(compose.ui)
}
