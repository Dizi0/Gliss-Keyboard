cmake_minimum_required(VERSION 3.22.1)
project(gliss_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(gliss_native SHARED
    dtw_decoder.cpp
    dictionary_cache.cpp
    gliss_native_jni.cpp
)

# Phones with 16 KB memory pages (Android 15 and later); NDK 27 still aligns on 4 KB by default.
target_link_options(gliss_native PRIVATE -Wl,-z,max-page-size=16384)

target_compile_options(gliss_native PRIVATE -O3 -fno-math-errno -Wall -Wextra)
