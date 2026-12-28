plugins {
    id("flipper.multiplatform-compose")
    id("flipper.multiplatform-dependencies")
    id("flipper.anvil")
}

commonDependencies {
    implementation(projects.components.core.di)
    implementation(projects.components.core.log)
    implementation(projects.components.core.ktx)

    implementation(projects.components.bridge.connection.pbutils)
    api(projects.components.bridge.connection.config.api)
    api(projects.components.bridge.connection.transport.common.api)
    api(projects.components.bridge.connection.feature.rpc.api)
    implementation(projects.components.bridge.connection.feature.common.api)
    implementation(projects.components.bridge.connection.feature.provider.api)
    implementation(projects.components.bridge.connection.feature.storage.api)

    implementation(libs.kotlin.coroutines)
    implementation(libs.okio)
}

jvmSharedTestDependencies {
    implementation(projects.components.core.preference)

    implementation(libs.junit)
}
