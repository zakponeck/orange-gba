package com.zakponeck.orangegba;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * RetroAchievements en el juego: identifica por hash MD5, lista logros y
 * vigila memoria para avisos locales de condiciones simples.
 * No desbloquea en el servidor: eso exige rcheevos dentro del núcleo.
 */
public final class RaClient {
    public interface Alert { void onCondition(String title); }

    private static final Set<String> alerted = new HashSet<>();
    private static volatile boolean watching = false;

    private RaClient() {}

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        try (InputStream in = c.getInputStream();
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static String md5(byte[] data, int off, int len) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        md.update(data, off, len);
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    public static String panel(Context ctx, File rom, String user, String key,
                               boolean gb, Alert alert) throws Exception {
        byte[] data;
        try (InputStream in = new FileInputStream(rom);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            data = bos.toByteArray();
        }
        List<String> hashes = new ArrayList<>();
        hashes.add(md5(data, 0, data.length));
        if (data.length > 0x150) hashes.add(md5(data, 0x134, 0x1B)); // cabecera GB
        String u = URLEncoder.encode(user, "UTF-8");
        String k = URLEncoder.encode(key, "UTF-8");
        int console = gb ? 4 : 5; // RA: GB=4, GBA=5 (GBC=6 se prueba también)
        String gameId = null, title = null;
        for (int cons : gb ? new int[]{4, 6} : new int[]{5}) {
            String list = get("https://retroachievements.org/API/API_GetGameList.php?z=" + u
                    + "&y=" + k + "&i=" + cons + "&f=1&h=1");
            for (String hash : hashes) {
                int idx = list.toLowerCase().indexOf(hash);
                if (idx < 0) continue;
                int start = list.lastIndexOf('{', idx);
                int end = list.indexOf('}', idx);
                if (start < 0 || end < 0) continue;
                String obj = list.substring(start, end);
                Matcher mid = Pattern.compile("\"ID\"\\s*:\\s*(\\d+)").matcher(obj);
                Matcher mt = Pattern.compile("\"Title\"\\s*:\\s*\"([^\"]*)\"").matcher(obj);
                if (mid.find()) {
                    gameId = mid.group(1);
                    title = mt.find() ? mt.group(1) : rom.getName();
                    break;
                }
            }
            if (gameId != null) break;
        }
        if (gameId == null)
            return "🏆 No se identificó este juego en RetroAchievements por hash.\n"
                    + "Puede ser hack/traducción o no tener set de logros.\nHash: " + hashes.get(0);
        String info = get("https://retroachievements.org/API/API_GetGameInfoAndUserProgress.php?z="
                + u + "&y=" + k + "&g=" + gameId + "&u=" + u);
        List<String[]> achievements = new ArrayList<>();
        Matcher m = Pattern.compile(
                "\"Title\"\\s*:\\s*\"([^\"]*)\"[^}]*?\"MemAddr\"\\s*:\\s*\"([^\"]*)\"")
                .matcher(info);
        while (m.find()) achievements.add(new String[]{m.group(1), m.group(2)});
        StringBuilder sb = new StringBuilder();
        sb.append("🏆 ").append(title).append("\nLogros: ").append(achievements.size()).append("\n");
        for (int i = 0; i < Math.min(15, achievements.size()); i++)
            sb.append("• ").append(achievements.get(i)[0]).append("\n");
        if (achievements.size() > 15) sb.append("… y ").append(achievements.size() - 15).append(" más\n");
        sb.append("\nVigilancia de memoria activada para condiciones simples: "
                + "te aviso aquí cuando se cumpla una. Aviso local, no desbloquea en el servidor RA.");
        startWatch(achievements, alert);
        return sb.toString();
    }

    private static void startWatch(List<String[]> achievements, Alert alert) {
        if (watching) return;
        watching = true;
        new Thread(() -> {
            Pattern cond = Pattern.compile("0x[H W]?([0-9a-fA-F]+)\\s*(=|!=|>=|<=|>|<)\\s*(\\d+)");
            while (watching) {
                for (String[] a : achievements) {
                    if (alerted.contains(a[0])) continue;
                    Matcher m = cond.matcher(a[1] == null ? "" : a[1]);
                    if (!m.find()) continue;
                    long addr;
                    try { addr = Long.parseLong(m.group(1), 16); } catch (Exception e) { continue; }
                    int offset = (int) (addr & 0x3FFFF);
                    int val = Native.peekRam(offset);
                    if (val < 0) continue;
                    long want = Long.parseLong(m.group(3));
                    boolean ok;
                    switch (m.group(2)) {
                        case "=": ok = val == want; break;
                        case "!=": ok = val != want; break;
                        case ">": ok = val > want; break;
                        case "<": ok = val < want; break;
                        case ">=": ok = val >= want; break;
                        default: ok = val <= want; break;
                    }
                    if (ok && want != 0) {
                        alerted.add(a[0]);
                        alert.onCondition(a[0]);
                    }
                }
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
            }
        }, "orange-ra-watch").start();
    }
}
