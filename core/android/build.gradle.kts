plugins { id("agro.kotlin.android.tests") }

kotlin {
    sourceSets {
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.junit)
            implementation(libs.robolectric)
        }
    }
}
