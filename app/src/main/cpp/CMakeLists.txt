cmake_minimum_required(VERSION 3.22.1)
project(muse-node CXX)

set(CMAKE_CXX_STANDARD 17)

# libnode.so（nodejs-mobile v18.20.4 预编译，见 scripts/fetch-nodejs-mobile.ps1）
# 和它的头文件由 app/build.gradle.kts 通过 MUSE_NODE_HEADERS 传入。
add_library(libnode SHARED IMPORTED)
set_target_properties(libnode PROPERTIES IMPORTED_LOCATION
    ${CMAKE_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libnode.so)

add_library(muse-node SHARED
    native-lib.cpp
    muse-bridge.cpp)

target_include_directories(muse-node PRIVATE ${MUSE_NODE_HEADERS})

find_library(log-lib log)
target_link_libraries(muse-node libnode ${log-lib})
