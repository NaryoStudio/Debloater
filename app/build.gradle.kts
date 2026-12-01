plugins {
    id("com.android.application")
}

android {
    namespace = "com.naryo.debloater"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.naryo.debloater"
        minSdk = 26
        targetSdk = 36
        versionCode = 26
        versionName = "0.9.3-preview.3"
    }

    buildFeatures {
        aidl = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
