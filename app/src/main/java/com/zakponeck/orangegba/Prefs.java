package com.zakponeck.orangegba;

import android.content.Context;
import android.content.SharedPreferences;

public class Prefs {
    public static final String[] TEMAS = {"Naranja", "Oscuro", "AMOLED", "Azul", "Morado", "Verde"};
    public static final int[] TEMA_FONDO = {0xFF1A120B, 0xFF141414, 0xFF000000, 0xFF0B1626, 0xFF1B0F2A, 0xFF0B2016};
    public static final int[] TEMA_ACENTO = {0xFFFF7A00, 0xFFFF7A00, 0xFFFF7A00, 0xFF2196F3, 0xFF9C27B0, 0xFF00C853};
    public static final String[] ESTILOS_BOTON = {"Clásico naranja", "Cristal", "Neón", "Retro gris", "Burbuja", "Minimalista"};
    public static final String[] VISTAS = {"Cuadrícula carátulas", "Lista", "Cuadrícula grande"};
    public static final String[] FILTROS = {"Ninguno", "Suave", "LCD", "CRT", "Colores vivos"};
    public static final String[] BIBLIOTECA = {"Todos", "Favoritos", "Recientes", "Más jugados"};
    public static final String[] MARCOS = {"Sin relleno", "Ambiental del juego", "Consola clásica", "Neón oscuro", "Retro gris", "Degradado naranja", "Degradado azul", "Arcoíris suave"};
    public static final String[] TAMANOS_BOTONES = {"Chico", "Mediano", "Grande"};
    public static final int[] TAMANO_BOTONES_VALOR = {80, 100, 125};
    public static final String[] ESCALA_PANTALLA = {"Original (con bandas)", "Estirar a pantalla completa", "Recortar y llenar"};
    public static final String[] RENDIMIENTO = {"Equilibrado", "Rendimiento", "Ahorro batería"};
    public static final String[] ORIENTACIONES = {"Horizontal", "Vertical (GBA SP)", "Automática (sensor)"};
    public static final String[] CARCASAS_HORIZONTAL = {"Consola Orange", "Clásica morada", "Neón oscuro", "Retro gris", "Cristal azul", "Sin carcasa"};
    // Consola para juegos GB/GBC: etiqueta visible y valor de la opción mgba_gb_model del núcleo mGBA.
    public static final String[] MODELOS_GB = {"Automática (según el juego)", "Game Boy (original)", "Game Boy Color", "Game Boy Advance", "Super Game Boy"};
    public static final String[] MODELOS_GB_VALOR = {"Autodetect", "Game Boy", "Game Boy Color", "Game Boy Advance", "Super Game Boy"};

    private final SharedPreferences sp;
    public Prefs(Context c) { sp = c.getSharedPreferences("orange", Context.MODE_PRIVATE); }
    public int tema() { return clamp(sp.getInt("tema", 0), TEMAS.length); }
    public int estiloBoton() { return clamp(sp.getInt("estiloBoton", 0), ESTILOS_BOTON.length); }
    public int vista() { return clamp(sp.getInt("vista", 0), VISTAS.length); }
    public int opacidad() { return sp.getInt("opacidad", 85); }       // 30..100
    public int tamanoBotones() { return sp.getInt("tamano", 100); }   // 70..140
    public int tamanoPreset() { int t=tamanoBotones(); return t<=90?0:t>=115?2:1; }
    public int escalaPantalla() { return clamp(sp.getInt("escalaPantalla", 0), ESCALA_PANTALLA.length); }
    public boolean escaneoAutomatico() { return sp.getBoolean("escaneoAutomatico", true); }
    public float escalaBoton(String id) { return Math.max(0.6f, Math.min(1.8f, sp.getFloat("bscale:" + id, 1f))); }
    public boolean vibracion() { return sp.getBoolean("vibracion", true); }
    public boolean sonido() { return sp.getBoolean("sonido", true); }
    public boolean filtroSuave() { return sp.getBoolean("filtro", false); }
    public int filtroPantalla() { return clamp(sp.getInt("filtroPantalla", filtroSuave() ? 1 : 0), FILTROS.length); }
    public int biblioteca() { return clamp(sp.getInt("biblioteca", 0), BIBLIOTECA.length); }
    public boolean turboA() { return sp.getBoolean("turboA", false); }
    public boolean turboB() { return sp.getBoolean("turboB", false); }
    public boolean macros() { return sp.getBoolean("macros", true); }
    public int marco() { return clamp(sp.getInt("marco", 1), MARCOS.length); }
    public int orientacion() { return clamp(sp.getInt("orientacion", 0), ORIENTACIONES.length); }
    public int carcasaHorizontal() { return clamp(sp.getInt("carcasaHorizontal", 0), CARCASAS_HORIZONTAL.length); }
    public int rendimiento() { return clamp(sp.getInt("rendimiento", 0), RENDIMIENTO.length); }
    public boolean perfilPorJuego() { return sp.getBoolean("perfilPorJuego", false); }
    /** Guardar estado automático al salir/cerrar y cargarlo al abrir el juego. */
    public boolean estadoAutomatico() { return sp.getBoolean("estadoAutomatico", true); }
    public int modeloGb() { return clamp(sp.getInt("modeloGb", 0), MODELOS_GB.length); }
    public String coleccion(String rom) { return sp.getString("col:" + rom, ""); }
    public long segundos(String rom) { return sp.getLong("secs:" + rom, 0); }
    public boolean favorito(String rom) { return sp.getBoolean("fav:" + rom, false); }
    public long ultimo(String rom) { return sp.getLong("last:" + rom, 0); }
    public int veces(String rom) { return sp.getInt("plays:" + rom, 0); }
    public float posX(String id, float def) { return sp.getFloat("posx:" + id, def); }
    public float posY(String id, float def) { return sp.getFloat("posy:" + id, def); }
    public String texto(String k, String def) { return sp.getString(k, def); }
    public void set(String k, long v) { sp.edit().putLong(k, v).apply(); }
    public void set(String k, float v) { sp.edit().putFloat(k, v).apply(); }
    public void set(String k, String v) { sp.edit().putString(k, v).apply(); }
    public void borrarPosiciones() {
        android.content.SharedPreferences.Editor e = sp.edit();
        for (String k : sp.getAll().keySet()) if (k.startsWith("posx:") || k.startsWith("posy:") || k.startsWith("bscale:")) e.remove(k);
        e.apply();
    }
    public void set(String k, int v) { sp.edit().putInt(k, v).apply(); }
    public void set(String k, boolean v) { sp.edit().putBoolean(k, v).apply(); }
    private static int clamp(int v, int n) { return Math.max(0, Math.min(n - 1, v)); }
}
