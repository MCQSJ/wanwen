# SPDX-FileCopyrightText: 2015 - 2024 Rime community
#
# SPDX-License-Identifier: GPL-3.0-or-later

cmake_minimum_required(VERSION 3.18.0)

# 客户端 debug / 引擎 release（docs/设计-配置规范-v2.md §五）：
# AGP 给 debug 变体传 CMAKE_BUILD_TYPE=Debug，本仓库 CMAKE_CXX_FLAGS_DEBUG 为空，
# 而 OpenCC 在 Debug 下会追加 -O0 -g3（librime/deps/opencc/CMakeLists.txt:310-319）
# ——引擎等于以 -O0 编译（历史事故：同串长每键 331–561ms，是 release 的数倍）。
# 这里在 project() 之前把 Debug 映射成 RelWithDebInfo：保留调试信息，按 -O2 编译。
if(CMAKE_BUILD_TYPE STREQUAL "Debug")
  set(CMAKE_BUILD_TYPE RelWithDebInfo CACHE STRING "build type (debug mapped to RelWithDebInfo)" FORCE)
endif()

project(trime VERSION 3.0.0)

# for reproducible build
add_link_options("LINKER:--hash-style=both,--build-id=none")

set(CMAKE_MODULE_PATH "${CMAKE_CURRENT_SOURCE_DIR}/cmake" ${CMAKE_MODULE_PATH})

# general options
option(BUILD_SHARED_LIBS "" OFF)
option(BUILD_TESTING "" OFF)

include(Boost)

option(WITH_GFLAGS "Use gflags" OFF)
option(WITH_GTEST "Use googletest" OFF)
# NDK 30 provides libunwind.h but no target libunwind library. With any value
# other than none, glog's FindUnwind resolves the host x86_64 libunwind.so and
# fails when linking for other ABIs, so disable its unwind driver entirely.
set(WITH_UNWIND none CACHE STRING "unwind driver" FORCE)
add_subdirectory(librime/deps/glog)
target_compile_options(
  glog_internal PRIVATE "-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=.")

option(YAML_CPP_BUILD_TOOLS "" OFF)
option(YAML_CPP_BUILD_TESTS "" OFF)
option(YAML_CPP_INSTALL "" OFF)
add_subdirectory(librime/deps/yaml-cpp)

# enable compress for leveldb
option(SNAPPY_BUILD_TESTS "" OFF)
option(SNAPPY_BUILD_BENCHMARKS "" OFF)
option(SNAPPY_INSTALL "" OFF)
add_subdirectory(snappy)

set(HAVE_SNAPPY TRUE)
option(LEVELDB_BUILD_TESTS "" OFF)
option(LEVELDB_BUILD_BENCHMARKS "" OFF)
option(LEVELDB_INSTALL "" OFF)
add_subdirectory(librime/deps/leveldb)

add_subdirectory(librime/deps/marisa-trie)
target_compile_options(
  marisa PRIVATE "-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=.")

set(LIBMARISA marisa)
option(USE_SYSTEM_MARISA "" ON)
add_subdirectory(librime/deps/opencc)
include(OpenccWorkarounds)

set(X11Keysym "${CMAKE_SOURCE_DIR}/librime/include")
include_directories("${X11Keysym}")


# alpha69：P4 批量吃键新增 engine/service 延迟构图覆盖层（superproject 跟踪，fresh clone 可复现）。
# 构建前把 overlay 中的 11 个文件同步到 librime/src 对应位置；不修改 submodule 指针。
set(WANWEN_LIBRIME_OVERLAY "${CMAKE_CURRENT_SOURCE_DIR}/wanwen_librime_overlay")
foreach(rel
    "rime/wanwen_alt.h"
    "rime/wanwen_guard.h"
    "rime/wanwen_perf.h"
    "rime/wanwen_spatial.h"
    "rime/engine.h"
    "rime/engine.cc"
    "rime/service.h"
    "rime/service.cc"
    "rime/algo/syllabifier.cc"
    "rime/gear/script_translator.cc"
    "rime/gear/contextual_translation.cc"
    "rime/gear/poet.h"
    "rime/gear/poet.cc"
    "rime/dict/table.h"
    "rime/dict/table.cc")
  configure_file("${WANWEN_LIBRIME_OVERLAY}/${rel}"
                 "${CMAKE_CURRENT_SOURCE_DIR}/librime/src/${rel}" COPYONLY)
endforeach()

include(Rime)

add_subdirectory(librime_jni)
add_subdirectory(wanwen_lm)
