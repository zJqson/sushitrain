#!/bin/bash
# Build the add-on for the iPhone and for the simulator, and the simulator test program.
set -uo pipefail
mkdir -p out/sim
exec > >(tee out/build.log) 2>&1
xcodebuild -version
SIM_ARCH=$(uname -m)   # the simulator runs the build machine's own processor (Intel runners: x86_64); the iPhone build is always arm64
echo "build machine $SIM_ARCH"
COMMON=(-fobjc-arc -O2 -Wall -Wno-deprecated-declarations -Wno-unused-function -framework Foundation -framework AVFoundation
        -framework CoreMedia -framework MediaToolbox -framework MediaPlayer -framework QuartzCore)
xcrun -sdk iphoneos clang -arch arm64 -miphoneos-version-min=15.0 "${COMMON[@]}" -dynamiclib \
  -install_name @executable_path/Frameworks/BeatLink.dylib -o out/BeatLink.dylib BeatLink.m BeatCore.c || exit 1
codesign -s - --force out/BeatLink.dylib
xcrun otool -L out/BeatLink.dylib
xcrun lipo -info out/BeatLink.dylib
xcrun -sdk iphonesimulator clang -arch "$SIM_ARCH" -mios-simulator-version-min=15.0 "${COMMON[@]}" -dynamiclib \
  -install_name @rpath/BeatLink.dylib -o out/sim/BeatLink.dylib BeatLink.m BeatCore.c || exit 1
xcrun -sdk iphonesimulator clang -arch "$SIM_ARCH" -mios-simulator-version-min=15.0 "${COMMON[@]}" -Wl,-rpath,@executable_path \
  -o out/sim/test_host test_host.m out/sim/BeatLink.dylib || exit 1
echo BUILD OK
