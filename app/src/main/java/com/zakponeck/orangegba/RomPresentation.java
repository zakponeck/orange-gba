package com.zakponeck.orangegba;

import java.io.File;
import java.util.Locale;

/** Pure formatting helpers shared by the library presentation layer. */
final class RomPresentation {
    private RomPresentation() {
        // Utility class.
    }

    static String systemLabel(File rom) {
        String n = rom.getName().toLowerCase(Locale.ROOT);
        if (n.endsWith(".gba")) return "GBA";
        if (n.endsWith(".gbc")) return "GBC";
        if (n.endsWith(".sgb")) return "SGB";
        if (n.endsWith(".gb")) return "GB";
        return "ROM";
    }

    static String displayName(File rom) {
        String n = rom.getName();
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    static String formatPlayTime(long secs) {
        if (secs <= 0) return "sin jugar";
        if (secs < 60) return secs + " s jugados";
        long mins = secs / 60;
        if (mins < 60) return mins + " min jugados";
        return (mins / 60) + " h " + (mins % 60) + " min jugados";
    }
}
