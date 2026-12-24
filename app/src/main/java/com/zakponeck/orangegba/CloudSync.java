package com.zakponeck.orangegba;

import android.content.Context;
import android.util.Base64;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Nube automática WebDAV: respaldo ZIP de partidas/estados/carátulas/notas. */
public final class CloudSync {
    private CloudSync() {}

    public static File makeBackupZip(Context ctx) throws Exception {
        File out = new File(ctx.getCacheDir(), "orange-gba-respaldo.zip");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
            for (String dir : BackupPolicy.directories())
                addDir(z, new File(ctx.getFilesDir(), dir), dir);
        }
        return out;
    }

    private static void addDir(ZipOutputStream z, File dir, String prefix) throws Exception {
        if (!dir.exists()) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) { addDir(z, f, prefix + "/" + f.getName()); continue; }
            String n = f.getName();
            if (n.endsWith(".tmp") || n.endsWith(".bak") || n.endsWith(".restore-tmp")
                    || n.endsWith(".restore-bak") || n.endsWith(".replace-bak"))
                continue; // temporales, nunca al respaldo
            z.putNextEntry(new ZipEntry(prefix + "/" + f.getName()));
            try (InputStream in = new FileInputStream(f)) { copy(in, z); }
            z.closeEntry();
        }
    }

    static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    /** Sube a WebDAV si está activado y pasó el intervalo. Devuelve mensaje o null. */
    public static String autoUploadIfDue(Context ctx) {
        Prefs prefs = new Prefs(ctx);
        if (!prefs.texto("cloudAuto", "0").equals("1")) return null;
        String url = prefs.texto("webdavUrl", "");
        if (url.isEmpty()) return null;
        long last = 0;
        try { last = Long.parseLong(prefs.texto("cloudLast", "0")); } catch (Exception ignored) {}
        if (System.currentTimeMillis() - last < 60L * 60 * 1000) return null;
        try {
            upload(ctx, prefs);
            prefs.set("cloudLast", String.valueOf(System.currentTimeMillis()));
            return "☁ Respaldo automático subido a WebDAV";
        } catch (Exception e) {
            return "☁ Nube automática falló: " + e.getMessage();
        }
    }

    public static void upload(Context ctx, Prefs prefs) throws Exception {
        String url = prefs.texto("webdavUrl", "");
        if (url.isEmpty()) throw new Exception("Pon la URL WebDAV");
        requireHttps(url);
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        String user = prefs.texto("webdavUser", "");
        if (!user.isEmpty())
            c.setRequestProperty("Authorization", "Basic " + Base64.encodeToString(
                    (user + ":" + prefs.texto("webdavPass", "")).getBytes(StandardCharsets.UTF_8),
                    Base64.NO_WRAP));
        File zip = makeBackupZip(ctx);
        c.setRequestMethod("PUT");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/zip");
        try (OutputStream o = c.getOutputStream(); InputStream in = new FileInputStream(zip)) {
            copy(in, o);
        }
        int code = c.getResponseCode();
        if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
        prefs.set("cloudLast", String.valueOf(System.currentTimeMillis()));
    }

    /** WebDAV nunca debe enviar credenciales ni partidas por HTTP sin cifrar. */
    public static void requireHttps(String value) throws Exception {
        BackupPolicy.requireHttps(value);
    }
}
