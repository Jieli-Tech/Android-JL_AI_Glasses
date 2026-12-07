import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.protobuf)
    id("kotlin-parcelize")
    id("com.android.legacy-kapt")
    alias(libs.plugins.ksp)
}


android {
    namespace = "com.jieli.ai.glasses"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.jieli.ai.glasses"
        minSdk = 24
        targetSdk = 37
        versionCode = 57
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        //用户服务 和 隐私政策链接
        resValue("string", "user_agreement_url", "https://cam.jieliapp.com/app/app.user.service.protocol.html")
        resValue("string", "app_privacy_policy_url", "https://cam.jieliapp.com/app/jieli_ai_glasses_app_privacy_policy.html")

        // 第三方凭据不写入源码：从 local.properties 注入，缺失时为空串。
        // 外发工程默认不带 local.properties，因此外发源码与默认构建产物中均不含真实凭据。
        buildConfigField("String", "PGYER_API_KEY", "\"${getProps("pgyer.api.key")}\"")
        buildConfigField("String", "PGYER_APP_KEY", "\"${getProps("pgyer.app.key")}\"")
        buildConfigField("String", "APP_UUID", "\"${getProps("app.uuid")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
        resValues = true
    }
}

base {
    archivesName.set(
        getAppName(
            "JL_AI_Glasses",
            android.defaultConfig.versionName ?: "1.0.0",
            android.defaultConfig.versionCode ?: 1
        )
    )
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

fun getSystemTime(): String {
    val timeFormat = SimpleDateFormat("yyyyMMdd", Locale.ENGLISH)
    return timeFormat.format(Calendar.getInstance().time)
}

fun getAppName(prefix: String, versionName: String, versionCode: Int): String {
    if (versionName.contains("beta")) {
        return "${prefix}_V${versionName}_${versionCode}_${getSystemTime()}"
    }
    return "${prefix}_V${versionName}_${versionCode}"
}

fun getProps(propName: String): String {
    val propsFile = rootProject.file("local.properties")
    if (propsFile.exists()) {
        val props = Properties()
        props.load(FileInputStream(propsFile))
        return props.getProperty(propName, "")
    }
    return ""
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:3.25.5"
    }
    generateProtoTasks {
        all().forEach { task ->
            task.builtins {
                create("java") {
                    option("lite")
                }
            }
        }
    }
}

ksp {
    // Room 导出的建表 schema (存在 app/schemas): 写迁移时用来核对手写 ALTER TABLE 与实体声明是否一致
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(fileTree("libs") { include("*.aar", "*.jar") })

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.navigation.fragment.ktx)
    implementation(libs.androidx.navigation.ui.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)


    //RecyclerView通用适配器模板库
    implementation(libs.baserecyclerviewadapterhelper)
    //各种加载动画
    implementation(libs.library)
    //权限库
    implementation(libs.permissionsdispatcher)
    kapt(libs.permissionsdispatcher.processor)
    //图片加载库
    implementation(libs.glide)
    //仿iOS风格Switch按钮
    implementation(libs.switchbutton.library)
    // 功能引导库
    implementation(libs.taptargetview)

    //图片裁剪库
    implementation(libs.ucrop)

    //json解析库
    implementation(libs.gson)

    //protobuf解析库
    implementation(libs.protobuf.javalite)

    //网络库
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging.interceptor)
    implementation(libs.photoview)

    // Room数据库
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // 音频FFT分析库（录音可视化）
    implementation(libs.core)
    implementation(libs.jvm)

    //用于扫描二维码
    implementation(libs.opencv)
    implementation(libs.opencv.armv7a)
    implementation(libs.opencv.armv64)
    implementation(libs.opencv.x86)
    implementation(libs.opencv.x86.x4)
    implementation(libs.wechat.qrcode)
    implementation(libs.wechat.qrcode.scanning)

    //iOS风格滚轮选择器
    implementation(libs.wheelpicker)

    // 端点检测用的本地 VAD (WebRTC GMM), AAR 自带各 ABI 的 libvad_jni.so (合计 ~250KB)
    implementation(libs.webrtc.vad)

}