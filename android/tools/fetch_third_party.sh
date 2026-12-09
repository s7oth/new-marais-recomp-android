#!/usr/bin/env bash
set -euo pipefail
mkdir -p android/third_party
cd android/third_party
[ -d SDL3 ]           || git clone --depth 1 https://github.com/libsdl-org/SDL.git SDL3
[ -d Vulkan-Headers ] || git clone --depth 1 https://github.com/KhronosGroup/Vulkan-Headers.git Vulkan-Headers
[ -d SPIRV-Headers ]  || git clone --depth 1 https://github.com/KhronosGroup/SPIRV-Headers.git SPIRV-Headers
[ -d glslang ]        || git clone --depth 1 https://github.com/KhronosGroup/glslang.git glslang
if [ ! -d glslang/External/spirv-tools ]; then
  git clone --depth 1 https://github.com/KhronosGroup/SPIRV-Tools.git glslang/External/spirv-tools
fi
echo "Third-party dependencies ready in android/third_party/."