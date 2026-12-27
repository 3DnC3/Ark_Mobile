cmake_minimum_required(VERSION 3.22.1)
project(ark_llama_chat C CXX)

# The rebuild links the existing MIT llama.cpp pin. Do not copy it.
# libzim sources stay where they are. ark_zim only links the prebuilt library.
set(LLAMA_SRC "${CMAKE_CURRENT_SOURCE_DIR}/../../../../app/src/main/cpp/third_party/llama.cpp")
if(NOT EXISTS "${LLAMA_SRC}/include/llama.h")
    message(FATAL_ERROR "llama.cpp pin is missing: ${LLAMA_SRC}")
endif()

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

add_subdirectory("${LLAMA_SRC}" llama_build)

add_library(ark_llama_chat SHARED llama_chat_jni.cpp)
target_compile_features(ark_llama_chat PRIVATE cxx_std_17)
target_compile_options(ark_llama_chat PRIVATE -fexceptions -frtti)
target_include_directories(ark_llama_chat PRIVATE
    "${LLAMA_SRC}/include"
    "${LLAMA_SRC}/ggml/include"
)
target_link_libraries(ark_llama_chat PRIVATE
    -Wl,--whole-archive
    llama
    -Wl,--no-whole-archive
    log
    android
)

# Prebuilt libzim. The JNI is GPL-2.0-or-later and is not linked into ark_llama_chat.
set(ZIM_LIB "${CMAKE_CURRENT_SOURCE_DIR}/../../../../app/src/main/jniLibs/${ANDROID_ABI}/libzim.so")
if(NOT EXISTS "${ZIM_LIB}")
    message(FATAL_ERROR "libzim.so is missing for ${ANDROID_ABI}: ${ZIM_LIB}")
endif()
add_library(zim SHARED IMPORTED)
set_target_properties(zim PROPERTIES IMPORTED_LOCATION "${ZIM_LIB}")
add_library(ark_zim SHARED zim_search_jni.cpp)
target_include_directories(ark_zim PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/../../../../app/src/main/cpp/third_party/libzim/include")
target_compile_features(ark_zim PRIVATE cxx_std_17)
target_compile_options(ark_zim PRIVATE -fexceptions -frtti)
target_link_libraries(ark_zim PRIVATE zim log)
