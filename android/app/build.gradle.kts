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
    from(packages.resolve("lucide-react/LICENSE")) { rename { "lucide-LICENSE" } }
    into(layout.buildDirectory.dir("generated/terminalAssets"))
    doFirst { require(packages.resolve("@xterm/xterm/lib/xterm.js").isFile) { "Run npm ci in frontend first" } }
}
val designOutput = layout.buildDirectory.dir("generated/desktopDesign")
val desktopDesign = tasks.register<Exec>("prepareDesktopDesign") {
    val frontend = rootProject.file("../frontend")
    workingDir(frontend)
    inputs.files(frontend.resolve("scripts/android-design.cjs"),frontend.resolve("package-lock.json"),frontend.resolve("src/assets/images/logo-universal.png"))
    outputs.dir(designOutput)
    commandLine("node","scripts/android-design.cjs",designOutput.get().asFile.absolutePath)
}
android {
    namespace = "io.github.sownix21.nodex"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.sownix21.nodex"
        minSdk = 26
        targetSdk = 36
        val palette = rootProject.file("../frontend/src/workspace-theme.css").readText()
        Regex("""--nodex-([a-z-]+): #([a-f0-9]{6});""").findAll(palette).forEach { color ->
            buildConfigField("int",color.groupValues[1].uppercase().replace('-','_'),"0xff" + color.groupValues[2])
        }
        versionCode = 600
        versionName = "0.6.0"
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
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging.resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF","META-INF/INDEX.LIST")
    sourceSets["main"].res.srcDir(designOutput)
    sourceSets["main"].assets.srcDir(terminalAssets.map { it.destinationDir })
}
tasks.named("preBuild").configure { dependsOn(terminalAssets,desktopDesign) }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("com.github.mwiede:jsch:2.28.8")
    implementation("org.bouncycastle:bcprov-jdk18on:1.85.2")
}
