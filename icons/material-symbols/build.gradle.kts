plugins {
    id("mihon.library")
    id("mihon.library.compose")
}

android {
    namespace = "mihon.icons.materialsymbols"
}

dependencies {
    api(compose.ui)
}
