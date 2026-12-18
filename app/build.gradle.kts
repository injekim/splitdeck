plugins { id("com.android.application") }

android {
    namespace = "app.splitdeck"
    compileSdk = 37
    defaultConfig {
        applicationId = "app.splitdeck"
        minSdk = 33
        targetSdk = 37
        versionCode = 14
        versionName = "0.14"
        testInstrumentationRunner = "app.splitdeck.Harness"
    }
    // shortcut: signed with this Mac's debug key, use a real key before sharing the app with anyone.
    buildTypes { release { signingConfig = signingConfigs["debug"] } }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
