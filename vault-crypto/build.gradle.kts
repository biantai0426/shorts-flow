plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.bouncycastle.bcprov)
    testImplementation(libs.junit)
}
