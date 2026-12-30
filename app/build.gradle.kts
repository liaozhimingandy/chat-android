import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.TimeZone

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

/**
 * 发布签名通过环境变量或根目录 keystore.properties 注入，密钥不进仓库：
 *   ANDROID_KEYSTORE_FILE / storeFile
 *   ANDROID_KEYSTORE_PASSWORD / storePassword
 *   ANDROID_KEY_ALIAS / keyAlias
 *   ANDROID_KEY_PASSWORD / keyPassword
 * 未注入时 release 回退到 debug 签名，方便 CI 每次产出可安装包；正式上架必须注入发布证书。
 */
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.isFile) FileInputStream(f).use { load(it) }
}
fun signingValue(propKey: String, envKey: String): String? =
    (System.getenv(envKey) ?: keystoreProps.getProperty(propKey))?.trim()?.takeIf { it.isNotEmpty() }

val releaseKeystorePath = signingValue("storeFile", "ANDROID_KEYSTORE_FILE")
val hasReleaseKeystore = releaseKeystorePath != null && rootProject.file(releaseKeystorePath).isFile

/**
 * App 显示名称按构建环境区分，运维只需要改这两个 UTF-8 文本文件后重新构建：
 * - 主包（debug / release）：app/appname/test.txt、prod.txt → 默认 快聊
 * - 同机双开测试包（coexist）：固定 快聊互通测试，用于和主包同时安装区分
 * 名称会同时用于桌面图标名、登录页标题与 BuildConfig.AIM_APP_NAME。
 */
fun appNameOf(fileName: String, fallback: String): String {
    val f = file("appname/$fileName")
    return f.takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim().orEmpty().ifBlank { fallback }
}

val aimAppNameProd = appNameOf("prod.txt", "快聊")
val aimAppNameTest = appNameOf("test.txt", "快聊")

/**
 * 构建号：yyMMddHHmm（如 2612221000），用于关于页展示与版本更新比较。
 * 默认按构建时刻（Asia/Shanghai）生成；CI 或运维可通过 AIM_BUILD_NUMBER 环境变量覆盖（必须 10 位数字）。
 */
val aimBuildNumber: String = (System.getenv("AIM_BUILD_NUMBER") ?: (findProperty("aimBuildNumber") as String?))
    ?.trim()
    ?.takeIf { it.matches(Regex("\\d{10}")) }
    ?: SimpleDateFormat("yyMMddHHmm", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("Asia/Shanghai")
    }.format(Date())
val aimBuildNumberValue: Long = aimBuildNumber.toLongOrNull() ?: 0L
val aimUpdateUrl: String = System.getenv("AIM_UPDATE_URL")?.trim()
    ?.takeIf { it.isNotBlank() }
    ?: "https://www.alsoapp.com/static/im/update.json"

android {
    namespace = "com.alsoapp.aim"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.alsoapp.aim"
        minSdk = 24
        targetSdk = 34
        versionCode = (rootProject.extra["aimVersionCode"] as Int)
        versionName = rootProject.extra["aimVersionName"] as String
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "AIM_APP_VERSION", "\"${rootProject.extra["aimVersionName"]}\"")
        buildConfigField("String", "AIM_BUILD_NUMBER", "\"$aimBuildNumber\"")
        buildConfigField("long", "AIM_BUILD_NUMBER_VALUE", "${aimBuildNumberValue}L")
        buildConfigField("String", "AIM_UPDATE_URL", "\"$aimUpdateUrl\"")
        buildConfigField("String", "AIM_DEFAULT_API", "\"https://api.aim.alsoapp.com\"")
        buildConfigField("String", "AIM_DEFAULT_WS", "\"wss://ws.aim.alsoapp.com\"")
        buildConfigField("String", "AIM_DEFAULT_BROKER", "\"https://api.aim.alsoapp.com\"")
        // 生产包默认禁止用户在端内修改服务地址；仅调试（测试）包放开。
        buildConfigField("boolean", "AIM_ALLOW_ENDPOINT_EDIT", "false")
        buildConfigField("String", "AIM_ENV_LABEL", "\"正式环境\"")
        buildConfigField("String", "AIM_APP_NAME", "\"$aimAppNameProd\"")
        // 桌面图标名 / 登录页名称（生产环境）
        resValue("string", "app_name", aimAppNameProd)
        ndk {
            // AIM AAR ships arm64-v8a / armeabi-v7a / x86_64 only; x86 WebRTC lib from LiveKit is unused.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }
    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(releaseKeystorePath!!)
                storePassword = signingValue("storePassword", "ANDROID_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "ANDROID_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "ANDROID_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        debug {
            isMinifyEnabled = false
            // 主包（含本地 debug 构建）按正式版处理：固定官方地址，不暴露开发服务器配置。
            buildConfigField("String", "AIM_DEFAULT_API", "\"https://api.aim.alsoapp.com\"")
            buildConfigField("String", "AIM_DEFAULT_WS", "\"wss://ws.aim.alsoapp.com\"")
            buildConfigField("String", "AIM_DEFAULT_BROKER", "\"https://api.aim.alsoapp.com\"")
            buildConfigField("boolean", "AIM_ALLOW_ENDPOINT_EDIT", "false")
            buildConfigField("String", "AIM_ENV_LABEL", "\"正式环境\"")
            buildConfigField("String", "AIM_APP_NAME", "\"$aimAppNameTest\"")
            // 主包统一显示 快聊，不再带「测试版」字样
            resValue("string", "app_name", aimAppNameTest)
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                logger.warn("未注入发布证书（ANDROID_KEYSTORE_FILE / keystore.properties），release 暂用 debug 签名；仅用于内测，正式发布请配置证书。")
                signingConfigs.getByName("debug")
            }
        }
        /**
         * 同机双开测试包：与正式测试包使用不同 applicationId（com.alsoapp.aim.test），
         * 拥有独立 UID、私有数据目录、登录态与本地数据库，可同时安装并登录两个账号验证互通。
         * 注意：Android applicationId 每一段只允许字母、数字、下划线，不能使用连字符 `-`，
         * 因此这里不能用 com.alsoapp.aim-test。
         */
        create("coexist") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".test"
            matchingFallbacks += listOf("debug")
            resValue("string", "app_name", "快聊互通测试")
            buildConfigField("String", "AIM_APP_NAME", "\"快聊互通测试\"")
            // 仅同机双开测试包保留开发联调入口与测试环境标识。
            buildConfigField("boolean", "AIM_ALLOW_ENDPOINT_EDIT", "true")
            buildConfigField("String", "AIM_ENV_LABEL", "\"测试环境\"")
        }
    }
    sourceSets {
        getByName("coexist") {
            java.srcDir("src/debug/java")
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
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        jniLibs { useLegacyPackaging = false }
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(project(":core:design"))
    implementation(project(":core:storage"))
    implementation(project(":core:aim-sdk"))
    implementation(project(":core:rtc"))
    implementation(project(":core:notification"))
    implementation(project(":core:navigation"))
    implementation(project(":feature:browser"))
    implementation(project(":feature:auth"))
    implementation(project(":feature:conversations"))
    implementation(project(":feature:chat"))
    implementation(project(":feature:contacts"))
    implementation(project(":feature:calls"))
    implementation(project(":feature:search"))
    implementation(project(":feature:profile"))
    implementation(project(":feature:discovery"))
    implementation(project(":feature:official"))
    implementation(project(":feature:qr"))
    implementation(project(":feature:sticker"))

    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.3")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("io.coil-kt:coil-compose:2.7.0")
    // 动态表情（GIF / 动态 WebP）解码，否则只会显示第一帧
    implementation("io.coil-kt:coil-gif:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.google.dagger:hilt-android:2.56.2")
    ksp("com.google.dagger:hilt-compiler:2.56.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("io.mockk:mockk:1.13.12")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.06.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

