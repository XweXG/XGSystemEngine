cmake_minimum_required(VERSION 3.20)
project(XGSystemEngine VERSION 0.1.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

add_library(xse_core STATIC
  core/src/topology.cpp
  core/src/policy.cpp
  core/src/format.cpp
  core/src/preload.cpp
  core/src/gpu.cpp
  core/src/router.cpp
  core/src/workload.cpp
  core/src/affinity.cpp
  core/src/android.cpp
  core/src/power.cpp
  core/src/cpu3.cpp
  core/src/accel.cpp
  core/src/ktune.cpp
  core/src/turbo.cpp
  core/src/brute.cpp
)

target_link_libraries(xse_core PUBLIC pdh advapi32 psapi powrprof)

add_library(xse SHARED core/src/capi.cpp)
target_link_libraries(xse PRIVATE xse_core)
set_target_properties(xse PROPERTIES OUTPUT_NAME "xse_core" PREFIX "")

# DLL 也静态链接运行库，避免目标机缺少 libstdc++/libgcc 而加载失败
if(MINGW)
  target_link_options(xse PRIVATE -static)
endif()

target_include_directories(xse_core PUBLIC core/include)

if(WIN32)
  target_compile_definitions(xse_core PRIVATE _WIN32_WINNT=0x0601)
endif()

add_executable(xse_cli cli/main.cpp)
target_link_libraries(xse_cli PRIVATE xse_core)

add_executable(xse_daemon daemon/main.cpp)
target_link_libraries(xse_daemon PRIVATE xse_core)

if(MINGW)
  target_link_options(xse_cli PRIVATE -static -static-libgcc -static-libstdc++)
  target_link_options(xse_daemon PRIVATE -static -static-libgcc -static-libstdc++)
endif()

if(MSVC)
  target_compile_options(xse_core PRIVATE /W4 /permissive-)
else()
  target_compile_options(xse_core PRIVATE -Wall -Wextra)
endif()
