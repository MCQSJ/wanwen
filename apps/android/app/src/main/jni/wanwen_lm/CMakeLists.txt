# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later

add_library(wanwen_lm SHARED
  wanwen_char_lm.cc
  wanwen_lm_jni.cc
)
target_compile_features(wanwen_lm PRIVATE cxx_std_17)
target_compile_options(wanwen_lm PRIVATE -O3 -Wall -Wextra)
target_include_directories(wanwen_lm PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}")
target_link_libraries(wanwen_lm android log)
