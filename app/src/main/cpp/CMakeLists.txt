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
