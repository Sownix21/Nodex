plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
val terminalAssets = tasks.register<Sync>("prepareTerminalAssets") {
    val packages = rootProject.file("../frontend/node_modules")
    from(packages.resolve("@xterm/xterm/lib/xterm.js"))
    from(packages.resolve("@xterm/xterm/css/xterm.css"))
    from(packages.resolve("@xterm/addon-fit/lib/addon-fit.js"))
    from(packages.resolve("@xterm/xterm/LICENSE")) { rename { "xterm-LICENSE" } }
    into(layout.buildDirectory.dir("generated/terminalAssets"))
    doFirst { require(packages.resolve("@xterm/xterm/lib/xterm.js").isFile) { "Run npm ci in frontend first" } }
}
android {
    namespace = "io.github.sownix21.nodex"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.sownix21.nodex"
        minSdk = 26
        targetSdk = 36
        versionCode = 501
        versionName = "0.5.1"
    }
    signingConfigs {
        System.getenv("NODEX_KEYSTORE")?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = System.getenv("NODEX_KEY_PASSWORD")
                keyAlias = "nodex"
                keyPassword = storePassword
            }
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging.resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF","META-INF/INDEX.LIST")
    sourceSets["main"].assets.srcDir(terminalAssets.map { it.destinationDir })
}
tasks.named("preBuild").configure { dependsOn(terminalAssets) }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("com.github.mwiede:jsch:2.28.8")
    implementation("org.bouncycastle:bcprov-jdk18on:1.85.2")
}
