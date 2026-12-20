import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// Optional cloud.properties (dropboxAppKey, onedriveClientId): OAuth client ids for Dropbox and OneDrive.
val cloudProps = Properties().apply {
    val f = rootProject.file("cloud.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun cloudId(key: String) = cloudProps.getProperty(key, "").trim().replace("\"", "")

android {
    namespace = "com.trydent.files"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.trydent.files"
        minSdk = 26
        targetSdk = 36
        // A test build can pose as another version: -PtfVersionCode=3 -PtfVersionName=1.0.1
        versionCode = (project.findProperty("tfVersionCode") as String?)?.toInt() ?: 10
        versionName = (project.findProperty("tfVersionName") as String?) ?: "1.5.1"
        buildConfigField("String", "DROPBOX_APP_KEY", "\"${cloudId("dropboxAppKey")}\"")
        buildConfigField("String", "ONEDRIVE_CLIENT_ID", "\"${cloudId("onedriveClientId")}\"")
    }

    signingConfigs {
        // One key for debug and release, so a Google OAuth client registered
        // for this package + SHA-1 works with every build.
        if (keystoreProps.isNotEmpty()) {
            create("trydent") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            signingConfigs.findByName("trydent")?.let { signingConfig = it }
            // -PtfMinify: shrink a debug build with the release R8 rules, to test them with the debug hooks on.
            if (project.hasProperty("tfMinify")) {
                isMinifyEnabled = true
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("trydent")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf(
            "META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            // smbj, sshj and BouncyCastle each ship their own copies of these.
            "META-INF/versions/**/OSGI-INF/MANIFEST.MF", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*",
            "META-INF/INDEX.LIST", "META-INF/BCKEY.*",
        )
    }
}

dependencies {
    // libxposed API 102 for the optional System UI hook (xposed/ClipboardHook); LSPosed provides it at runtime.
    compileOnly(files("libs/libxposed-api-102.jar"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.navsuite)
    implementation(libs.compose.material3.adaptive)
    implementation(libs.compose.icons.extended)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.viewmodel.navigation3)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    implementation(libs.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.coil.gif)
    implementation(libs.telephoto.zoomable.image.coil3)
    implementation(libs.telephoto.flick)
    implementation(libs.markdown.renderer.m3)
    // Audio player: ExoPlayer in a MediaSessionService (notification, lock screen, headset buttons).
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui.compose)
    implementation(libs.libsu.core)
    implementation(libs.libsu.service)
    implementation(libs.libsu.nio)
    implementation(libs.play.services.auth)
    implementation(libs.kotlinx.coroutines.play.services)
    // Network shares: SMB (smbj + share listing), SFTP (sshj), the full BouncyCastle sshj needs.
    implementation(libs.smbj)
    implementation(libs.smbj.dcerpc)
    implementation(libs.sshj)
    implementation(libs.bouncycastle.prov)
    implementation(libs.bouncycastle.pkix)
    implementation(libs.slf4j.nop)
    // WebDAV (OkHttp) and FTP/FTPS (commons-net).
    implementation(libs.okhttp)
    implementation(libs.commons.net)
    // Module zip cleanup: reading XZ-packed module.prop entries.
    implementation(libs.xz)
    debugImplementation(libs.compose.ui.tooling)
}
