cmake_minimum_required(VERSION 3.22.1)
project(steamroid C CXX)

set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -O2 -Wimplicit-function-declaration")

set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")
set(CMAKE_EXE_LINKER_FLAGS "${CMAKE_EXE_LINKER_FLAGS} -Wl,-z,max-page-size=16384")

# A program packaged as a library: the only place an app may execute files from. It carries its own C++ library because
# nothing sets a search path for it.
add_executable(steamhost steamhost/steamhost.cpp)
set_target_properties(steamhost PROPERTIES OUTPUT_NAME "libsteamhost.so" POSITION_INDEPENDENT_CODE ON)
target_compile_features(steamhost PRIVATE cxx_std_17)
target_link_libraries(steamhost PRIVATE dl log)
target_link_options(steamhost PRIVATE -static-libstdc++)

add_library(sharedfiles SHARED sharedfiles/sharedfiles.c)
target_compile_options(sharedfiles PRIVATE -fvisibility=hidden -U_FORTIFY_SOURCE)
