plugins {
    id("com.android.application")
}

fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "org.relay.extensions.tidal"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.relay.extensions.tidal"
        minSdk = 23
        targetSdk = 36
        versionCode = providers.gradleProperty("relayVersionCode").map(String::toInt).orElse(1).get()
        versionName = providers.gradleProperty("relayVersion").orElse("0.1.0").get()
        buildConfigField(
            "String",
            "TIDAL_DEVICE_CLIENT_ID",
            buildConfigString(providers.environmentVariable("RELAY_TIDAL_DEVICE_CLIENT_ID").orElse("").get()),
        )
        buildConfigField(
            "String",
            "TIDAL_DEVICE_CLIENT_SECRET",
            buildConfigString(providers.environmentVariable("RELAY_TIDAL_DEVICE_CLIENT_SECRET").orElse("").get()),
        )
        buildConfigField(
            "String",
            "TIDAL_REFRESH_CLIENT_ID",
            buildConfigString(
                providers.environmentVariable("RELAY_TIDAL_REFRESH_CLIENT_ID").orElse("").get()
                    .ifBlank { providers.environmentVariable("RELAY_TIDAL_DEVICE_CLIENT_ID").orElse("").get() },
            ),
        )
        buildConfigField(
            "String",
            "TIDAL_REFRESH_CLIENT_SECRET",
            buildConfigString(
                providers.environmentVariable("RELAY_TIDAL_REFRESH_CLIENT_SECRET").orElse("").get()
                    .ifBlank { providers.environmentVariable("RELAY_TIDAL_DEVICE_CLIENT_SECRET").orElse("").get() },
            ),
        )
    }

    buildFeatures {
        buildConfig = true
    }

    val relayKeystore = providers.gradleProperty("relayKeystoreFile")
    val relayStorePassword = providers.gradleProperty("relayKeystorePassword")
    val relayKeyAlias = providers.gradleProperty("relayKeyAlias")
    val relayKeyPassword = providers.gradleProperty("relayKeyPassword")
    if (relayKeystore.isPresent && relayStorePassword.isPresent && relayKeyAlias.isPresent && relayKeyPassword.isPresent) {
        signingConfigs.create("relayRelease") {
            storeFile = file(relayKeystore.get())
            storePassword = relayStorePassword.get()
            keyAlias = relayKeyAlias.get()
            keyPassword = relayKeyPassword.get()
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("relayRelease")
    }

    sourceSets.getByName("test").java.directories.add(rootProject.file("source-contract-tests").path)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    val relaySourceApi = project.dependencyFactory.createProjectDependency(":relay-source-api")
    // Relay parent-loads the API: the extension must not package a duplicate copy.
    compileOnly(relaySourceApi)
    testImplementation(relaySourceApi)
    testImplementation("junit:junit:4.13.2")
    // android.jar's org.json methods throw "not mocked" in host-side tests.
    testImplementation("org.json:json:20240303")
}
