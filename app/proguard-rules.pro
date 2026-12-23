# Orange GBA: recorte R8 sin ofuscar ni optimizar agresivo.
# Se conserva toda la app; de las librerías (Commons Compress, Junrar, XZ…)
# solo queda el código alcanzable, así el dex baja de ~3.4 MB a ~0.7 MB y
# desaparecen referencias a APIs nuevas (java.time/java.nio.file) de métodos
# no usados que en Android 7 (API 24) no existen.
-dontobfuscate
-dontoptimize
-dontwarn **
-keep class com.zakponeck.orangegba.** { *; }
# OCR interno ML Kit: registrars descubiertos por manifiesto/reflexión,
# SafeParcelable CREATOR y puntos de entrada Dynamite de Play Services.
-keepattributes RuntimeVisible*Annotation*
-keep class com.google.mlkit.** { *; }
-keep class com.google.firebase.components.** { *; }
-keep class com.google.android.datatransport.** { *; }
-keep class com.google.android.odml.** { *; }
-keep @com.google.android.gms.common.util.DynamiteApi public class * {
  public <fields>;
  public <methods>;
}
-keepclassmembers class * implements android.os.Parcelable {
  public static final *** CREATOR;
}
-keepclassmembers public class com.google.android.gms.common.internal.safeparcel.SafeParcelable {
  public static final *** NULL;
}
-keep class com.google.android.gms.common.internal.ReflectedParcelable
-keepnames class * implements com.google.android.gms.common.internal.ReflectedParcelable
-keepclasseswithmembernames class * {
    native <methods>;
}
