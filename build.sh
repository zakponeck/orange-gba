#!/usr/bin/env bash
# Orange GBA — compila núcleo mGBA (libretro, MPL-2.0) + puente propio + APK firmado.
# Requiere: JDK 17 (JAVA_HOME), Android NDK (ANDROID_NDK_HOME), SDK platform 35 y build-tools 35 (ANDROID_HOME).
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$PWD"
MGBA_COMMIT="0756cfb071bf1031b60777cfa02efa360a015c32"
WORK="${WORK:-$ROOT/.build}"
mkdir -p "$WORK"
export PATH="$JAVA_HOME/bin:$PATH"

# 1) Núcleo mGBA fijado por commit (licencia MPL-2.0, ver docs/LICENCIAS.md)
if [ ! -d "$WORK/mgba/.git" ]; then
  git clone https://github.com/libretro/mgba.git "$WORK/mgba"
fi
git -C "$WORK/mgba" fetch --depth 1 origin "$MGBA_COMMIT" || true
git -C "$WORK/mgba" checkout -q "$MGBA_COMMIT"

for ABI in arm64-v8a armeabi-v7a; do
  echo "=== Núcleo mGBA $ABI ==="
  cmake -S "$WORK/mgba" -B "$WORK/mgba-build-$ABI" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-26 \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_C_FLAGS_RELEASE="-O3 -DNDEBUG" -DCMAKE_CXX_FLAGS_RELEASE="-O3 -DNDEBUG" \
    -DBUILD_LIBRETRO=ON -DBUILD_QT=OFF -DBUILD_SDL=OFF -DBUILD_PYTHON=OFF \
    -DBUILD_TEST=OFF -DBUILD_SUITE=OFF -DBUILD_EXAMPLE=OFF \
    -DUSE_FFMPEG=OFF -DUSE_SQLITE3=OFF -DUSE_ZLIB=OFF -DUSE_PNG=OFF \
    -DUSE_ELF=OFF -DUSE_GDB_STUB=OFF -DUSE_DEBUGGERS=OFF \
    -DENABLE_SCRIPTING=OFF -DM_CORE_GB=ON -DM_CORE_GBA=ON
  cmake --build "$WORK/mgba-build-$ABI" -j"$(nproc)" --target mgba_libretro
  mkdir -p "$WORK/apk/lib/$ABI"
  cp "$WORK/mgba-build-$ABI/mgba_libretro.so" "$WORK/apk/lib/$ABI/libmgba.so"
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$WORK/apk/lib/$ABI/libmgba.so" || true

  echo "=== Puente Orange $ABI ==="
  case "$ABI" in
    arm64-v8a)   TRIPLE=aarch64-linux-android26 ;;
    armeabi-v7a) TRIPLE=armv7a-linux-androideabi26 ;;
  esac
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" \
    --target="$TRIPLE" -O3 -DNDEBUG -fPIC -shared \
    -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    app/src/main/cpp/orange_bridge.c \
    -o "$WORK/apk/lib/$ABI/liborange.so" -ldl -llog

  echo "=== Multijugador local (mGBA nativo estático) $ABI ==="
  cmake -S "$WORK/mgba" -B "$WORK/mgba-mp-$ABI" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-26 \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_C_FLAGS_RELEASE="-O3 -DNDEBUG -DCOLOR_16_BIT -DCOLOR_5_6_5" \
    -DCMAKE_CXX_FLAGS_RELEASE="-O3 -DNDEBUG -DCOLOR_16_BIT -DCOLOR_5_6_5" \
    -DBUILD_LIBRETRO=OFF -DBUILD_QT=OFF -DBUILD_SDL=OFF -DBUILD_PYTHON=OFF \
    -DBUILD_TEST=OFF -DBUILD_SUITE=OFF -DBUILD_EXAMPLE=OFF \
    -DBUILD_STATIC=ON -DBUILD_SHARED=OFF \
    -DUSE_FFMPEG=OFF -DUSE_SQLITE3=OFF -DUSE_ZLIB=OFF -DUSE_PNG=OFF \
    -DUSE_ELF=OFF -DENABLE_GDB_STUB=OFF -DENABLE_DEBUGGERS=OFF \
    -DENABLE_SCRIPTING=OFF -DUSE_LUA=OFF -DUSE_DISCORD_RPC=OFF \
    -DUSE_LZMA=OFF -DUSE_JSON_C=OFF -DBUILD_GL=OFF -DBUILD_GLES2=OFF -DBUILD_GLES3=OFF \
    -DM_CORE_GB=ON -DM_CORE_GBA=ON
  cmake --build "$WORK/mgba-mp-$ABI" -j"$(nproc)" --target mgba
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" \
    --target="$TRIPLE" -O3 -DNDEBUG -DCOLOR_16_BIT -DCOLOR_5_6_5 \
    -DBUILD_STATIC -DENABLE_DIRECTORIES -DENABLE_VFS -DENABLE_VFS_FD -DM_CORE_GB -DM_CORE_GBA -DUSE_PTHREADS \
    -fPIC -shared \
    -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    -I"$WORK/mgba/include" -I"$WORK/mgba-mp-$ABI/include" \
    app/src/main/cpp/orange_mp.c \
    "$WORK/mgba-mp-$ABI/libmgba.a" \
    -o "$WORK/apk/lib/$ABI/liborangemp.so" -lm -llog
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$WORK/apk/lib/$ABI/liborangemp.so" || true
done

# 2) Recursos + manifiesto (limpio: clases/R viejos no deben quedar en el APK)
rm -rf "$WORK/classes" "$WORK/gen"
BT="$ANDROID_HOME/build-tools/35.0.0"
PLATFORM="$ANDROID_HOME/platforms/android-35/android.jar"
"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/res.zip"
"$BT/aapt2" link -o "$WORK/unsigned.apk" -I "$PLATFORM" \
  --manifest app/src/main/AndroidManifest.xml -A app/src/main/assets "$WORK/res.zip" \
  --java "$WORK/gen" --min-sdk-version 26 --target-sdk-version 35

# 3) Java -> dex
mkdir -p "$WORK/classes"
find app/src/main/java "$WORK/gen" -name '*.java' > "$WORK/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 -cp "$PLATFORM" -d "$WORK/classes" @"$WORK/sources.txt"
"$BT/d8" --lib "$PLATFORM" --min-api 26 --output "$WORK" $(find "$WORK/classes" -name '*.class')

# 4) Empaquetar, alinear y firmar
cp "$WORK/unsigned.apk" "$WORK/orange.apk"
cd "$WORK"
zip -q orange.apk classes.dex
zip -q -r orange.apk apk/lib
# Mover lib/ a la raíz del APK
python3 - <<'PY'
import zipfile, shutil
src = zipfile.ZipFile('orange.apk')
out = zipfile.ZipFile('orange2.apk', 'w', zipfile.ZIP_DEFLATED)
for item in src.infolist():
    data = src.read(item.filename)
    name = item.filename
    if name.startswith('apk/lib/'):
        name = name[len('apk/'):]
    # Librerías y resources.arsc sin comprimir: Android 11+ rechaza
    # instalar APKs con resources.arsc comprimido (targetSdk >= 30).
    compress = zipfile.ZIP_STORED if name.endswith('.so') or name == 'resources.arsc' else zipfile.ZIP_DEFLATED
    out.writestr(zipfile.ZipInfo(name), data, compress_type=compress)
out.close(); src.close()
shutil.move('orange2.apk', 'orange.apk')
PY
cd "$ROOT"
"$BT/zipalign" -f -p 4 "$WORK/orange.apk" "$WORK/orange-aligned.apk"
KEYSTORE="${ORANGE_KEYSTORE:-$HOME/workspace/orange-gba-signing/orange-gba.p12}"
if [ -n "${ORANGE_KEYSTORE_PASSWORD:-}" ]; then
  PASS="$ORANGE_KEYSTORE_PASSWORD"
else
  PASS="$(cat "$HOME/workspace/orange-gba-signing/password.txt")"
fi
VERSION="$(grep -o 'android:versionName="[^"]*"' app/src/main/AndroidManifest.xml | cut -d'"' -f2)"
OUT="$ROOT/Orange-GBA-v$VERSION.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-type PKCS12 \
  --ks-pass "pass:$PASS" --key-pass "pass:$PASS" \
  --out "$OUT" "$WORK/orange-aligned.apk"
"$BT/apksigner" verify --print-certs "$OUT" | grep -E "DN:|SHA-256"
# Verificación de instalación: resources.arsc y .so sin comprimir (stored),
# alineación OK. Un resources.arsc comprimido causó «No se instaló la app».
"$BT/zipalign" -c -p 4 "$OUT"
python3 - "$OUT" <<'PYEOF'
import sys, zipfile
z = zipfile.ZipFile(sys.argv[1])
bad = [i.filename for i in z.infolist()
       if (i.filename == "resources.arsc" or i.filename.endswith(".so"))
       and i.compress_type != zipfile.ZIP_STORED]
assert not bad, f"Comprimidos (deben ir stored): {bad}"
print("resources.arsc y librerías .so: stored OK")
PYEOF
ls -lh "$OUT"
echo "APK listo: $OUT"
