cmake_minimum_required(VERSION 3.22.1)
project(aio_native_bridge LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(aio_native_bridge SHARED
    aio_native_bridge.cpp
)

# Android 15+ 16KB page-size alignment
target_link_options(aio_native_bridge PRIVATE "-Wl,-z,max-page-size=16384")

find_library(log-lib log)
target_link_libraries(aio_native_bridge ${log-lib})
