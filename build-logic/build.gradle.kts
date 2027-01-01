plugins {
    `kotlin-dsl`
}

group = "dev.komrd.buildlogic"

dependencies {
    implementation(libs.android.gradle.plugin)
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.kotlin.compose.gradle.plugin)
    implementation(libs.hilt.gradle.plugin)
    // GradleのKotlin DSLより新しいKotlinで作られているため、コンパイル時には参照できない。
    runtimeOnly(libs.roborazzi.gradle.plugin)
}
