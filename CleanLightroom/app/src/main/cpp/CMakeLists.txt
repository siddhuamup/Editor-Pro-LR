cmake_minimum_required(VERSION 3.22.1)
project("cleanlr_raw" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(RAW_SOURCES
    raw_demosaic_jni.cpp
)

# Optional full LibRaw C++ integration:
# Drop LibRaw sources into app/src/main/cpp/third_party/LibRaw/ to enable full
# ARW/CR2/CR3/NEF/RAF/ORF/RW2/compressed-DNG 16-bit LibRaw decoding alongside
# our built-in zero-dependency 16-bit Malvar-He-Cutler Bayer/DNG engine.
set(LIBRAW_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/LibRaw")
if(EXISTS "${LIBRAW_DIR}/libraw/libraw.h")
    message(STATUS "CleanLightroom: LibRaw detected at ${LIBRAW_DIR} — enabling USE_LIBRAW=1")
    file(GLOB_RECURSE LIBRAW_SRC
        "${LIBRAW_DIR}/src/*.cpp"
        "${LIBRAW_DIR}/src/*/*.cpp"
    )
    list(FILTER LIBRAW_SRC EXCLUDE REGEX ".*_ph\\.cpp$")
    add_library(cleanlr_raw SHARED ${RAW_SOURCES} ${LIBRAW_SRC})
    target_include_directories(cleanlr_raw PRIVATE "${LIBRAW_DIR}")
    target_compile_definitions(cleanlr_raw PRIVATE USE_LIBRAW=1 LIBRAW_NOTHREADS=0)
else()
    message(STATUS "CleanLightroom: Building self-contained 16-bit C++17 Bayer/DNG Malvar-He-Cutler Demosaic engine")
    add_library(cleanlr_raw SHARED ${RAW_SOURCES})
endif()

target_compile_options(cleanlr_raw PRIVATE
    -O3
    -ffast-math
    -fvisibility=hidden
    -Wall
)

find_library(log-lib log)
target_link_libraries(cleanlr_raw ${log-lib})
