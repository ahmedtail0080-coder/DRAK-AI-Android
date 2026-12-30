cmake_minimum_required(VERSION 3.20)
project(drak_egyptian_espeak_jni LANGUAGES C)

if(NOT DEFINED ESPEAK_SOURCE_DIR OR NOT EXISTS "\${ESPEAK_SOURCE_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "Pass -DESPEAK_SOURCE_DIR=/path/to/pinned/espeak-ng source")
endif()

set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "Build eSpeak as a static dependency" FORCE)
set(COMPILE_INTONATIONS OFF CACHE BOOL "Use separately built eSpeak data" FORCE)
set(ENABLE_TESTS OFF CACHE BOOL "Do not build upstream test suite" FORCE)
set(USE_LIBPCAUDIO OFF CACHE BOOL "No platform audio output in the phonemizer" FORCE)
set(USE_LIBSONIC OFF CACHE BOOL "No rate-conversion dependency in the phonemizer" FORCE)
set(USE_MBROLA OFF CACHE BOOL "No MBROLA dependency" FORCE)
set(USE_SPEECHPLAYER OFF CACHE BOOL "No desktop speech player" FORCE)
set(USE_ASYNC OFF CACHE BOOL "Synchronous phoneme extraction only" FORCE)
set(USE_KLATT OFF CACHE BOOL "No Klatt backend needed for IPA extraction" FORCE)

add_subdirectory("\${ESPEAK_SOURCE_DIR}" "\${CMAKE_CURRENT_BINARY_DIR}/espeak-ng" EXCLUDE_FROM_ALL)

add_library(drak_egyptian_espeak SHARED src/drak_espeak_jni.c)
target_include_directories(drak_egyptian_espeak PRIVATE "\${ESPEAK_SOURCE_DIR}/src/include")
target_compile_features(drak_egyptian_espeak PRIVATE c_std_11)
target_compile_options(drak_egyptian_espeak PRIVATE -Wall -Wextra)
target_link_libraries(drak_egyptian_espeak PRIVATE espeak-ng)

if(ANDROID)
    find_library(ANDROID_LOG_LIBRARY log REQUIRED)
    target_link_libraries(drak_egyptian_espeak PRIVATE "\${ANDROID_LOG_LIBRARY}")
else()
    find_package(JNI REQUIRED)
    target_include_directories(drak_egyptian_espeak PRIVATE \${JNI_INCLUDE_DIRS})
endif()

set_target_properties(drak_egyptian_espeak PROPERTIES
    OUTPUT_NAME "drak_egyptian_espeak"
    C_VISIBILITY_PRESET hidden
)
