package com.zakponeck.orangegba;

import android.content.Context;
import android.content.SharedPreferences;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.ByteBuffer;
import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public class Prefs {
    private static final String WEBDAV_PASS = "webdavPass";
    private static final String WEBDAV_PASS_ENCRYPTED = "webdavPassEncrypted";
    private static final String KEY_ALIAS = "orange-gba-webdav";
    public static final String[] TEMAS = {"Naranja", "Oscuro", "AMOLED", "Azul", "Morado", "Verde"};
    public static final int[] TEMA_FONDO = {0xFF1A120B, 0xFF141414, 0xFF000000, 0xFF0B1626, 0xFF1B0F2A, 0xFF0B2016};
    public static final int[] TEMA_ACENTO = {0xFFFF7A00, 0xFFFF7A00, 0xFFFF7A00, 0xFF2196F3, 0xFF9C27B0, 0xFF00C853};
    public static final String[] ESTILOS_BOTON = {"Clásico naranja", "Cristal", "Neón", "Retro gris", "Burbuja", "Minimalista", "GBA original índigo", "DS plata", "Redondos NES+SNES"};
    public static final String[] COLORES_BOTON = {"Automático del estilo", "Naranja", "Azul", "Morado", "Verde", "Rosa", "Gris plata", "Negro"};
    public static final int[] COLOR_BOTON_VALOR = {0, 0xFFFF7A00, 0xFF2196F3, 0xFF9C27B0, 0xFF00C853, 0xFFE91E63, 0xFFB0BEC5, 0xFF212121};
    public static final String[] FORMAS_BOTON = {"Automática", "Redonda", "Cuadrada redondeada", "Cuadrada", "Píldora"};
    public static final String[] PALANCA = {"Apagada", "Reemplaza la cruceta", "Extra junto a la cruceta"};
    public static final String[] VISTAS = {"Cuadrícula carátulas", "Lista", "Cuadrícula grande"};
    public static final String[] FILTROS = {"Ninguno", "Suave", "LCD", "CRT", "Colores vivos", "Píxel perfecto", "CRT suave", "LCD rejilla", "Scanlines", "Saturado cine"};
    public static final String[] ORDENES = {"Favoritos y nombre", "Nombre A-Z", "Nombre Z-A", "Recientes", "Más jugados", "Tiempo jugado", "Tamaño"};
    public static final String[] PALETAS_GB = {"Grayscale", "DMG Green", "GB Pocket", "GB Light", "GBC Green →", "GBC Blue ←", "GBC Red ↑A", "GBC Gray ←B", "SGB 1-A", "SGB 2-A", "SGB 3-A", "SGB 4-A"};
    public static final String[] CORRECCION_COLOR = {"OFF", "Auto", "GBA", "GBC"};
    public static final String[] CORRECCION_COLOR_ETIQUETA = {"Desactivada", "Automática", "Game Boy Advance", "Game Boy Color"};
    // v1.33: opciones de audio y compatibilidad de mGBA.
    public static final String[] AUDIO_FILTRO = {"disabled", "enabled"};
    public static final String[] AUDIO_FILTRO_ETIQUETA = {"Desactivado (nítido)", "Suave tipo consola real"};
    public static final String[] IDLE = {"Remove Known", "Detect and Remove", "Don't Remove"};
    public static final String[] IDLE_ETIQUETA = {"Equilibrado (recomendado)", "Más velocidad (detecta bucles)", "Máxima compatibilidad"};
    public static final String[] SOLAR = {"sensor", "0", "2", "4", "6", "8", "10"};
    public static final String[] SOLAR_ETIQUETA = {"Sensor de luz del teléfono", "0 · oscuro", "2", "4", "6", "8", "10 · sol fuerte"};
    public static final String[] BIBLIOTECA = {"Todos", "Favoritos", "Recientes", "Más jugados", "Sin jugar", "Con partida"};
    public static final String[] MARCOS = {"Sin relleno", "Ambiental del juego", "Consola clásica", "Neón oscuro", "Retro gris", "Degradado naranja", "Degradado azul", "Arcoíris suave", "3D cristal"};
    public static final String[] TAMANOS_BOTONES = {"Chico", "Mediano", "Grande", "Muy grande"};
    public static final int[] TAMANO_BOTONES_VALOR = {80, 100, 125, 150};
    public static final String[] ESCALA_PANTALLA = {"Original (con bandas)", "Estirar a pantalla completa", "Recortar y llenar"};
    // v1.41: resolución de PRESENTACIÓN. El núcleo sigue dibujando 240x160
    // (GBA) / 160x144 (GB/GBC); 480p/720p/1080p solo reescalan ese cuadro
    // ya dibujado con suavizado bilineal. No es render interno HD.
    public static final String[] RESOLUCIONES = {"Original · píxel perfecto (sin suavizar)", "480p suave (bilineal)", "720p suave (bilineal)", "1080p suave (bilineal)"};
    public static final int[] RESOLUCION_ALTO = {0, 480, 720, 1080};
    public static final String[] RENDIMIENTO = {"Equilibrado", "Rendimiento", "Ahorro batería"};
    public static final String[] ORIENTACIONES = {"Horizontal", "Vertical (GBA SP)", "Automática (sensor)"};
    public static final String[] CARCASAS_HORIZONTAL = {"Consola Orange", "Clásica morada", "Neón oscuro", "Retro gris", "Cristal azul", "3D Orange cristal", "3D Neón carbono", "3D Retro crema", "Sin carcasa"};
    // Consola para juegos GB/GBC: etiqueta visible y valor de la opción mgba_gb_model del núcleo mGBA.
    public static final String[] MODELOS_GB = {"Automática (según el juego)", "Game Boy (original)", "Game Boy Color", "Game Boy Advance", "Super Game Boy"};
    public static final String[] MODELOS_GB_VALOR = {"Autodetect", "Game Boy", "Game Boy Color", "Game Boy Advance", "Super Game Boy"};

    private final SharedPreferences sp;
    public Prefs(Context c) {
        sp = c.getSharedPreferences("orange", Context.MODE_PRIVATE);
        // v1.28: skins 3D insertadas antes de "Sin carcasa" (5 -> 8).
        if (!sp.getBoolean("migracionCarcasa3d", false)) {
            SharedPreferences.Editor e = sp.edit();
            if (sp.getInt("carcasaHorizontal", 0) == 5) e.putInt("carcasaHorizontal", 8);
            e.putBoolean("migracionCarcasa3d", true).apply();
        }
        migrateWebdavPassword();
    }
    public int tema() { return clamp(sp.getInt("tema", 0), TEMAS.length); }
    public int estiloBoton() { return clamp(sp.getInt("estiloBoton", 0), ESTILOS_BOTON.length); }
    public int colorBoton() { return clamp(sp.getInt("colorBoton", 0), COLORES_BOTON.length); }
    public int formaBoton() { return clamp(sp.getInt("formaBoton", 0), FORMAS_BOTON.length); }
    public int palanca() { return clamp(sp.getInt("palanca", 0), PALANCA.length); }
    public int vista() { return clamp(sp.getInt("vista", 0), VISTAS.length); }
    public int opacidad() { return Math.max(20, Math.min(100, sp.getInt("opacidad", 85))); }
    public int tamanoBotones() { return Math.max(60, Math.min(160, sp.getInt("tamano", 100))); }
    public int tamanoPreset() { int t=tamanoBotones(); return t<=90?0:t<=112?1:t<=137?2:3; }
    public int escalaPantalla() { return clamp(sp.getInt("escalaPantalla", 0), ESCALA_PANTALLA.length); }
    public int resolucionPresentacion() { return clamp(sp.getInt("resolucionPresentacion", 0), RESOLUCIONES.length); }
    public boolean escaneoAutomatico() { return sp.getBoolean("escaneoAutomatico", true); }
    public float escalaBoton(String id) { return Math.max(0.5f, Math.min(2.5f, sp.getFloat("bscale:" + id, 1f))); }
    public boolean vibracion() { return sp.getBoolean("vibracion", true); }
    public boolean sonido() { return sp.getBoolean("sonido", true); }
    public boolean filtroSuave() { return sp.getBoolean("filtro", false); }
    public int filtroPantalla() { return clamp(sp.getInt("filtroPantalla", filtroSuave() ? 1 : 0), FILTROS.length); }
    public int biblioteca() { return clamp(sp.getInt("biblioteca", 0), BIBLIOTECA.length); }
    public boolean turboA() { return sp.getBoolean("turboA", false); }
    public boolean turboB() { return sp.getBoolean("turboB", false); }
    /** Volumen propio por juego (0-100) y silencio, sin tocar el volumen del teléfono. */
    public int volumenJuego(String rom) { return Math.max(0, Math.min(100, sp.getInt("vol:" + rom, 100))); }
    public boolean silencioJuego(String rom) { return sp.getBoolean("mute:" + rom, false); }
    /** Máscara libretro de botones con turbo; migra el turbo A/B anterior. */
    public int turboMascara() {
        if (sp.contains("turboMascara")) return sp.getInt("turboMascara", 0);
        int mask = 0;
        if (turboA()) mask |= 1 << 8;  // Native.A
        if (turboB()) mask |= 1 << 0;  // Native.B
        return mask;
    }
    /** Cada cuántos frames alterna el turbo: 2 rapidísimo, 6 suave. */
    public int turboPeriodo() { return Math.max(2, Math.min(6, sp.getInt("turboPeriodo", 2))); }
    /** Carátulas online: apagado por defecto; solo busca si Brandon lo activa. */
    public boolean caratulasOnline() { return sp.getBoolean("caratulasOnline", false); }
    public boolean biosPropio() { return sp.getBoolean("biosPropio", false); }
    public boolean biosSaltarIntro() { return sp.getBoolean("biosSaltarIntro", false); }
    public boolean macros() { return sp.getBoolean("macros", true); }
    public int marco() { return clamp(sp.getInt("marco", 1), MARCOS.length); }
    public int orientacion() { return clamp(sp.getInt("orientacion", 0), ORIENTACIONES.length); }
    public int carcasaHorizontal() { return clamp(sp.getInt("carcasaHorizontal", 0), CARCASAS_HORIZONTAL.length); }
    public int rendimiento() { return clamp(sp.getInt("rendimiento", 0), RENDIMIENTO.length); }
    public boolean perfilPorJuego() { return sp.getBoolean("perfilPorJuego", false); }
    /** Guardar estado automático al salir/cerrar y cargarlo al abrir el juego. */
    public boolean estadoAutomatico() { return sp.getBoolean("estadoAutomatico", true); }
    public int modeloGb() { return clamp(sp.getInt("modeloGb", 0), MODELOS_GB.length); }
    public int orden() { return clamp(sp.getInt("orden", 0), ORDENES.length); }
    public int paletaGb() { return clamp(sp.getInt("paletaGb", 0), PALETAS_GB.length); }
    public int correccionColor() { return clamp(sp.getInt("correccionColor", 0), CORRECCION_COLOR.length); }
    public int audioFiltro() { return clamp(sp.getInt("audioFiltro", 0), AUDIO_FILTRO.length); }
    public int idleOpt() { return clamp(sp.getInt("idleOpt", 0), IDLE.length); }
    public boolean bordesSgb() { return sp.getBoolean("bordesSgb", true); }
    public boolean direccionesOpuestas() { return sp.getBoolean("direccionesOpuestas", false); }
    public int solar() { return clamp(sp.getInt("solar", 0), SOLAR.length); }
    public boolean sensores() { return sp.getBoolean("sensores", true); }
    public boolean rumble() { return sp.getBoolean("rumble", true); }
    public int gamepadKey(String accion, int def) { return sp.getInt("pad:" + accion, def); }
    public String coleccion(String rom) { return sp.getString("col:" + rom, ""); }
    public String etiquetas(String rom) { return sp.getString("tags:" + rom, ""); }
    public boolean opcion(String k, boolean def) { return sp.getString(k, def ? "1" : "0").equals("1"); }
    public long segundos(String rom) { return sp.getLong("secs:" + rom, 0); }
    public boolean favorito(String rom) { return sp.getBoolean("fav:" + rom, false); }
    public long ultimo(String rom) { return sp.getLong("last:" + rom, 0); }
    public int veces(String rom) { return sp.getInt("plays:" + rom, 0); }
    /** Botón oculto botón por botón (v1.40); misma clave que posición/tamaño. */
    public boolean oculto(String id) { return sp.getBoolean("bhide:" + id, false); }
    public float posX(String id, float def) { return Math.max(0f, Math.min(1f, sp.getFloat("posx:" + id, def))); }
    public float posY(String id, float def) { return Math.max(0f, Math.min(1f, sp.getFloat("posy:" + id, def))); }
    /**
     * Al renombrar una ROM, sus datos (favorito, colección, tiempo, trucos y
     * posiciones por juego) se mueven al nombre nuevo para no perderlos.
     */
    public void renombrarRom(String viejo, String nuevo) {
        if (viejo == null || nuevo == null || viejo.equals(nuevo)) return;
        String[] prefijos = {"fav:", "col:", "secs:", "last:", "plays:", "cheats:", "tags:", "enc:", "check:", "hackBase:", "hackVer:", "perf:", "vol:", "mute:"};
        String[] prefijosPos = {"posx:", "posy:", "bscale:", "bhide:"};
        android.content.SharedPreferences.Editor e = sp.edit();
        for (java.util.Map.Entry<String, ?> en : sp.getAll().entrySet()) {
            String k = en.getKey(), destino = null;
            for (String p : prefijos) if (k.equals(p + viejo)) destino = p + nuevo;
            for (String p : prefijosPos)
                if (k.startsWith(p + viejo + ":")) destino = p + nuevo + k.substring(p.length() + viejo.length());
            if (destino == null) continue;
            Object v = en.getValue();
            if (v instanceof Boolean) e.putBoolean(destino, (Boolean) v);
            else if (v instanceof Integer) e.putInt(destino, (Integer) v);
            else if (v instanceof Long) e.putLong(destino, (Long) v);
            else if (v instanceof Float) e.putFloat(destino, (Float) v);
            else if (v instanceof String) e.putString(destino, (String) v);
            e.remove(k);
        }
        e.apply();
    }
    public String texto(String k, String def) {
        if (WEBDAV_PASS.equals(k)) return webdavPassword(def);
        return sp.getString(k, def);
    }
    public void set(String k, long v) { sp.edit().putLong(k, v).apply(); }
    public void set(String k, float v) { sp.edit().putFloat(k, v).apply(); }
    public void set(String k, String v) {
        if (WEBDAV_PASS.equals(k)) { setWebdavPassword(v); return; }
        sp.edit().putString(k, v).apply();
    }
    public void borrarPosiciones() {
        android.content.SharedPreferences.Editor e = sp.edit();
        for (String k : sp.getAll().keySet()) if (k.startsWith("posx:") || k.startsWith("posy:") || k.startsWith("bscale:") || k.startsWith("bhide:")) e.remove(k);
        e.apply();
    }
    public void set(String k, int v) { sp.edit().putInt(k, v).apply(); }
    public void set(String k, boolean v) { sp.edit().putBoolean(k, v).apply(); }
    private static int clamp(int v, int n) { return Math.max(0, Math.min(n - 1, v)); }

    private void migrateWebdavPassword() {
        if (sp.contains(WEBDAV_PASS) && !sp.contains(WEBDAV_PASS_ENCRYPTED)) {
            String old = sp.getString(WEBDAV_PASS, "");
            if (setWebdavPassword(old)) sp.edit().remove(WEBDAV_PASS).apply();
        }
    }

    private String webdavPassword(String def) {
        String encoded = sp.getString(WEBDAV_PASS_ENCRYPTED, "");
        if (encoded.isEmpty()) return def;
        try {
            byte[] all = Base64.decode(encoded, Base64.NO_WRAP);
            ByteBuffer b = ByteBuffer.wrap(all);
            byte[] iv = new byte[b.getInt()]; b.get(iv);
            byte[] cipherText = new byte[b.remaining()]; b.get(cipherText);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getKey(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(cipherText), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception ignored) { return def; }
    }

    private boolean setWebdavPassword(String value) {
        try {
            byte[] iv = new byte[12]; new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, getKey(), new GCMParameterSpec(128, iv));
            byte[] encrypted = cipher.doFinal(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            ByteBuffer b = ByteBuffer.allocate(4 + iv.length + encrypted.length);
            b.putInt(iv.length).put(iv).put(encrypted);
            sp.edit().putString(WEBDAV_PASS_ENCRYPTED,
                    Base64.encodeToString(b.array(), Base64.NO_WRAP)).apply();
            return true;
        } catch (Exception ignored) { return false; }
    }

    private SecretKey getKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return gen.generateKey();
    }
}
