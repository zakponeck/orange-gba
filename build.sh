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

# Pruebas JVM de lógica que puede dañar partidas (parches/.sav/checksum).
if [ -f tests/SafeLogicTest.java ]; then
  TEST_OUT="$(mktemp -d)"
  javac -encoding UTF-8 -d "$TEST_OUT" \
    app/src/main/java/com/zakponeck/orangegba/SafeLogic.java tests/SafeLogicTest.java
  java -cp "$TEST_OUT" com.zakponeck.orangegba.SafeLogicTest
  rm -rf "$TEST_OUT"
fi

# 1) Núcleo mGBA fijado por commit (licencia MPL-2.0, ver docs/LICENCIAS.md)
if [ ! -d "$WORK/mgba/.git" ]; then
  git clone https://github.com/libretro/mgba.git "$WORK/mgba"
fi
git -C "$WORK/mgba" fetch --depth 1 origin "$MGBA_COMMIT" || true
git -C "$WORK/mgba" checkout -q "$MGBA_COMMIT"
# Carpetas por API: reutilizar objetos de otra API deja símbolos viejos
# (p. ej. strtof_l de API 26) y rompe el enlace en Android 7.

# APK universal: celulares ARM 64/32 y equipos Intel/Chromebook/emulador x86.
# ABIS puede limitarse para pruebas, p. ej. ABIS="arm64-v8a" ./build.sh
ABIS="${ABIS:-arm64-v8a armeabi-v7a x86_64 x86}"
rm -rf "$WORK/apk/lib"
for ABI in $ABIS; do
  echo "=== Núcleo mGBA $ABI ==="
  cmake -S "$WORK/mgba" -B "$WORK/mgba-build-$ABI-api24" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-24 \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_C_FLAGS_RELEASE="-O3 -DNDEBUG" -DCMAKE_CXX_FLAGS_RELEASE="-O3 -DNDEBUG" \
    -DBUILD_LIBRETRO=ON -DBUILD_QT=OFF -DBUILD_SDL=OFF -DBUILD_PYTHON=OFF \
    -DBUILD_TEST=OFF -DBUILD_SUITE=OFF -DBUILD_EXAMPLE=OFF \
    -DUSE_FFMPEG=OFF -DUSE_SQLITE3=OFF -DUSE_ZLIB=OFF -DUSE_PNG=OFF \
    -DUSE_ELF=OFF -DUSE_GDB_STUB=OFF -DUSE_DEBUGGERS=OFF \
    -DENABLE_SCRIPTING=OFF -DM_CORE_GB=ON -DM_CORE_GBA=ON
  cmake --build "$WORK/mgba-build-$ABI-api24" -j"$(nproc)" --target mgba_libretro
  mkdir -p "$WORK/apk/lib/$ABI"
  cp "$WORK/mgba-build-$ABI-api24/mgba_libretro.so" "$WORK/apk/lib/$ABI/libmgba.so"
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$WORK/apk/lib/$ABI/libmgba.so" || true

  echo "=== Puente Orange $ABI ==="
  case "$ABI" in
    arm64-v8a)   TRIPLE=aarch64-linux-android24 ;;
    armeabi-v7a) TRIPLE=armv7a-linux-androideabi24 ;;
    x86_64)      TRIPLE=x86_64-linux-android24 ;;
    x86)         TRIPLE=i686-linux-android24 ;;
    *) echo "ABI no soportada: $ABI" >&2; exit 1 ;;
  esac
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" \
    --target="$TRIPLE" -O3 -DNDEBUG -fPIC -shared \
    -ffunction-sections -fdata-sections -fvisibility=hidden \
    -Wl,--gc-sections -Wl,-z,max-page-size=16384 \
    -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    app/src/main/cpp/orange_bridge.c \
    -o "$WORK/apk/lib/$ABI/liborange.so" -ldl -llog
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$WORK/apk/lib/$ABI/liborange.so" || true

  echo "=== Multijugador local (mGBA nativo estático) $ABI ==="
  cmake -S "$WORK/mgba" -B "$WORK/mgba-mp-$ABI-api24" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-24 \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384" \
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
  cmake --build "$WORK/mgba-mp-$ABI-api24" -j"$(nproc)" --target mgba
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" \
    --target="$TRIPLE" -O3 -DNDEBUG -DCOLOR_16_BIT -DCOLOR_5_6_5 \
    -DBUILD_STATIC -DENABLE_DIRECTORIES -DENABLE_VFS -DENABLE_VFS_FD -DM_CORE_GB -DM_CORE_GBA -DUSE_PTHREADS \
    -ffunction-sections -fdata-sections -fvisibility=hidden \
    -fPIC -shared -Wl,--gc-sections -Wl,-z,max-page-size=16384 \
    -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    -I"$WORK/mgba/include" -I"$WORK/mgba-mp-$ABI-api24/include" \
    app/src/main/cpp/orange_mp.c \
    "$WORK/mgba-mp-$ABI-api24/libmgba.a" \
    -o "$WORK/apk/lib/$ABI/liborangemp.so" -lm -llog
  "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$WORK/apk/lib/$ABI/liborangemp.so" || true
done

# Dependencias Java para importar 7z/RAR (versiones y hashes fijados).
DEPS="$WORK/deps"
mkdir -p "$DEPS"
download_dep() {
  local url="$1" file="$2" sha="$3"
  if [ ! -f "$DEPS/$file" ]; then curl -fsSL "$url" -o "$DEPS/$file"; fi
  echo "$sha  $DEPS/$file" | sha256sum -c - > /dev/null
}
download_dep "https://repo1.maven.org/maven2/org/apache/commons/commons-compress/1.28.0/commons-compress-1.28.0.jar" commons-compress-1.28.0.jar e1522945218456f3649a39bc4afd70ce4bd466221519dba7d378f2141a4642ca
download_dep "https://repo1.maven.org/maven2/org/tukaani/xz/1.10/xz-1.10.jar" xz-1.10.jar 95c63c1a55b22dd6453890a419cc1a640f790bbf7d8ae82db1e30aefefb08888
download_dep "https://repo1.maven.org/maven2/org/apache/commons/commons-lang3/3.18.0/commons-lang3-3.18.0.jar" commons-lang3-3.18.0.jar 4eeeae8d20c078abb64b015ec158add383ac581571cddc45c68f0c9ae0230720
download_dep "https://repo1.maven.org/maven2/commons-io/commons-io/2.20.0/commons-io-2.20.0.jar" commons-io-2.20.0.jar df90bba0fe3cb586b7f164e78fe8f8f4da3f2dd5c27fa645f888100ccc25dd72
download_dep "https://repo1.maven.org/maven2/commons-codec/commons-codec/1.19.0/commons-codec-1.19.0.jar" commons-codec-1.19.0.jar 5c3881e4f556855e9c532927ee0c9dfde94cc66760d5805c031a59887070af5f
download_dep "https://repo1.maven.org/maven2/com/github/junrar/junrar/8.1.2/junrar-8.1.2.jar" junrar-8.1.2.jar 6f8204a7fa257af3fb127d0d71176bc5f55d9a572fc576d02d67bf79def19b15
download_dep "https://repo1.maven.org/maven2/org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.jar" slf4j-api-2.0.17.jar 7b751d952061954d5abfed7181c1f645d336091b679891591d63329c622eb832
# Lua real en caja de arena (LuaJ 3.0.1, MIT)
download_dep "https://repo1.maven.org/maven2/org/luaj/luaj-jse/3.0.1/luaj-jse-3.0.1.jar" luaj-jse-3.0.1.jar 9b1f0a3e8f68427c6d74c2bf00ae0e6dbfce35994d3001fed4cef6ecda50be55
DEPS_CP=$(printf '%s:' "$DEPS"/*.jar); DEPS_CP=${DEPS_CP%:}

# 2) Recursos + manifiesto (limpio: clases/R viejos no deben quedar en el APK)
rm -rf "$WORK/classes" "$WORK/gen"
BT="$ANDROID_HOME/build-tools/35.0.0"
PLATFORM="$ANDROID_HOME/platforms/android-35/android.jar"
"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/res.zip"
"$BT/aapt2" link -o "$WORK/unsigned.apk" -I "$PLATFORM" \
  --manifest app/src/main/AndroidManifest.xml -A app/src/main/assets "$WORK/res.zip" \
  --java "$WORK/gen" --min-sdk-version 24 --target-sdk-version 35

# 3) Java -> dex
mkdir -p "$WORK/classes"
find app/src/main/java "$WORK/gen" -name '*.java' > "$WORK/sources.txt"
javac -encoding UTF-8 -source 17 -target 17 -cp "$PLATFORM:$DEPS_CP" -d "$WORK/classes" @"$WORK/sources.txt"
# R8 (viene con cmdline-tools) recorta el código no usado de las librerías
# sin ofuscar: dex mucho más chico, arranque más rápido y sin referencias
# java.time/java.nio.file de métodos no usados (Android 7 no los tiene).
# Sin R8 se usa d8 --release como antes.
R8_JAR=""
for cand in "$ANDROID_HOME/cmdline-tools/latest/lib/r8.jar" \
            "$ANDROID_HOME/../cmdline-tools/latest/lib/r8.jar" \
            "${ANDROID_SDK_ROOT:-}/cmdline-tools/latest/lib/r8.jar"; do
  if [ -f "$cand" ]; then R8_JAR="$cand"; break; fi
done
if [ -n "$R8_JAR" ]; then
  echo "Dex con R8 (recorte sin ofuscar): $R8_JAR"
  rm -f "$WORK/classes.dex" "$WORK/r8-out.zip"
  java -cp "$R8_JAR" com.android.tools.r8.R8 --release --min-api 24 \
    --lib "$PLATFORM" --pg-conf app/proguard-rules.pro \
    --output "$WORK/r8-out.zip" \
    $(find "$WORK/classes" -name '*.class') "$DEPS"/*.jar
  # Solo classes.dex: los recursos META-INF de las librerías no van al APK.
  python3 - "$WORK/r8-out.zip" "$WORK/classes.dex" <<'PYEOF'
import sys, zipfile
src = zipfile.ZipFile(sys.argv[1])
open(sys.argv[2], 'wb').write(src.read('classes.dex'))
print("classes.dex recortado:", len(src.read('classes.dex')), "bytes")
PYEOF
else
  echo "Sin R8: dex con d8 --release"
  "$BT/d8" --release --lib "$PLATFORM" --min-api 24 --output "$WORK" $(find "$WORK/classes" -name '*.class') "$DEPS"/*.jar
fi
# Guardia Android 7: LocalDate (API 26) no debe volver al dex.
python3 - "$WORK/classes.dex" <<'PYEOF'
import sys
dex = open(sys.argv[1], 'rb').read()
assert b'Ljava/time/LocalDate;' not in dex, "java.time.LocalDate en el dex: rompe Android 7"
print("Sin java.time.LocalDate en el dex (Android 7 OK)")
PYEOF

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
python3 - "$OUT" $ABIS <<'PYEOF'
import sys, zipfile
apk, abis = sys.argv[1], sys.argv[2:]
z = zipfile.ZipFile(apk)
for abi in abis:
    for lib in ("libmgba.so", "liborange.so", "liborangemp.so"):
        name = f"lib/{abi}/{lib}"
        assert name in z.namelist(), f"Falta {name} en el APK universal"
print("Arquitecturas en APK:", ", ".join(abis))
PYEOF
ls -lh "$OUT"
echo "APK listo: $OUT"
