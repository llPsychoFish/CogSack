cmake_minimum_required(VERSION 3.22)

# Disable llama.cpp tests, examples, and server builds
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)

# Add llama.cpp as a subdirectory
add_subdirectory(llama.cpp)

# Create our shared library that links llama.cpp and ggml statically
add_library(cogsack SHARED jni_bridge.cpp)
target_link_libraries(cogsack PRIVATE llama ggml log)

# Include directories for JNI
target_include_directories(cogsack PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})