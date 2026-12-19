plugins {
    id("mihon.library")
    id("mihon.library.compose")
}

android {
    namespace = "mihon.icons.custommaterialsymbols"
}

dependencies {
    api(compose.ui)
}
