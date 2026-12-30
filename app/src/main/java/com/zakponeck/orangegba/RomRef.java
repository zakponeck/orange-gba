package com.zakponeck.orangegba;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Referencia ligera a una ROM que sigue en su archivo original (ZIP/7z/RAR
 * o ROM suelta). El marcador ocupa unos cientos de bytes en la biblioteca;
 * la ROM no se copia ni se descomprime de forma permanente.
 */
final class RomRef {
    static final String MAGIC = "ORANGEGBA-REF-v1";
    static final long MAX_ROM_BYTES = 64L * 1024 * 1024;

    final String kind;    // raw, zip, 7z, rar
    final String source;  // URI SAF/file del archivo original
    final String entry;   // ruta interna en el archivo, "" si es ROM suelta
    final long size;      // tamaño descomprimido, -1 si no se conoce
    final long crc;       // CRC32 del ZIP, -1 si no aplica
    final long mtime;     // fecha del original (ms), -1 si no se conoce

    RomRef(String kind, String source, String entry, long size, long crc) {
        this(kind, source, entry, size, crc, -1);
    }

    RomRef(String kind, String source, String entry, long size, long crc,
           long mtime) {
        this.kind = kind == null ? "raw" : kind;
        this.source = source == null ? "" : source;
        this.entry = entry == null ? "" : entry;
        this.size = size;
        this.crc = crc;
        this.mtime = mtime;
    }

    /**
     * «Cristales-del-Cielo (2).gba» -> «Cristales-del-Cielo.gba»: el sufijo
     * « (n)» lo pone el navegador al descargar otra versión del mismo
     * juego; no es un juego distinto ni debe duplicar la biblioteca.
     */
    static String stripCopySuffix(String name) {
        if (name == null) return "";
        return name.replaceFirst("\\s*\\(\\d+\\)(?=\\.[^.]+$)", "");
    }

    /** Mismo juego aunque una copia descargada traiga « (2)», « (3)»… */
    static boolean sameGameName(String a, String b) {
        if (a == null || b == null) return false;
        return stripCopySuffix(baseName(a))
                .equalsIgnoreCase(stripCopySuffix(baseName(b)));
    }

    static boolean isRef(File f) {
        return read(f) != null;
    }

    static RomRef read(File f) {
        if (f == null || !f.isFile() || f.length() <= 0 || f.length() > 8192) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] data = new byte[(int) f.length()];
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n <= 0) break;
                off += n;
            }
            return parse(new String(data, 0, off, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    static RomRef parse(String text) {
        if (text == null) return null;
        String[] lines = text.split("\n");
        if (lines.length == 0 || !MAGIC.equals(lines[0].trim())) return null;
        String kind = "raw", source = "", entry = "";
        long size = -1, crc = -1, mtime = -1;
        for (int i = 1; i < lines.length; i++) {
            int eq = lines[i].indexOf('=');
            if (eq <= 0) continue;
            String key = lines[i].substring(0, eq).trim();
            String value = lines[i].substring(eq + 1).trim();
            try {
                switch (key) {
                    case "kind": kind = value; break;
                    case "source": source = URLDecoder.decode(value, "UTF-8"); break;
                    case "entry": entry = URLDecoder.decode(value, "UTF-8"); break;
                    case "size": size = Long.parseLong(value); break;
                    case "crc": crc = Long.parseLong(value); break;
                    case "mtime": mtime = Long.parseLong(value); break;
                }
            } catch (Exception ignored) {}
        }
        if (source.isEmpty()) return null;
        return new RomRef(kind, source, entry, size, crc, mtime);
    }

    String encode() {
        try {
            return MAGIC + "\n"
                    + "kind=" + kind + "\n"
                    + "source=" + URLEncoder.encode(source, "UTF-8") + "\n"
                    + "entry=" + URLEncoder.encode(entry, "UTF-8") + "\n"
                    + "size=" + size + "\n"
                    + "crc=" + crc + "\n"
                    + "mtime=" + mtime + "\n";
        } catch (Exception e) {
            return MAGIC + "\n";
        }
    }

    boolean writeTo(File dst) {
        File tmp = new File(dst.getAbsolutePath() + ".tmp");
        try {
            if (dst.getParentFile() != null) dst.getParentFile().mkdirs();
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(encode().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (tmp.renameTo(dst)) return true;
            // Reemplazar una copia interna ya verificada: apartar y restaurar
            // si el marcador no entra, nunca dejar la biblioteca sin juego.
            File bak = new File(dst.getAbsolutePath() + ".ref-bak");
            bak.delete();
            boolean moved = !dst.exists() || dst.renameTo(bak);
            if (moved && tmp.renameTo(dst)) { bak.delete(); return true; }
            if (moved && bak.exists() && !dst.exists()) bak.renameTo(dst);
            tmp.delete();
            return false;
        } catch (Exception e) {
            tmp.delete();
            return false;
        }
    }

    /** Tamaño real del juego (no el del marcador) para biblioteca/estadísticas. */
    static long displaySize(File f) {
        RomRef ref = read(f);
        return ref != null && ref.size > 0 ? ref.size : (f == null ? 0 : f.length());
    }

    static String baseName(String path) {
        if (path == null) return "";
        String p = path.replace('\\', '/');
        int slash = p.lastIndexOf('/');
        return slash >= 0 ? p.substring(slash + 1) : p;
    }
}
