cmake_minimum_required(VERSION 3.10.2)
project(sr71_native CXX)

add_library(sr71_socketcan SHARED socketcan_jni.cpp)
add_library(sr71_serial SHARED serial_jni.cpp)
add_library(rknn_jni SHARED rknn_jni.cpp)

find_library(log-lib log)

target_link_libraries(sr71_socketcan ${log-lib})
target_link_libraries(sr71_serial ${log-lib})
target_link_libraries(rknn_jni ${log-lib} dl)
