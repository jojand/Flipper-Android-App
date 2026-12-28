plugins {
    id("flipper.multiplatform-compose")
    id("flipper.multiplatform-dependencies")
    id("flipper.anvil")
}

commonDependencies {
    implementation(projects.components.subghzstream.api)
    implementation(projects.components.subghzstream.link)

    implementation(projects.components.core.di)
    implementation(projects.components.core.log)
    implementation(projects.components.core.ktx)
    implementation(projects.components.core.ui.decompose)
    implementation(projects.components.core.ui.ktx)
    implementation(projects.components.core.ui.lifecycle)
    implementation(projects.components.core.ui.theme)

    implementation(projects.components.bridge.connection.config.api)
    implementation(projects.components.bridge.connection.orchestrator.api)
    implementation(projects.components.bridge.connection.service.api)
    implementation(projects.components.bridge.connection.transport.common.api)
    implementation(projects.components.bridge.connection.feature.common.api)
    implementation(projects.components.bridge.connection.feature.provider.api)
    implementation(projects.components.bridge.connection.feature.rpc.api)
    implementation(projects.components.bridge.synchronization.api)

    implementation(libs.kotlin.coroutines)
    implementation(libs.bundles.decompose)
}

androidDependencies {
    implementation(projects.components.firstpair.connection.api)
}

jvmSharedTestDependencies {
    implementation(projects.components.core.preference)

    implementation(libs.junit)
    implementation(libs.kotlin.coroutines.test)
    implementation(libs.mockk)
}
