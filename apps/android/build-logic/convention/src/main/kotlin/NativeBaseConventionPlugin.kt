/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
import com.android.build.api.dsl.CommonExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.Delete
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.register

open class NativeBaseConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.extensions.configure<CommonExtension> {
            ndkVersion = target.ndkVersion
            defaultConfig.apply {
                @Suppress("UnstableApiUsage")
                externalNativeBuild {
                    cmake {
                        arguments(
                            "-DANDROID_STL=c++_static",
                            // 客户端 debug / 引擎 release（docs/设计-配置规范-v2.md §五）：
                            // AGP 给 debug 变体传 CMAKE_BUILD_TYPE=Debug，而本仓库
                            // CMAKE_CXX_FLAGS_DEBUG 为空、OpenCC 还会在 Debug 下追加 -O0 -g3
                            // （librime/deps/opencc/CMakeLists.txt:310-319）——引擎等于以 -O0 编译
                            // （历史事故：同串长每键 331–561ms，是小企鹅 release/-O2 的数倍）。
                            // 这里三件事一起钉死，**不依赖 debug 变体的默认值**：
                            // ① 构建类型改 RelWithDebInfo（保留调试信息、按 -O2 编译）；
                            // ② 基础 flags 显式带 -O2 -DNDEBUG；
                            // ③ 万一 build type 又被传成 Debug，Debug 的 flags 也钉成 -O2。
                            "-DCMAKE_BUILD_TYPE=RelWithDebInfo",
                            "-DCMAKE_C_FLAGS=-O2 -DNDEBUG",
                            "-DCMAKE_CXX_FLAGS=-O2 -DNDEBUG",
                            "-DCMAKE_C_FLAGS_DEBUG=-O2 -DNDEBUG",
                            "-DCMAKE_CXX_FLAGS_DEBUG=-O2 -DNDEBUG",
                        )
                    }
                }
            }
            // Use prebuilt JNI library if the "app/prebuilt" exists
            //
            // Steps to generate the prebuilt directory:
            // $ ./gradlew app:assembleRelease
            // $ cp --recursive app/build/intermediates/stripped_native_libs/universalRelease/out/lib app/prebuilt
            if (target.file("prebuilt").exists()) {
                sourceSets.getByName("main").jniLibs.directories.add("prebuilt")
            } else {
                externalNativeBuild.apply {
                    cmake {
                        version = target.cmakeVersion
                        path("src/main/jni/CMakeLists.txt")
                    }
                }
            }

            splits.abi {
                isEnable = true
                isUniversalApk = false
                reset()
                (target.buildAbiOverride?.split(",") ?: Versions.supportedAbis).forEach {
                    include(it)
                }
            }
        }
        registerCleanCxxTask(target)
    }

    private fun registerCleanCxxTask(project: Project) {
        project
            .tasks.register<Delete>("cleanCxxIntermediates") {
                delete(project.file(".cxx"))
            }.also {
                project.cleanTask.dependsOn(it)
            }
    }
}
