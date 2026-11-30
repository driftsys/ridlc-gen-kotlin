plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
    `java-test-fixtures`
}

description = "The RIDL catalog and deployment descriptors for Kotlin: verifiers and read-only values."

// The mirror of `crates/ridl-descriptor`'s reading half. It depends on
// nothing but the Kotlin standard library (docs/design.md §6).
kotlin {
    explicitApi()
}

// The descriptor writer is shared by tests, not published with the reader.
components.named<AdhocComponentWithVariants>("java") {
    withVariantsFromConfiguration(configurations["testFixturesApiElements"]) { skip() }
    withVariantsFromConfiguration(configurations["testFixturesRuntimeElements"]) { skip() }
}

dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
