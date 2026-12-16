cmake_minimum_required(VERSION 3.10.2)
project(ark_native C CXX)

add_library(ark_rename SHARED marker_inspect.c rename_noreplace.c)

# libzim is a prebuilt. ark_zim is only the JNI wrapper. Do not link it into ark_rename.
set(ZIM_LIB "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libzim.so")
if(NOT EXISTS "${ZIM_LIB}")
    message(FATAL_ERROR "libzim.so is missing for ${ANDROID_ABI}: ${ZIM_LIB}")
endif()

add_library(zim SHARED IMPORTED)
set_target_properties(zim PROPERTIES IMPORTED_LOCATION "${ZIM_LIB}")

add_library(ark_zim SHARED zim_jni.cpp)
target_include_directories(ark_zim PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/third_party/libzim/include")
target_compile_features(ark_zim PRIVATE cxx_std_17)
target_compile_options(ark_zim PRIVATE -fexceptions -frtti)
target_link_libraries(ark_zim zim)

# llama.cpp v1.1.1 is a submodule. The GGUF weights are not compiled in.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
add_subdirectory(third_party/llama.cpp)

add_library(ark_llama SHARED llama_jni.cpp)
target_compile_features(ark_llama PRIVATE cxx_std_17)
target_compile_options(ark_llama PRIVATE -fexceptions -frtti)
target_link_libraries(ark_llama PRIVATE
    -Wl,--whole-archive
    llama
    -Wl,--no-whole-archive
    log
    android
)
