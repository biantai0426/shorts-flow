plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("com.shortsflow.recovery.RecoveryCliMainKt")
}

dependencies {
    implementation(project(":vault-crypto"))
}
