# Orange GBA: recorte R8 sin ofuscar ni optimizar agresivo.
# Se conserva toda la app; de las librerías (Commons Compress, Junrar, XZ…)
# solo queda el código alcanzable, así el dex baja de ~3.4 MB a ~0.7 MB y
# desaparecen referencias a APIs nuevas (java.time/java.nio.file) de métodos
# no usados que en Android 7 (API 24) no existen.
-dontobfuscate
-dontoptimize
-dontwarn **
-keep class com.zakponeck.orangegba.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
