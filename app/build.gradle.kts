/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

// 彤管（本 fork 修改，非上游原样）
// 已修改：2026-12-11
// 上游：https://github.com/osfans/trime （GPL-3.0-or-later）
// 本 fork：https://github.com/peng05526-stack/tongguan
// 修改：applicationId 改 com.tongguan.trime、加 YUSHU_* 构建常量、客户端口令改从 local.properties 读
// 修改内容见仓库根目录 MODIFICATIONS.md

plugins {
    id("com.osfans.trime.app-convention")
    id("com.osfans.trime.native-app-convention")
    id("com.osfans.trime.data-checksums")
    id("com.osfans.trime.native-cache-hash")
    id("com.osfans.trime.opencc-data")
    alias(libs.plugins.aboutlibraries)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.ksp)
}

// 客户端口令：优先读 local.properties 的 yushu.token，其次读环境变量 YUSHU_TOKEN。
// 两者都没有就留空（App 照常编译，只是不连中央站）。公开仓库里不放口令。
val yushuToken: String =
    run {
        val f = rootProject.file("local.properties")
        val fromProps =
            if (f.exists()) {
                f.readLines()
                    .firstOrNull { it.trimStart().startsWith("yushu.token") }
                    ?.substringAfter('=')
                    ?.trim()
            } else {
                null
            }
        if (fromProps.isNullOrEmpty()) System.getenv("YUSHU_TOKEN") ?: "" else fromProps
    }

// 彤管自己的发布版本号：构建时用 -PtongguanTag=v20261211l 传入，
// 也可以写进 local.properties 的 tongguan.tag。都不给就空（更新检查会退回 versionName）。
val tongguanTag: String =
    run {
        val fromProp = (project.findProperty("tongguanTag") as String?)?.trim()
        if (!fromProp.isNullOrEmpty()) {
            fromProp
        } else {
            val f = rootProject.file("local.properties")
            val fromFile =
                if (f.exists()) {
                    f.readLines()
                        .firstOrNull { it.trimStart().startsWith("tongguan.tag") }
                        ?.substringAfter('=')
                        ?.trim()
                } else {
                    null
                }
            fromFile ?: System.getenv("TONGUAN_TAG") ?: ""
        }
    }

android {
    namespace = "com.osfans.trime"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.tongguan.trime"
        minSdk = 26
        targetSdk = 37
        versionCode = 20270101
        versionName = "3.3.14"

        multiDexEnabled = true
        buildConfigField("String", "BUILDER", "\"${project.builder}\"")
        buildConfigField("long", "BUILD_TIMESTAMP", project.buildTimestamp)
        buildConfigField("String", "YUSHU_HUB", "\"http://101.37.189.41:57896\"")
        // 客户端口令不写进源码：从 local.properties 读（该文件已被 .gitignore 排除）。
        // 没配时留空 —— App 照常编译，只是不连中央站（词表用包里自带那份）。
        buildConfigField("String", "YUSHU_TOKEN", "\"${yushuToken}\"")
        // 彤管的发布版本号（日期式，如 v20261211l）。
        // 不能用 versionName 判更新：那是上游同文的 3.3.14，一直不变，
        // 结果 isNewer("20261211l","3.3.14") 永远为 false（芃羽 2026-12-11 发现）。
        buildConfigField("String", "TONGUAN_TAG", "\"${tongguanTag}\"")
        buildConfigField("String", "MINIMAX_ASR_KEY", "\"\"")  // 不再内置，由用户在「云端语音模型」页自填
    buildConfigField("String", "BUILD_COMMIT_HASH", "\"${project.buildCommitHash}\"")
        buildConfigField("String", "BUILD_GIT_REPO", "\"${project.buildGitRepo}\"")
        buildConfigField("String", "BUILD_VERSION_NAME", "\"${project.buildVersionName}\"")
    }

    base {
        // https://www.norio.be/blog/archivesBaseName-removed-from-gradle9.html
        archivesName = "${android.defaultConfig.applicationId}-$buildVersionName"
    }

    buildFeatures {
        buildConfig = true
        aidl = true
        viewBinding = true
        resValues = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig =
                project.signKeyFile?.let {
                    signingConfigs.create("release") {
                        storeFile = it
                        storePassword = project.signKeyStorePwd
                        keyAlias = project.signKeyAlias
                        keyPassword = project.signKeyPwd
                    }
                }

            resValue("string", "trime_app_name", "@string/app_name_release")
        }
        debug {
            applicationIdSuffix = ".debug"

            resValue("string", "trime_app_name", "@string/app_name_debug")
        }
        all {
            // remove META-INF/version-control-info.textproto
            @Suppress("UnstableApiUsage")
            vcsInfo.include = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes +=
                setOf(
                    "/META-INF/*.version",
                    "/META-INF/*.kotlin_module", // cannot be excluded actually
                    "/META-INF/androidx/**",
                    "/DebugProbesKt.bin",
                    "/kotlin-tooling-metadata.json",
                )
        }
        // 语枢：sherpa 的模型必须原样存储（mmap 读取），不能被压缩
        jniLibs {
            useLegacyPackaging = true
        }
    }

    androidResources {
        noCompress += listOf("onnx", "txt")
    }
}

aboutLibraries {
    collect {
        configPath.set(file("licenses").takeIf { it.exists() })
        fetchRemoteLicense.set(false)
        fetchRemoteFunding.set(false)
        includePlatform.set(false)
    }
    export {
        excludeFields.set(
            setOf("generated", "developers", "organization", "scm", "funding", "content"),
        )
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    ksp(project(":codegen"))
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.autofill)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core)
    implementation(libs.androidx.navigation.fragment)
    implementation(libs.androidx.navigation.ui)
    implementation(libs.androidx.paging.runtime.ktx)
    implementation(libs.androidx.preference)
    implementation(libs.androidx.recyclerview)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.paging)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.flexbox)
    implementation(libs.bravh)
    implementation(libs.timber)
    implementation(libs.xxpermissions)
    implementation(libs.kodein.di)
    implementation(libs.kaml)
    implementation(libs.storageaccess)
    implementation(libs.splitties.bitflags)
    implementation(libs.splitties.systemservices)
    implementation(libs.splitties.views.dsl)
    implementation(libs.splitties.views.dsl.constraintlayout)
    implementation(libs.splitties.views.dsl.coordinatorlayout)
    implementation(libs.splitties.views.dsl.recyclerview)
    implementation(libs.splitties.views.recyclerview)
    implementation(libs.aboutlibraries.core)
    implementation(libs.iconics.core)
    implementation(libs.community.material.typeface) {
        artifact { type = "aar" }
    }

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    androidTestImplementation(libs.junit)
}

configurations {
    all {
        // remove Baseline Profile Installer or whatever it is...
        exclude(group = "androidx.profileinstaller", module = "profileinstaller")
    }
}
