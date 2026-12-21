package com.zakponeck.orangegba;

import android.content.Context;
import android.content.SharedPreferences;

public class Prefs {
    public static final String[] TEMAS = {"Naranja", "Oscuro", "AMOLED", "Azul", "Morado", "Verde"};
    public static final int[] TEMA_FONDO = {0xFF1A120B, 0xFF141414, 0xFF000000, 0xFF0B1626, 0xFF1B0F2A, 0xFF0B2016};
    public static final int[] TEMA_ACENTO = {0xFFFF7A00, 0xFFFF7A00, 0xFFFF7A00, 0xFF2196F3, 0xFF9C27B0, 0xFF00C853};
    public static final String[] ESTILOS_BOTON = {"Clásico naranja", "Cristal", "Neón", "Retro gris", "Burbuja", "Minimalista"};
    public static final String[] VISTAS = {"Cuadrícula carátulas", "Lista", "Cuadrícula grande"};

    private final SharedPreferences sp;
    public Prefs(Context c) { sp = c.getSharedPreferences("orange", Context.MODE_PRIVATE); }
    public int tema() { return clamp(sp.getInt("tema", 0), TEMAS.length); }
    public int estiloBoton() { return clamp(sp.getInt("estiloBoton", 0), ESTILOS_BOTON.length); }
    public int vista() { return clamp(sp.getInt("vista", 0), VISTAS.length); }
    public int opacidad() { return sp.getInt("opacidad", 85); }       // 30..100
    public int tamanoBotones() { return sp.getInt("tamano", 100); }   // 70..140
    public boolean vibracion() { return sp.getBoolean("vibracion", true); }
    public boolean sonido() { return sp.getBoolean("sonido", true); }
    public boolean filtroSuave() { return sp.getBoolean("filtro", false); }
    public void set(String k, int v) { sp.edit().putInt(k, v).apply(); }
    public void set(String k, boolean v) { sp.edit().putBoolean(k, v).apply(); }
    private static int clamp(int v, int n) { return Math.max(0, Math.min(n - 1, v)); }
}
