cmake_minimum_required(VERSION 3.20)
project(Infamous2Android LANGUAGES C CXX)

set(CMAKE_C_STANDARD 17)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Paths relative to repository root (android/app/src/main/cpp -> ../../../../..)
get_filename_component(REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../.." ABSOLUTE)
set(PS3RECOMP_DIR "${REPO_ROOT}/engine")
set(PORT_DIR      "${REPO_ROOT}/work/port")
set(THIRD_PARTY   "${REPO_ROOT}/android/third_party")
set(SHIM_INC      "${REPO_ROOT}/android/include_shim")
set(SIMDE_INC     "${REPO_ROOT}/natives/spu/simde-0.8.2")
set(VULKAN_INC    "${THIRD_PARTY}/Vulkan-Headers/include")

# Use the workspace's bundled Python 3 (android.toolchain.cmake restricts program search to NDK sysroot)
set(CMAKE_FIND_ROOT_PATH_MODE_PROGRAM BOTH)
if(EXISTS "${REPO_ROOT}/tools-cache/slim/python/python.exe")
    set(Python3_EXECUTABLE "${REPO_ROOT}/tools-cache/slim/python/python.exe" CACHE FILEPATH "" FORCE)
    set(PYTHON_EXECUTABLE  "${REPO_ROOT}/tools-cache/slim/python/python.exe" CACHE FILEPATH "" FORCE)
else()
    find_package(Python3 COMPONENTS Interpreter REQUIRED)
endif()

# ---------------------------------------------------------------------------
# 1. SDL3 (shared library libSDL3.so, required by SDLActivity)
# ---------------------------------------------------------------------------
set(SDL_SHARED ON CACHE BOOL "" FORCE)
set(SDL_STATIC OFF CACHE BOOL "" FORCE)
set(SDL_TEST_LIBRARY OFF CACHE BOOL "" FORCE)
set(SDL_TESTS OFF CACHE BOOL "" FORCE)
set(SDL_EXAMPLES OFF CACHE BOOL "" FORCE)
set(SDL_VULKAN ON CACHE BOOL "" FORCE)
set(SDL_OPENGLES OFF CACHE BOOL "" FORCE)
add_subdirectory("${THIRD_PARTY}/SDL3" "${CMAKE_CURRENT_BINARY_DIR}/sdl3" EXCLUDE_FROM_ALL)

# ---------------------------------------------------------------------------
# 2. glslang + SPIRV-Tools (static, HLSL + SPIR-V + legalization for Adreno)
# ---------------------------------------------------------------------------
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(BUILD_EXTERNAL ON CACHE BOOL "" FORCE)
set(ENABLE_OPT ON CACHE BOOL "" FORCE)
set(SPIRV-Headers_SOURCE_DIR "${THIRD_PARTY}/SPIRV-Headers" CACHE PATH "" FORCE)
set(SPIRV_SKIP_EXECUTABLES ON CACHE BOOL "" FORCE)
set(SPIRV_SKIP_TESTS ON CACHE BOOL "" FORCE)
set(SPIRV_WERROR OFF CACHE BOOL "" FORCE)
set(SKIP_GLSLANG_INSTALL ON CACHE BOOL "" FORCE)
set(ENABLE_GLSLANG_BINARIES OFF CACHE BOOL "" FORCE)
set(GLSLANG_TESTS OFF CACHE BOOL "" FORCE)
set(ENABLE_HLSL ON CACHE BOOL "" FORCE)
set(ENABLE_SPIRV ON CACHE BOOL "" FORCE)
set(ENABLE_PCH OFF CACHE BOOL "" FORCE)
add_subdirectory("${THIRD_PARTY}/glslang" "${CMAKE_CURRENT_BINARY_DIR}/glslang" EXCLUDE_FROM_ALL)

# ---------------------------------------------------------------------------
# 3. ps3recomp_runtime (engine static library)
# ---------------------------------------------------------------------------
set(PS3RECOMP_RSX_VULKAN ON CACHE BOOL "" FORCE)
set(PS3RECOMP_REQUIRE_GUEST_PROGRAMS ON CACHE BOOL "" FORCE)
set(PS3RECOMP_VULKAN_INCLUDE_DIR "${VULKAN_INC}" CACHE PATH "" FORCE)
set(PS3RECOMP_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(PS3RECOMP_RL_ACHIEVEMENTS OFF CACHE BOOL "" FORCE)

add_subdirectory("${PS3RECOMP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/ps3recomp_sdk" EXCLUDE_FROM_ALL)

# Expose ARM64 SIMDe shims and glslang parent dir (<glslang/SPIRV/...>) to ps3recomp_runtime
target_include_directories(ps3recomp_runtime PUBLIC
    "${SHIM_INC}"
    "${SIMDE_INC}"
    "${THIRD_PARTY}"
)
target_compile_definitions(ps3recomp_runtime PUBLIC
    SIMDE_ENABLE_NATIVE_ALIASES
)
target_compile_options(ps3recomp_runtime PUBLIC
    -march=armv8-a
    "SHELL:-include ${SHIM_INC}/android_arm64_compat.h"
)

# ---------------------------------------------------------------------------
# 4. Generated engine header (ppu_recomp.h) & HLE NID table
# ---------------------------------------------------------------------------
set(ENGINE_PPU_HEADER_DIR "${CMAKE_CURRENT_BINARY_DIR}/engine_include")
set(ENGINE_PPU_HEADER "${ENGINE_PPU_HEADER_DIR}/ppu_recomp.h")
add_custom_command(
    OUTPUT "${ENGINE_PPU_HEADER}"
    COMMAND "${Python3_EXECUTABLE}" -I "${PS3RECOMP_DIR}/tools/ppu_engine_header.py" "${ENGINE_PPU_HEADER}"
    DEPENDS "${PS3RECOMP_DIR}/tools/ppu_engine_header.py"
            "${PS3RECOMP_DIR}/tools/ppu_lifter.py"
            "${PS3RECOMP_DIR}/tools/ppu_fastpath.py"
    COMMENT "Writing the engine's ppu_recomp.h")
if(NOT EXISTS "${ENGINE_PPU_HEADER}")
    execute_process(COMMAND "${Python3_EXECUTABLE}" -I "${PS3RECOMP_DIR}/tools/ppu_engine_header.py" "${ENGINE_PPU_HEADER}")
endif()

set(HLE_NID_TABLE "${CMAKE_CURRENT_BINARY_DIR}/ppu_hle_nids.cpp")
file(GLOB HLE_LIB_SOURCES CONFIGURE_DEPENDS "${PS3RECOMP_DIR}/libs/*/*.c")
add_custom_command(
    OUTPUT "${HLE_NID_TABLE}"
    COMMAND "${Python3_EXECUTABLE}"
            "${PS3RECOMP_DIR}/tools/gen_hle_nids.py"
            --out "${HLE_NID_TABLE}" --all
    DEPENDS "${PS3RECOMP_DIR}/tools/gen_hle_nids.py"
            "${PS3RECOMP_DIR}/tools/nid_database.py"
            ${HLE_LIB_SOURCES}
    COMMENT "Generating the HLE NID -> handler table")

# ---------------------------------------------------------------------------
# 5. libmain.so (the engine shared library loaded by SDLActivity)
# ---------------------------------------------------------------------------
set(MAIN_SOURCES
    "${PORT_DIR}/main.cpp"
    "${PORT_DIR}/stubs.cpp"
    "${PORT_DIR}/gpu_light.c"
    "${PORT_DIR}/gpu_ssao.c"
    "${PORT_DIR}/edge_watch.c"
    "${PORT_DIR}/game_clock.c"
    "${PORT_DIR}/game_patches.cpp"
    "${PORT_DIR}/ssao_gpu.c"
    "${PS3RECOMP_DIR}/runtime/ppu/ppu_loader.cpp"
    "${PS3RECOMP_DIR}/runtime/ppu/ppu_hle.cpp"
    "${PS3RECOMP_DIR}/runtime/ppu/ppu_fs.cpp"
    "${PS3RECOMP_DIR}/runtime/ppu/ppu_sysprx.cpp"
    "${HLE_NID_TABLE}"
    "${ENGINE_PPU_HEADER}"
)
if(EXISTS "${PORT_DIR}/cheats.cpp")
    list(APPEND MAIN_SOURCES "${PORT_DIR}/cheats.cpp")
endif()

add_library(main SHARED ${MAIN_SOURCES})

target_compile_options(main PRIVATE
    -march=armv8-a
    -include "${PS3RECOMP_DIR}/runtime/module/ps3_module_vars.h"
    -Wall -Wextra -Wno-unused-parameter
    -fno-strict-aliasing
    -fwrapv
    -ffp-contract=off
)
target_compile_definitions(main PRIVATE
    _GNU_SOURCE
)
target_include_directories(main PRIVATE
    "${SHIM_INC}"
    "${SIMDE_INC}"
    "${ENGINE_PPU_HEADER_DIR}"
    "${PS3RECOMP_DIR}/runtime/module"
    "${PS3RECOMP_DIR}/include"
    "${PS3RECOMP_DIR}/runtime/ppu"
    "${PS3RECOMP_DIR}/runtime/spu"
    "${PS3RECOMP_DIR}/runtime/memory"
    "${PS3RECOMP_DIR}/runtime/syscalls"
    "${PS3RECOMP_DIR}/runtime/prx"
    "${PS3RECOMP_DIR}/runtime/platform"
    "${PS3RECOMP_DIR}/libs/video"
    "${PORT_DIR}"
)

target_link_libraries(main PRIVATE
    ps3recomp_runtime
    SDL3::SDL3
    dl
    m
    log
    android
)

# Export engine symbols so libInfamous2Game.so can bind against libmain.so; 16 KB aligned for modern Android
target_link_options(main PRIVATE
    -Wl,--export-dynamic
    -Wl,-z,max-page-size=16384
)
set_target_properties(main PROPERTIES LINKER_LANGUAGE CXX)
