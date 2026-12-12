plugins {
    id("mihon.library")
    id("mihon.library.compose")
    kotlin("android")
    alias(libs.plugins.valkyrie)
}

android {
    namespace = "mihon.icons.simpleicons"
}

valkyrie {
    packageName = "mihon.icons.simpleicons"
    generateAtSync = true

    imageVector {
        suppressUnusedReceiverWarning = true
    }

    iconPack {
        name = "SimpleIcons"
        targetSourceSet = "main"
    }
}

dependencies {
    api(compose.ui)
}
