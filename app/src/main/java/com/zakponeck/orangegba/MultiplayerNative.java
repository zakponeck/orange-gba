package com.zakponeck.orangegba;

import java.nio.ByteBuffer;

/** Cable link local: dos instancias mGBA unidas por sus drivers lockstep. */
public class MultiplayerNative {
    static { System.loadLibrary("orangemp"); }

    public static final int A = 1, B = 2, SELECT = 4, START = 8,
            RIGHT = 16, LEFT = 32, UP = 64, DOWN = 128, R = 256, L = 512;

    /** 0 = GBA, 1 = GB/GBC, -1 = error, -2 = plataformas mezcladas. */
    public static native int load(String rom1, String rom2, String save1, String save2);
    public static native void unload();
    public static native void setKeys(int player, int mask);
    public static native void setPaused(boolean paused);
    public static native void reset();
    /** Devuelve ancho | (alto << 16); escribe RGB565 en el buffer directo. */
    public static native int copyFrame(int player, ByteBuffer buffer);
    public static native int drainAudio(short[] out);
    public static native int audioRate();
    public static native int connected(int player);

    // Netplay WiFi determinista: entradas indexadas por cuadro.
    public static native void setNetplay(boolean enabled);
    public static native void setAudioPlayer(int player);
    public static native void pushInput(int player, int frame, int mask);
    public static native int netFrame(int player);
    public static native int frameHash(int player, int frame);
}
