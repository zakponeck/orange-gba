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
    /**
     * Carga la ROM desde memoria (juego leído dentro de un ZIP/7z/RAR sin
     * extraerlo a disco). {@code romName} conserva la extensión para que
     * mGBA detecte la consola igual que con la ruta del archivo.
     */
    public static native boolean loadGameBytes(byte[] data, String romName);
    /** Carga desde memoria: ZIP/ROM original sin copia permanente en disco. */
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

    /**
     * Lee memoria en el mapa físico de RetroAchievements.
     * GBA: 0x00000-0x07FFF IWRAM, 0x08000-0x47FFF EWRAM, 0x48000+ SRAM.
     * El buffer wram de mGBA guarda EWRAM primero e IWRAM tras él
     * (offset 0x40000), por eso se reordena aquí.
     * GB: direcciones de consola 0xC000-0xDFFF (WRAM) y 0xA000-0xBFFF (SRAM).
     * Devuelve -1 si la dirección no está disponible.
     */
    public static long readRa(long address, int size, boolean bigEndian, boolean gb) {
        long value = 0;
        for (int i = 0; i < size; i++) {
            int b = peekRaByte(address + i, gb);
            if (b < 0) return -1;
            if (bigEndian) value = (value << 8) | b;
            else value |= ((long) b) << (8 * i);
        }
        return value;
    }

    private static int peekRaByte(long address, boolean gb) {
        if (gb) {
            if (address >= 0xC000 && address <= 0xDFFF)
                return peekRam((int) (address - 0xC000));
            if (address >= 0xA000 && address <= 0xBFFF) {
                byte[] sram = getSaveRam();
                int off = (int) (address - 0xA000);
                return sram != null && off < sram.length ? sram[off] & 0xFF : -1;
            }
            return -1;
        }
        if (address >= 0 && address < 0x8000) return peekRam(0x40000 + (int) address);
        if (address >= 0x8000 && address < 0x48000) return peekRam((int) address - 0x8000);
        if (address >= 0x48000 && address < 0x58000) {
            byte[] sram = getSaveRam();
            int off = (int) (address - 0x48000);
            return sram != null && off < sram.length ? sram[off] & 0xFF : -1;
        }
        return -1;
    }

    // IDs libretro joypad
    public static final int B = 0, SELECT = 2, START = 3, UP = 4, DOWN = 5,
            LEFT = 6, RIGHT = 7, A = 8, L = 10, R = 11;
}
