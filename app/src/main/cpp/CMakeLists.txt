cmake_minimum_required(VERSION 3.22.1)
project("fendaro_llama" LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# ---------------------------------------------------------------------------
# llama.cpp source: pinned commit, fetched at configure time (or a local copy
# via -DFENDARO_LLAMA_DIR=/path/to/llama.cpp for offline builds).
# ---------------------------------------------------------------------------
set(FENDARO_LLAMA_COMMIT "1f073164f92910765f9d4bbb1813af7b911f0d12")

if(DEFINED FENDARO_LLAMA_DIR AND EXISTS "${FENDARO_LLAMA_DIR}/CMakeLists.txt")
    set(LLAMA_SRC "${FENDARO_LLAMA_DIR}")
else()
    include(FetchContent)
    FetchContent_Declare(
            llama_cpp
            URL "https://github.com/ggml-org/llama.cpp/archive/${FENDARO_LLAMA_COMMIT}.tar.gz"
            DOWNLOAD_EXTRACT_TIMESTAMP TRUE
    )
    FetchContent_GetProperties(llama_cpp)
    if(NOT llama_cpp_POPULATED)
        FetchContent_Populate(llama_cpp)
    endif()
    set(LLAMA_SRC "${llama_cpp_SOURCE_DIR}")
endif()

# Phone-friendly llama.cpp build: CPU backends compiled for every ARMv8/ARMv9
# variant and loaded at runtime, so the Galaxy A56 (Cortex-A720/A520, i8mm,
# dotprod) picks the fastest kernels without a device-specific build.
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)

add_subdirectory(${LLAMA_SRC} build-llama)

add_library(fendaro_llama SHARED fendaro_llama.cpp)

target_include_directories(fendaro_llama PRIVATE
        ${LLAMA_SRC}/include
        ${LLAMA_SRC}/common
        ${LLAMA_SRC}/ggml/include)

target_compile_options(fendaro_llama PRIVATE -O3 -fvisibility=hidden)

target_link_libraries(fendaro_llama
        llama
        llama-common
        android
        log)
