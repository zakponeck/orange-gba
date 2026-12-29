package com.zakponeck.orangegba;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Lee la ROM desde su archivo original. ZIP y ROM suelta van directo a
 * memoria (el núcleo mGBA ya carga la ROM completa en RAM): no se crea
 * ninguna copia permanente ni se descomprime la biblioteca entera.
 * 7z/RAR necesitan un temporal del archivo contenedor solo mientras se
 * extrae el juego elegido a memoria; se borra al terminar.
 */
final class RomLoader {
    // v1.42: temporal multijugador en uso: Liberar espacio y el
    // arranque de la biblioteca no lo borran bajo el núcleo.
    private static volatile boolean romTempInUse = false;

    private RomLoader() {}

    static byte[] load(Context ctx, File rom) throws Exception {
        RomRef ref = RomRef.read(rom);
        if (ref == null) {
            try (InputStream in = new FileInputStream(rom)) {
                return readLimited(in, RomRef.MAX_ROM_BYTES);
            }
        }
        try {
            return loadFrom(ctx, Uri.parse(ref.source), ref);
        } catch (Exception primary) {
            // v1.43: el escaneo del teléfono puede ver una descarga de otra
            // app (p. ej. Cristales-del-Cielo (1).gba en Download) pero
            // Android no deja abrirla por ruta. Rescatar la misma ROM por
            // variantes de nombre y por MediaStore antes de rendirse.
            for (Uri candidate : healCandidates(ctx, ref)) {
                try {
                    byte[] data = loadFrom(ctx, candidate, ref);
                    if ("raw".equals(ref.kind) && ref.size > 0
                            && data.length != ref.size) continue;
                    new RomRef(ref.kind, candidate.toString(), ref.entry,
                            ref.size, ref.crc).writeTo(rom);
                    return data;
                } catch (Exception ignored) {}
            }
            throw primary;
        }
    }

    private static byte[] loadFrom(Context ctx, Uri source, RomRef ref)
            throws Exception {
        switch (ref.kind) {
            case "zip": return loadZipEntry(ctx, source, ref);
            case "7z": return loadSevenZEntry(ctx, source, ref);
            case "rar": return loadRarEntry(ctx, source, ref);
            default:
                try (InputStream in = open(ctx, source)) {
                    return readLimited(in, RomRef.MAX_ROM_BYTES);
                }
        }
    }

    /** ¿Se puede abrir el original ahora? (para re-vincular al jugar). */
    static boolean probe(Context ctx, File rom) {
        RomRef ref = RomRef.read(rom);
        if (ref == null) return rom != null && rom.isFile() && rom.canRead();
        try (InputStream in = open(ctx, Uri.parse(ref.source))) {
            return in.read() >= 0;
        } catch (Exception e) {
            for (Uri candidate : healCandidates(ctx, ref)) {
                try (InputStream in = open(ctx, candidate)) {
                    if (in.read() >= 0) return true;
                } catch (Exception ignored) {}
            }
            return false;
        }
    }

    private static java.util.List<String> nameVariants(String name) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        if (name == null || name.isEmpty()) return new java.util.ArrayList<>(out);
        out.add(name);
        String stripped = name.replaceFirst("\\s*\\(\\d+\\)(?=\\.[^.]+$)", "");
        out.add(stripped);
        int dot = stripped.lastIndexOf('.');
        if (dot > 0) for (int i = 1; i <= 3; i++)
            out.add(stripped.substring(0, dot) + " (" + i + ")"
                    + stripped.substring(dot));
        return new java.util.ArrayList<>(out);
    }

    private static java.util.List<Uri> healCandidates(Context ctx, RomRef ref) {
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        java.util.List<Uri> out = new java.util.ArrayList<>();
        Uri source = Uri.parse(ref.source);
        String base = RomRef.baseName("raw".equals(ref.kind)
                ? source.getPath() : ref.entry);
        if (base == null || base.isEmpty()) base = RomRef.baseName(ref.source);
        java.util.List<String> names = nameVariants(base);
        // Variantes en la misma carpeta y en Download/Downloads.
        java.util.LinkedHashSet<String> dirs = new java.util.LinkedHashSet<>();
        if (source.getPath() != null) {
            File parent = new File(source.getPath()).getParentFile();
            if (parent != null) dirs.add(parent.getAbsolutePath());
        }
        try {
            File ext = Environment.getExternalStorageDirectory();
            if (ext != null) {
                dirs.add(new File(ext, "Download").getAbsolutePath());
                dirs.add(new File(ext, "Downloads").getAbsolutePath());
            }
        } catch (Exception ignored) {}
        for (String dir : dirs) for (String name : names) {
            Uri u = Uri.fromFile(new File(dir, name));
            if (seen.add(u.toString())) out.add(u);
        }
        // MediaStore: la descarga puede abrirse por content:// aunque la
        // ruta file:// esté bloqueada por almacenamiento con ámbito.
        java.util.List<Uri> collections = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29)
            collections.add(MediaStore.Downloads.EXTERNAL_CONTENT_URI);
        collections.add(MediaStore.Files.getContentUri("external"));
        for (Uri collection : collections) {
            for (String name : names) {
                try (Cursor c = ctx.getContentResolver().query(collection,
                        new String[]{MediaStore.MediaColumns._ID,
                                MediaStore.MediaColumns.SIZE},
                        MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                        new String[]{name}, null)) {
                    if (c == null) continue;
                    while (c.moveToNext()) {
                        long size = c.isNull(1) ? -1 : c.getLong(1);
                        if ("raw".equals(ref.kind) && ref.size > 0
                                && size > 0 && size != ref.size) continue;
                        Uri u = Uri.withAppendedPath(collection,
                                String.valueOf(c.getLong(0)));
                        if (seen.add(u.toString())) out.add(u);
                    }
                } catch (Exception ignored) {}
            }
        }
        return out;
    }

    private static InputStream open(Context ctx, Uri uri) throws Exception {
        String scheme = uri.getScheme();
        if (scheme == null || "file".equals(scheme)) {
            // Ruta física del escaneo: abrir directo, sin pasar por
            // ContentResolver (que con file:// y nombres con espacios o
            // «(1)» puede fallar aunque el archivo sí sea legible).
            String path = uri.getPath();
            if (path == null || path.isEmpty()) path = uri.toString();
            return new FileInputStream(new File(path));
        }
        InputStream in = ctx.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("sin acceso al archivo original");
        return in;
    }

    private static byte[] loadZipEntry(Context ctx, Uri source, RomRef ref) throws Exception {
        try (InputStream raw = open(ctx, source);
             ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                if (entry.getName().equals(ref.entry)
                        || RomRef.baseName(entry.getName())
                                .equalsIgnoreCase(RomRef.baseName(ref.entry))) {
                    if (entry.getSize() > RomRef.MAX_ROM_BYTES)
                        throw new Exception("ROM demasiado grande en el ZIP");
                    return readLimited(zip, RomRef.MAX_ROM_BYTES);
                }
            }
        }
        throw new Exception("no se encontró el juego dentro del ZIP original");
    }

    private static File copyArchiveToCache(Context ctx, Uri source, String suffix)
            throws Exception {
        File tmp = File.createTempFile("orange-archive", suffix, ctx.getCacheDir());
        try (InputStream in = open(ctx, source);
             FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 256L * 1024 * 1024) {
                    tmp.delete();
                    throw new Exception("archivo demasiado grande");
                }
                out.write(buf, 0, n);
            }
            out.getFD().sync();
        } catch (Exception e) {
            tmp.delete();
            throw e;
        }
        return tmp;
    }

    private static byte[] loadSevenZEntry(Context ctx, Uri source, RomRef ref)
            throws Exception {
        File tmp = copyArchiveToCache(ctx, source, ".7z");
        try (org.apache.commons.compress.archivers.sevenz.SevenZFile seven =
                     new org.apache.commons.compress.archivers.sevenz.SevenZFile(tmp)) {
            org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry entry;
            while ((entry = seven.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                if (entry.getName().equals(ref.entry)
                        || RomRef.baseName(entry.getName())
                                .equalsIgnoreCase(RomRef.baseName(ref.entry))) {
                    return readLimited(seven.getInputStream(entry), RomRef.MAX_ROM_BYTES);
                }
            }
        } finally {
            tmp.delete();
        }
        throw new Exception("no se encontró el juego dentro del 7z original");
    }

    private static byte[] loadRarEntry(Context ctx, Uri source, RomRef ref)
            throws Exception {
        File tmp = copyArchiveToCache(ctx, source, ".rar");
        try (com.github.junrar.Archive rar = new com.github.junrar.Archive(tmp)) {
            for (com.github.junrar.rarfile.FileHeader header : rar.getFileHeaders()) {
                if (header.isDirectory() || header.isEncrypted()) continue;
                String name = header.getFileName();
                if (name.equals(ref.entry)
                        || RomRef.baseName(name)
                                .equalsIgnoreCase(RomRef.baseName(ref.entry))) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    rar.extractFile(header, bos);
                    if (bos.size() == 0 || bos.size() > RomRef.MAX_ROM_BYTES)
                        throw new Exception("ROM no válida en el RAR");
                    return bos.toByteArray();
                }
            }
        } finally {
            tmp.delete();
        }
        throw new Exception("no se encontró el juego dentro del RAR original");
    }

    static byte[] readLimited(InputStream in, long max) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > max) throw new Exception("ROM demasiado grande");
            bos.write(buf, 0, n);
        }
        if (bos.size() == 0) throw new Exception("ROM vacía");
        return bos.toByteArray();
    }

    /**
     * Solo para rutas que exigen ruta física (multijugador nativo): un único
     * temporal en caché, borrado al salir y en la limpieza de la biblioteca.
     * La partida normal no pasa por aquí: carga en memoria.
     */
    static File materializeTemp(Context ctx, File rom) throws Exception {
        if (!RomRef.isRef(rom)) return rom;
        File dir = new File(ctx.getCacheDir(), "romtemp");
        dir.mkdirs();
        File dst = new File(dir, rom.getName());
        // v1.42: escritura atómica (temporal + rename): un corte a
        // mitad no deja una ROM truncada con el nombre bueno.
        File tmp = new File(dir, rom.getName() + ".tmp-" + System.nanoTime());
        try {
            byte[] data = load(ctx, rom);
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(data);
                out.getFD().sync();
            }
            if (!tmp.renameTo(dst))
                throw new Exception("no se pudo preparar el juego en caché");
            romTempInUse = true;
            return dst;
        } catch (Exception e) {
            tmp.delete();
            throw e;
        }
    }

    /** Al salir del multijugador: borra el temporal y suelta la guarda. */
    static long releaseTemps(Context ctx) {
        romTempInUse = false;
        return cleanupTemps(ctx);
    }

    static long cleanupTemps(Context ctx) {
        long freed = 0;
        File cache = ctx.getCacheDir();
        File[] files = cache == null ? null : cache.listFiles();
        if (files != null) for (File f : files) {
            String n = f.getName();
            if (f.isDirectory() && n.equals("romtemp")) {
                if (!romTempInUse) freed += deleteRec(f);
            }
            else if (n.startsWith("orange-archive")) {
                long len = f.length();
                if (f.delete()) freed += len;
            }
        }
        return freed;
    }

    private static long deleteRec(File f) {
        long freed = 0;
        File[] children = f.listFiles();
        if (children != null) for (File c : children) freed += deleteRec(c);
        long len = f.isFile() ? f.length() : 0;
        if (f.delete()) freed += len;
        return freed;
    }
}
