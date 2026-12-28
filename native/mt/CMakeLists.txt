cmake_minimum_required(VERSION 3.18)
project(translate_mt CXX C)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BERGAMOT ${CMAKE_CURRENT_SOURCE_DIR}/../third_party/bergamot-translator)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(USE_STATIC_LIBS ON CACHE BOOL "" FORCE)
set(COMPILE_CUDA OFF CACHE BOOL "" FORCE)
set(USE_MKL OFF CACHE BOOL "" FORCE)
set(USE_TCMALLOC OFF CACHE BOOL "" FORCE)
set(USE_WASM_COMPATIBLE_SOURCE OFF CACHE BOOL "" FORCE)
set(USE_PATHIECPP ON CACHE BOOL "" FORCE)
set(SSPLIT_USE_INTERNAL_PCRE2 ON CACHE BOOL "" FORCE)
set(SPM_ENABLE_SHARED OFF CACHE BOOL "" FORCE)
set(SPM_ENABLE_TCMALLOC OFF CACHE BOOL "" FORCE)
set(SPM_BUILD_TEST OFF CACHE BOOL "" FORCE)

add_subdirectory(${BERGAMOT} bergamot EXCLUDE_FROM_ALL)

# Command line check of the same code. For Android it is static, so that it also runs under qemu-aarch64.
add_executable(translate_cli EXCLUDE_FROM_ALL test_cli.cpp)
target_link_libraries(translate_cli PRIVATE bergamot-translator)

if(ANDROID)
  # Marian links liblog and libandroid, which have no static version; empty linker scripts stand in for them.
  file(WRITE ${CMAKE_CURRENT_BINARY_DIR}/stubs/liblog.a "INPUT()\n")
  file(WRITE ${CMAKE_CURRENT_BINARY_DIR}/stubs/libandroid.a "INPUT()\n")
  target_link_options(translate_cli PRIVATE -static -L${CMAKE_CURRENT_BINARY_DIR}/stubs)
  add_library(translate_mt SHARED jni.cpp)
  # Export only the JNI functions, so that symbols cannot clash with other native libraries.
  target_link_options(translate_mt PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections)
  target_link_libraries(translate_mt PRIVATE bergamot-translator log)
endif()
