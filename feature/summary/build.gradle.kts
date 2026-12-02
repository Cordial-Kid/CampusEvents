plugins { alias(libs.plugins.android.library) }
extra["integrationReady"] = true
android {
    namespace = "com.example.campusevents.summary"
    compileSdk { version = release(37) }
    defaultConfig { minSdk = 24; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    resourcePrefix = "summary_"
    compileOptions { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
}
dependencies {
    implementation(project(":core:contracts"))
    implementation(project(":core:platform"))
    implementation(libs.appcompat)
    implementation(libs.fragment)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.livedata)
    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
}
