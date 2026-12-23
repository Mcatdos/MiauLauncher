import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val homeSdk = (findProperty("miau.homeSdk") as String?).toBoolean()
val homeSdkVersion = (findProperty("miau.homeSdkVersion") as String?) ?: "17.1.0"
val buildRust = (findProperty("miau.buildRust") as String?)?.toBoolean() ?: true

android {
    testOptions { unitTests.isIncludeAndroidResources = true }
    namespace = "dev.obed.miaulauncher"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.obed.miaulauncher"
        minSdk = 29          // Android 10+ (requisito de Google Home APIs)
        targetSdk = 35
        versionCode = 9
        versionName = "0.6.1"
        ndk { abiFilters += listOf("arm64-v8a") } // Galaxy A06 5G = arm64
    }

    // Clave fija del proyecto: todas las versiones se firman igual y se instalan encima de la anterior.
    // (Es una clave para uso personal; no la uses para publicar en tiendas.)
    signingConfigs {
        create("miau") {
            storeFile = file("miaulauncher.keystore")
            storePassword = "miaulauncher"
            keyAlias = "miaulauncher"
            keyPassword = "miaulauncher"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("miau") }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("miau")
        }
    }

    sourceSets["main"].java.srcDir(if (homeSdk) "src/homeSdk/java" else "src/homeStub/java")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { jniLibs { useLegacyPackaging = false } }
    buildFeatures { buildConfig = true }
    defaultConfig { buildConfigField("boolean", "HOME_SDK", homeSdk.toString()) }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.dynamicanimation:dynamicanimation:1.1.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    if (homeSdk) {
        implementation("com.google.android.gms:play-services-home:$homeSdkVersion")
        implementation("com.google.android.gms:play-services-home-types:$homeSdkVersion")
    }
}

// ---- Núcleo Rust -> src/main/jniLibs/arm64-v8a/libmiau_core.so ----
val cargoBuild by tasks.registering(Exec::class) {
    group = "rust"
    description = "Compila miau_core con cargo-ndk"
    workingDir = rootProject.file("../core")
    commandLine("cargo", "ndk", "-t", "arm64-v8a", "--platform", "29",
        "-o", project.file("src/main/jniLibs").absolutePath, "build", "--release")
}
if (buildRust) {
    tasks.named("preBuild") { dependsOn(cargoBuild) }
}
