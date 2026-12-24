package com.zakponeck.orangegba;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ByteArrayOutputStream;

/** File operations for save data that can be tested without Android. */
final class SafeFileOps {
    private SafeFileOps() {}

    /** Edits a .sav after reading it once, retaining that exact original in a dated backup. */
    static File editSavWithBackup(File target, File backupDir, int offset, long value,
                                  int bytes, long timestamp) throws Exception {
        if (target == null || backupDir == null)
            throw new IOException("archivo de partida inválido");
        File absolute = target.getAbsoluteFile();
        File parent = absolute.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs()))
            throw new IOException("no se pudo preparar la carpeta de partida");

        File old = new File(absolute.getPath() + ".replace-bak");
        if (!absolute.exists() && old.exists() && !old.renameTo(absolute))
            throw new IOException("no se pudo recuperar la partida temporal anterior");
        if (!absolute.isFile()) throw new IOException("no existe la partida .sav");

        byte[] original = readAll(absolute);
        byte[] replacement = original.clone();
        SafeLogic.writeSavValue(replacement, offset, value, bytes);

        if (!backupDir.isDirectory() && !backupDir.mkdirs())
            throw new IOException("no se pudo crear la carpeta de respaldos");
        File backup = uniqueBackup(backupDir, absolute.getName(), timestamp);
        try (FileOutputStream out = new FileOutputStream(backup)) {
            out.write(original);
            out.getFD().sync();
        } catch (IOException e) {
            backup.delete();
            throw e;
        }

        File tmp = new File(absolute.getPath() + ".tmp");
        if (tmp.exists() && !tmp.delete()) throw new IOException("no se pudo limpiar el temporal .sav");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(replacement);
            out.getFD().sync();
        }

        if (old.exists() && !old.delete()) {
            tmp.delete();
            throw new IOException("no se pudo limpiar el respaldo temporal anterior");
        }
        if (!absolute.renameTo(old)) {
            tmp.delete();
            throw new IOException("no se pudo apartar la partida original");
        }
        if (!tmp.renameTo(absolute)) {
            boolean restored = old.renameTo(absolute);
            tmp.delete();
            if (!restored)
                throw new IOException("falló el reemplazo; la copia original sigue en " + old.getName());
            throw new IOException("no se pudo reemplazar la partida");
        }
        old.delete();
        return backup;
    }

    private static File uniqueBackup(File dir, String name, long timestamp) {
        String prefix = name + "." + timestamp;
        File candidate = new File(dir, prefix + ".bak");
        for (int suffix = 1; candidate.exists(); suffix++)
            candidate = new File(dir, prefix + "-" + suffix + ".bak");
        return candidate;
    }

    private static byte[] readAll(File source) throws IOException {
        try (FileInputStream in = new FileInputStream(source);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }
}
