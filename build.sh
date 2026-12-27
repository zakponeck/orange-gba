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

# Comprobación ligera del bridge nativo: no requiere NDK ni SDK Android.
# Detecta, entre otras regresiones, usos de stdio sin su declaración visible.
if [ "${SKIP_NATIVE_SYNTAX_CHECK:-0}" != 1 ]; then
  NATIVE_CC="${NATIVE_CC:-$(command -v clang || command -v cc || true)}"
  JNI_INCLUDE="${JAVA_HOME:-}/include"
  if [ ! -f "$JNI_INCLUDE/jni.h" ]; then
    JNI_INCLUDE=""
    for candidate in /usr/lib/jvm/*/include; do
      if [ -f "$candidate/jni.h" ]; then JNI_INCLUDE="$candidate"; break; fi
    done
  fi
  if [ -n "$NATIVE_CC" ] && [ -f "$JNI_INCLUDE/jni.h" ]; then
    JNI_PLATFORM_INCLUDE="$JNI_INCLUDE/linux"
    if [ ! -d "$JNI_PLATFORM_INCLUDE" ]; then JNI_PLATFORM_INCLUDE="$JNI_INCLUDE"; fi
    "$NATIVE_CC" -std=c11 -fsyntax-only -Werror=implicit-function-declaration \
      -I"$JNI_INCLUDE" -I"$JNI_PLATFORM_INCLUDE" app/src/main/cpp/orange_bridge.c
    echo "Comprobación de sintaxis del bridge nativo: OK ($NATIVE_CC)"
  else
    echo "Aviso: se omite la comprobación de sintaxis del bridge (compiler/JNI no disponibles)" >&2
  fi
fi

# Pruebas JVM de lógica que puede dañar partidas (parches/.sav/checksum).
if [ -f tests/SafeLogicTest.java ]; then
  TEST_OUT="$(mktemp -d)"
  javac -encoding UTF-8 -d "$TEST_OUT" \
    app/src/main/java/com/zakponeck/orangegba/SafeLogic.java \
    app/src/main/java/com/zakponeck/orangegba/BackupPolicy.java \
    app/src/main/java/com/zakponeck/orangegba/SafeFileOps.java \
    app/src/main/java/com/zakponeck/orangegba/RomPresentation.java \
    app/src/main/java/com/zakponeck/orangegba/RomRef.java \
    app/src/main/java/com/zakponeck/orangegba/ZipIndex.java \
    app/src/main/java/com/zakponeck/orangegba/TapGate.java \
    tests/SafeLogicTest.java
  java -cp "$TEST_OUT" com.zakponeck.orangegba.SafeLogicTest
  rm -rf "$TEST_OUT"
fi

# 1) Núcleo mGBA fijado por commit (licencia MPL-2.0, ver docs/LICENCIAS.md)
if [ ! -d "$WORK/mgba/.git" ]; then
  git clone https://github.com/libretro/mgba.git "$WORK/mgba"
fi
git -C "$WORK/mgba" fetch --depth 1 origin "$MGBA_COMMIT" || true
git -C "$WORK/mgba" checkout -q "$MGBA_COMMIT"
# Parche propio: retro_get_memory_size(SYSTEM_RAM) devolvía GB_SIZE_WORKING_RAM
# (32 KB) también en GBA, así que Lua/RA solo veían el inicio de EWRAM.
# En GBA el buffer wram contiene EWRAM (256 KB) + IWRAM (32 KB) seguidos.
python3 - "$WORK/mgba/src/platform/libretro/libretro.c" <<'PYEOF'
import sys
path = sys.argv[1]
src = open(path).read()
old = "\tcase RETRO_MEMORY_SYSTEM_RAM:\n\t\treturn GB_SIZE_WORKING_RAM;"
new = ("\tcase RETRO_MEMORY_SYSTEM_RAM:\n"
       "\t\treturn core->platform(core) == mPLATFORM_GBA\n"
       "\t\t\t? (GBA_SIZE_EWRAM + GBA_SIZE_IWRAM) : GB_SIZE_WORKING_RAM;")
if old in src:
    open(path, 'w').write(src.replace(old, new))
    print("Parche SYSTEM_RAM GBA aplicado")
elif "GBA_SIZE_EWRAM + GBA_SIZE_IWRAM" in src:
    print("Parche SYSTEM_RAM GBA ya estaba")
else:
    raise SystemExit("No se encontró el caso SYSTEM_RAM en libretro.c")
PYEOF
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
# OCR interno ML Kit (modelo vía Google Play Services: el APK apenas crece;
# el modelo se descarga una vez por Play Services y luego funciona offline).
# Compilación manual sin Gradle: de cada AAR se extrae classes.jar y las
# entradas de manifiesto equivalentes están en AndroidManifest.xml.
download_aar() {
  local url="$1" file="$2" sha="$3"
  if [ ! -f "$DEPS/$file.aar" ]; then curl -fsSL "$url" -o "$DEPS/$file.aar"; fi
  echo "$sha  $DEPS/$file.aar" | sha256sum -c - > /dev/null
  python3 - "$DEPS/$file.aar" "$DEPS/$file.jar" <<'PYEOF'
import sys, zipfile
src = zipfile.ZipFile(sys.argv[1])
open(sys.argv[2], 'wb').write(src.read('classes.jar'))
PYEOF
}
download_aar "https://maven.google.com/com/google/android/gms/play-services-mlkit-text-recognition/19.0.1/play-services-mlkit-text-recognition-19.0.1.aar" mlkit-text 6b504dc053758407a507883fa9495bcb4c1c2bae8069012ff3a8f70f93bc89d4
download_aar "https://maven.google.com/com/google/android/gms/play-services-mlkit-text-recognition-common/19.1.0/play-services-mlkit-text-recognition-common-19.1.0.aar" mlkit-text-common 3be02b3c3c829476100f01d0ab79f0b4a923da23909d3ac63e486d1a63381c58
download_aar "https://maven.google.com/com/google/android/gms/play-services-base/18.5.0/play-services-base-18.5.0.aar" gms-base 59a5c0c2da12311d75d965ce1f419498536b1a167fb28ff7dfc2dfd9cefa4157
download_aar "https://maven.google.com/com/google/android/gms/play-services-basement/18.4.0/play-services-basement-18.4.0.aar" gms-basement ce5c936fd66814b3602f5c6a5e929911ff973d4b05f6de9996da596bef97cad2
download_aar "https://maven.google.com/com/google/android/gms/play-services-tasks/18.2.0/play-services-tasks-18.2.0.aar" gms-tasks 7f2aaa8f502068eaf54356ca92aec04271d6e7c416c52c45c0d23440fcbd1654
download_aar "https://maven.google.com/com/google/mlkit/common/18.11.0/common-18.11.0.aar" mlkit-common 66408a08dbb2465687ff5dd0c8f6410b56549ce3ecf449d9096f3712282131d0
download_aar "https://maven.google.com/com/google/mlkit/vision-common/17.3.0/vision-common-17.3.0.aar" mlkit-vision-common c0085ca5fba00f11529c0a83b12851ea6c599bbcc8affd927e914b29a743459f
download_aar "https://maven.google.com/com/google/mlkit/vision-interfaces/16.3.0/vision-interfaces-16.3.0.aar" mlkit-vision-interfaces 8f0192a26d01b728a01a15a620d829fff7095822822694438a93127c04cb16fb
download_aar "https://maven.google.com/com/google/android/datatransport/transport-api/2.2.1/transport-api-2.2.1.aar" transport-api e62f73ba1c7f5d15f5d86d8e9a298c42ccd0648e7ce60b9e312f2ecd123b5ed0
download_aar "https://maven.google.com/com/google/android/datatransport/transport-backend-cct/2.3.3/transport-backend-cct-2.3.3.aar" transport-backend b22a14d560a590dc875e902424b29a13a02d1faf297b7c39a9007967ffadccbd
download_aar "https://maven.google.com/com/google/android/datatransport/transport-runtime/2.2.6/transport-runtime-2.2.6.aar" transport-runtime d83ad23c134429691161c92476a3c83df236cd1f8badbfd4f00723b4eccd741c
download_aar "https://maven.google.com/com/google/firebase/firebase-components/18.0.0/firebase-components-18.0.0.aar" firebase-components c7c48a3a80f44a499ebd6473bcfc7dd5a45ef523fabe2414a62515ff3c640972
download_aar "https://maven.google.com/com/google/firebase/firebase-encoders-json/18.0.0/firebase-encoders-json-18.0.0.aar" firebase-encoders-json 80aece7e1ef58957ca2fc1957bc9208ec92a3a9528201331d3c63e3182570f97
download_aar "https://maven.google.com/com/google/android/odml/image/1.0.0-beta1/image-1.0.0-beta1.aar" odml-image 2e71aa31f83a9415277f119de67195726f07d1760e9542c111778c320e3aa1f2
download_aar "https://maven.google.com/androidx/core/core/1.13.1/core-1.13.1.aar" androidx-core 2c27de199535675005553066597a4b20fa1eea7c228ab4ef6b32b5fe39ca1f59
download_aar "https://maven.google.com/androidx/exifinterface/exifinterface/1.3.7/exifinterface-1.3.7.aar" androidx-exifinterface 0e8f1832266c5b0667ad3d3b1098e624e49a09075493a014a7e88af01fd30ad3
download_dep "https://maven.google.com/com/google/firebase/firebase-encoders/17.0.0/firebase-encoders-17.0.0.jar" firebase-encoders.jar 282a5a703f9b7eb56508dde97ea918e95d73318b157050f457f7a86dca750150
download_dep "https://maven.google.com/com/google/firebase/firebase-annotations/16.2.0/firebase-annotations-16.2.0.jar" firebase-annotations.jar 46f6d5dfdd2ccf3c40de897a14bd9779314c3319f44bfd31e7e0a20d935a5e3e
download_dep "https://maven.google.com/androidx/annotation/annotation/1.9.1/annotation-1.9.1.jar" androidx-annotation.jar 38322afa7345c37e29c65ec8852178ae1c26e23096a0634d07a4a3893931f58c
download_dep "https://maven.google.com/androidx/collection/collection-jvm/1.4.2/collection-jvm-1.4.2.jar" androidx-collection.jar 984ce9bd780055eafb8a105aca3f514686bf7b1b6272ec7c645a98ce40fc7db4
download_dep "https://maven.google.com/androidx/lifecycle/lifecycle-common/2.6.2/lifecycle-common-2.6.2.jar" androidx-lifecycle-common.jar f34831b6c71cd844e1d35d1be49d5e79447c5ab856346531b1e8676fda7374b1
download_dep "https://repo1.maven.org/maven2/javax/inject/javax.inject/1/javax.inject-1.jar" javax-inject.jar 91c77044a50c481636c32d916fd89c9118a72195390452c81065080f957de7ff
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
