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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * RetroAchievements en el juego: identifica por hash MD5, lista logros con
 * progreso/puntos y vigila memoria (mapa físico RA) para avisos locales.
 * No desbloquea en el servidor: eso exige integrar rcheevos (rc_client)
 * en el núcleo; reimplementar el desbloqueo a mano va contra las reglas
 * de RetroAchievements, así que no se finge.
 */
public final class RaClient {
    public interface Alert { void onCondition(String title); }

    private static volatile int watchGeneration = 0;

    private RaClient() {}

    public static void stopWatch() { watchGeneration++; }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "OrangeGBA/1.29 (Android)");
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

    private static class Achievement {
        String title;
        String memAddr;
        int points;
        boolean earned;
        boolean earnedHardcore;
    }

    private static String jsonString(String obj, String field) {
        Matcher m = Pattern.compile("\"" + field + "\"\\s*:\\s*\"([^\"]*)\"").matcher(obj);
        return m.find() ? m.group(1) : null;
    }

    private static int jsonInt(String obj, String field) {
        Matcher m = Pattern.compile("\"" + field + "\"\\s*:\\s*(\\d+)").matcher(obj);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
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
        // Cada logro es un objeto con Title/MemAddr/Points/DateEarned.
        List<Achievement> achievements = new ArrayList<>();
        Matcher objects = Pattern.compile("\\{[^{}]*\"MemAddr\"\\s*:\\s*\"[^\"]*\"[^{}]*\\}")
                .matcher(info);
        while (objects.find()) {
            String obj = objects.group();
            Achievement a = new Achievement();
            a.title = jsonString(obj, "Title");
            a.memAddr = jsonString(obj, "MemAddr");
            a.points = jsonInt(obj, "Points");
            String earned = jsonString(obj, "DateEarned");
            String earnedHc = jsonString(obj, "DateEarnedHardcore");
            a.earned = earned != null && !earned.isEmpty() && !"null".equals(earned);
            a.earnedHardcore = earnedHc != null && !earnedHc.isEmpty()
                    && !"null".equals(earnedHc);
            if (a.title != null && a.memAddr != null) achievements.add(a);
        }
        int earnedCount = 0, earnedPoints = 0, totalPoints = 0, watchable = 0;
        List<Achievement> pending = new ArrayList<>();
        for (Achievement a : achievements) {
            totalPoints += a.points;
            if (a.earned) { earnedCount++; earnedPoints += a.points; }
            else {
                pending.add(a);
                if (parseGroups(a.memAddr) != null) watchable++;
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("🏆 ").append(title).append("\n");
        sb.append("Logros: ").append(earnedCount).append("/").append(achievements.size())
                .append(" · Puntos: ").append(earnedPoints).append("/").append(totalPoints)
                .append("\n");
        int shown = 0;
        for (Achievement a : achievements) {
            if (shown >= 15) break;
            sb.append(a.earned ? "✅ " : "⬜ ").append(a.title)
                    .append(" (").append(a.points).append(" pts)")
                    .append(a.earnedHardcore ? " · hardcore" : "").append("\n");
            shown++;
        }
        if (achievements.size() > shown)
            sb.append("… y ").append(achievements.size() - shown).append(" más\n");
        sb.append("\nVigilancia de memoria activada para ").append(watchable)
                .append(" logro(s) pendiente(s) con condiciones legibles: te aviso aquí "
                        + "cuando se cumpla una. Aviso local, no desbloquea en el servidor RA "
                        + "(eso exige rcheevos en el núcleo).");
        startWatch(pending, gb, alert);
        return sb.toString();
    }

    // ---------- Condiciones MemAddr (subconjunto legible) ----------
    // Grupos alternativos separados por "S", condiciones AND separadas por "_".
    // Tamaños: 0xH=8 bits, 0x=16, 0xW=24, 0xX=32, 0xI=16 BE, 0xJ=32 BE,
    // 0xM..0xT = bit 0..7. Prefijos: d=delta (valor anterior), b=BCD.
    private static class Condition {
        long address;
        int size;
        boolean bigEndian;
        int bit = -1;
        boolean delta;
        boolean bcd;
        String op;
        long want;
        long previous = -1;
    }

    private static final Pattern COND = Pattern.compile(
            "^([db]*)(?:0x([HWXIJMNOPQRST])?([0-9a-fA-F]+))\\s*(=|!=|>=|<=|>|<)\\s*(.+)$");

    private static List<List<Condition>> parseGroups(String memAddr) {
        if (memAddr == null || memAddr.trim().isEmpty()) return null;
        List<List<Condition>> groups = new ArrayList<>();
        for (String groupText : memAddr.split("S(?=d?b?0x)")) {
            List<Condition> group = new ArrayList<>();
            for (String part : groupText.split("_")) {
                Condition c = parseCondition(part.trim());
                if (c == null) { group = null; break; }
                group.add(c);
            }
            if (group != null && !group.isEmpty()) groups.add(group);
        }
        return groups.isEmpty() ? null : groups;
    }

    private static Condition parseCondition(String text) {
        Matcher m = COND.matcher(text);
        if (!m.matches()) return null;
        Condition c = new Condition();
        String flags = m.group(1);
        c.delta = flags.contains("d");
        c.bcd = flags.contains("b");
        String sizeCode = m.group(2);
        try {
            c.address = Long.parseLong(m.group(3), 16);
        } catch (Exception e) { return null; }
        if (sizeCode == null) c.size = 2;
        else switch (sizeCode) {
            case "H": c.size = 1; break;
            case "W": c.size = 3; break;
            case "X": c.size = 4; break;
            case "I": c.size = 2; c.bigEndian = true; break;
            case "J": c.size = 4; c.bigEndian = true; break;
            default: // M..T: bit
                c.size = 1;
                c.bit = "MNOPQRST".indexOf(sizeCode);
                break;
        }
        c.op = m.group(4);
        String rawWant = m.group(5).trim();
        try {
            if (rawWant.toLowerCase().startsWith("0x"))
                c.want = Long.parseLong(rawWant.substring(2), 16);
            else if (rawWant.toLowerCase().endsWith("h"))
                c.want = Long.parseLong(rawWant.substring(0, rawWant.length() - 1), 16);
            else c.want = Long.parseLong(rawWant);
        } catch (Exception e) { return null; }
        return c;
    }

    private static long readCondition(Condition c, boolean gb) {
        long value = Native.readRa(c.address, c.size, c.bigEndian, gb);
        if (value < 0) return -1;
        if (c.bit >= 0) value = (value >> c.bit) & 1;
        if (c.bcd) {
            long decoded = 0, place = 1;
            long v = value;
            while (v > 0) {
                decoded += (v & 0xF) * place;
                place *= 10;
                v >>= 4;
            }
            value = decoded;
        }
        return value;
    }

    private static boolean compare(long value, String op, long want) {
        switch (op) {
            case "=": return value == want;
            case "!=": return value != want;
            case ">": return value > want;
            case "<": return value < want;
            case ">=": return value >= want;
            default: return value <= want;
        }
    }

    private static void startWatch(List<Achievement> pending, boolean gb, Alert alert) {
        final int generation = ++watchGeneration;
        Map<String, List<List<Condition>>> parsed = new HashMap<>();
        for (Achievement a : pending) {
            List<List<Condition>> groups = parseGroups(a.memAddr);
            if (groups != null) parsed.put(a.title, groups);
        }
        if (parsed.isEmpty()) return;
        Set<String> alerted = new HashSet<>();
        new Thread(() -> {
            while (generation == watchGeneration) {
                for (Map.Entry<String, List<List<Condition>>> e : parsed.entrySet()) {
                    if (alerted.contains(e.getKey())) continue;
                    boolean anyGroup = false;
                    for (List<Condition> group : e.getValue()) {
                        boolean all = true;
                        for (Condition c : group) {
                            long value = readCondition(c, gb);
                            if (value < 0) { all = false; continue; }
                            long effective = c.delta ? c.previous : value;
                            c.previous = value;
                            if (effective < 0 || !compare(effective, c.op, c.want))
                                all = false;
                        }
                        if (all) { anyGroup = true; break; }
                    }
                    if (anyGroup) {
                        alerted.add(e.getKey());
                        alert.onCondition(e.getKey());
                    }
                }
                try { Thread.sleep(500); } catch (InterruptedException ex) { return; }
            }
        }, "orange-ra-watch").start();
    }
}
