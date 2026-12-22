package com.zakponeck.orangegba;

import java.nio.ByteBuffer;

public class Native {
    static { System.loadLibrary("orange"); }
    public static native boolean loadCore(String corePath, String systemDir, String saveDir);
    /** Consola para juegos GB/GBC (opción mgba_gb_model de mGBA); llamar antes de loadGame. */
    public static native void setGbModel(String model);
    /** Opción del núcleo mGBA (paleta GB, corrección de color, sensor solar...). */
    public static native void setCoreOption(String key, String value);
    /** Sensores del teléfono para inclinación/giroscopio/luz (ids libretro 0..6). */
    public static native void setSensorValue(int id, float value);
    public static native void setSensorsEnabled(boolean enabled);
    /** Nivel de vibración que pide el cartucho (0..1), para rumble. */
    public static native float rumbleLevel();
    /** Imagen elegida por el usuario como fuente de Game Boy Camera (ARGB). */
    public static native void setCameraFrame(int[] argb, int width, int height);
    public static native boolean loadGame(String romPath);
    public static native void runFrame();
    /** Devuelve ancho | (alto << 16); escribe RGB565 en el buffer directo. */
    public static native int copyFrame(ByteBuffer buffer);
    public static native int drainAudio(short[] out);
    public static native void setButton(int id, boolean pressed);
    public static native void reset();
    public static native byte[] serialize();
    public static native boolean unserialize(byte[] data);
    public static native byte[] getSaveRam();
    public static native void setSaveRam(byte[] data);
    public static native void unload();
    public static native boolean setCheat(int index, boolean enabled, String code);
    public static native void resetCheats();
    /** Byte de RAM del sistema o -1 (Lua/RA). */
    public static native int peekRam(int offset);
    public static native int ramSize();

    // IDs libretro joypad
    public static final int B = 0, SELECT = 2, START = 3, UP = 4, DOWN = 5,
            LEFT = 6, RIGHT = 7, A = 8, L = 10, R = 11;
}
