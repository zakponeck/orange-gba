package com.zakponeck.orangegba;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.CRC32;

/**
 * Lógica pura y comprobable que puede dañar partidas si falla: parches
 * IPS/UPS/BPS, escritura .sav acotada, checksum Pokémon Gen 3, turbo y
 * racha de días. Sin Android: se prueba en JVM con tests/SafeLogicTest.java.
 */
final class SafeLogic {
    private SafeLogic() {}

    /** Palanca analógica -> cruceta en 8 direcciones (bits Native UP/DOWN/LEFT/RIGHT = 4/5/6/7). */
    static int analogMask(float dx, float dy) {
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 0.25f) return 0;
        float nx = dx / len, ny = dy / len;
        int mask = 0;
        if (ny < -0.38f) mask |= 1 << 4;
        if (ny > 0.38f) mask |= 1 << 5;
        if (nx < -0.38f) mask |= 1 << 6;
        if (nx > 0.38f) mask |= 1 << 7;
        return mask;
    }

    /**
     * Botón oculto por el usuario (v1.40): en juego no se dibuja ni recibe
     * toques; en Editar controles se ve como fantasma tocable para mostrarlo
     * sin perder posición ni tamaño. Si el control no aplica (palanca
     * apagada, macros desactivadas) no se muestra ni como fantasma.
     */
    static boolean controlShown(boolean applies, boolean hidden, boolean editMode) {
        return applies && (!hidden || editMode);
    }

    /** Toque corto y casi sin movimiento en Editar controles: abre ocultar/mostrar. */
    static boolean isEditTap(float dxPx, float dyPx, long durationMs, float slopPx) {
        return durationMs >= 0 && durationMs < 450
                && dxPx * dxPx + dyPx * dyPx <= slopPx * slopPx;
    }

    /**
     * Tamaño del cuadro de presentación (v1.41): alto destino con el ancho
     * proporcional al cuadro nativo, sin deformar. Alto 0 = original.
     * Devuelve {ancho, alto}; con datos inválidos devuelve el nativo.
     */
    static int[] presentationSize(int frameW, int frameH, int targetH) {
        if (frameW <= 0 || frameH <= 0) return new int[]{0, 0};
        if (targetH <= 0) return new int[]{frameW, frameH};
        int w = Math.max(1, Math.round(targetH * (float) frameW / frameH));
        return new int[]{w, targetH};
    }

    // ---------- Parches IPS / UPS / BPS ----------
    static byte[] applyPatch(byte[] rom, byte[] patch, String name) throws Exception {
        if (rom == null || patch == null) throw new Exception("ROM o parche vacío");
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ips") || startsWith(patch, "PATCH")) return applyIps(rom, patch);
        if (lower.endsWith(".ups") || startsWith(patch, "UPS1")) return applyUps(rom, patch);
        if (lower.endsWith(".bps") || startsWith(patch, "BPS1")) return applyBps(rom, patch);
        throw new Exception("formato no reconocido (IPS/UPS/BPS)");
    }

    private static boolean startsWith(byte[] d, String s) {
        if (d.length < s.length()) return false;
        for (int i = 0; i < s.length(); i++) if (d[i] != (byte) s.charAt(i)) return false;
        return true;
    }

    private static byte[] applyIps(byte[] rom, byte[] p) throws Exception {
        if (!startsWith(p, "PATCH")) throw new Exception("IPS inválido");
        byte[] out = Arrays.copyOf(rom, rom.length);
        int pos = 5;
        while (pos + 3 <= p.length) {
            if (p[pos] == 'E' && p[pos + 1] == 'O' && p[pos + 2] == 'F') { pos += 3; break; }
            int off = ((p[pos] & 0xFF) << 16) | ((p[pos + 1] & 0xFF) << 8) | (p[pos + 2] & 0xFF);
            pos += 3;
            if (pos + 2 > p.length) throw new Exception("IPS truncado");
            int size = ((p[pos] & 0xFF) << 8) | (p[pos + 1] & 0xFF);
            pos += 2;
            if (size == 0) {
                if (pos + 3 > p.length) throw new Exception("IPS truncado");
                int rle = ((p[pos] & 0xFF) << 8) | (p[pos + 1] & 0xFF);
                byte val = p[pos + 2];
                pos += 3;
                out = ensure(out, off + rle);
                Arrays.fill(out, off, off + rle, val);
            } else {
                if (pos + size > p.length) throw new Exception("IPS truncado");
                out = ensure(out, off + size);
                System.arraycopy(p, pos, out, off, size);
                pos += size;
            }
        }
        if (pos + 3 <= p.length) {
            int trunc = ((p[pos] & 0xFF) << 16) | ((p[pos + 1] & 0xFF) << 8) | (p[pos + 2] & 0xFF);
            if (trunc > 0 && trunc < out.length) out = Arrays.copyOf(out, trunc);
        }
        return out;
    }

    private static byte[] ensure(byte[] a, int n) {
        if (n < 0 || n > 64 * 1024 * 1024) throw new IllegalArgumentException("parche demasiado grande");
        return n <= a.length ? a : Arrays.copyOf(a, n);
    }

    private static final class Varint {
        int pos;
        long read(byte[] p) throws Exception {
            long v = 0;
            int shift = 0;
            while (pos < p.length) {
                int b = p[pos++] & 0xFF;
                v += (long) (b & 0x7F) << shift;
                if ((b & 0x80) != 0) return v;
                shift += 7;
                v += 1L << shift;
                if (shift > 35) throw new Exception("varint inválido");
            }
            throw new Exception("parche truncado");
        }
    }

    private static long crc32(byte[] d, int off, int len) {
        CRC32 c = new CRC32();
        c.update(d, off, len);
        return c.getValue();
    }

    private static long le32(byte[] d, int off) {
        return (d[off] & 0xFFL) | ((d[off + 1] & 0xFFL) << 8)
                | ((d[off + 2] & 0xFFL) << 16) | ((d[off + 3] & 0xFFL) << 24);
    }

    private static int checkedSize(long n, String what) throws Exception {
        if (n < 0 || n > 64L * 1024 * 1024) throw new Exception(what + " demasiado grande");
        return (int) n;
    }

    private static byte[] applyUps(byte[] rom, byte[] p) throws Exception {
        if (!startsWith(p, "UPS1") || p.length < 18) throw new Exception("UPS inválido");
        Varint v = new Varint();
        v.pos = 4;
        long inSize = v.read(p);
        int outSize = checkedSize(v.read(p), "UPS");
        if (inSize != rom.length)
            throw new Exception("UPS es para otra ROM (tamaño " + inSize + " ≠ " + rom.length + ")");
        if (crc32(p, 0, p.length - 4) != le32(p, p.length - 4))
            throw new Exception("UPS: CRC del parche no coincide");
        byte[] out = Arrays.copyOf(rom, outSize);
        int outPos = 0;
        int end = p.length - 12;
        while (v.pos < end) {
            long skip = v.read(p);
            if (skip > outSize) throw new Exception("UPS fuera de rango");
            outPos += (int) skip;
            while (v.pos < end) {
                int b = p[v.pos++] & 0xFF;
                if (b == 0) { outPos++; break; }
                if (outPos >= out.length) throw new Exception("UPS fuera de rango");
                out[outPos] = (byte) ((outPos < rom.length ? rom[outPos] : 0) ^ b);
                outPos++;
            }
        }
        if (crc32(rom, 0, rom.length) != le32(p, p.length - 12))
            throw new Exception("UPS: CRC de ROM no coincide");
        if (crc32(out, 0, out.length) != le32(p, p.length - 8))
            throw new Exception("UPS: CRC de salida no coincide");
        return out;
    }

    private static byte[] applyBps(byte[] rom, byte[] p) throws Exception {
        if (!startsWith(p, "BPS1") || p.length < 16) throw new Exception("BPS inválido");
        Varint v = new Varint();
        v.pos = 4;
        long inSize = v.read(p);
        int outSize = checkedSize(v.read(p), "BPS");
        long meta = v.read(p);
        if (meta < 0 || v.pos + meta > p.length - 12) throw new Exception("BPS inválido");
        v.pos += (int) meta;
        if (inSize != rom.length)
            throw new Exception("BPS es para otra ROM (tamaño " + inSize + " ≠ " + rom.length + ")");
        if (crc32(p, 0, p.length - 4) != le32(p, p.length - 4))
            throw new Exception("BPS: CRC del parche no coincide");
        byte[] out = new byte[outSize];
        int outPos = 0, srcRel = 0, tgtRel = 0;
        int end = p.length - 12;
        while (v.pos < end && outPos < out.length) {
            long cmd = v.read(p);
            int action = (int) (cmd & 3);
            long lenLong = (cmd >> 2) + 1;
            if (lenLong > out.length) throw new Exception("BPS fuera de rango");
            int len = (int) lenLong;
            if (action == 0) {
                for (int i = 0; i < len; i++) {
                    if (outPos >= out.length || outPos >= rom.length)
                        throw new Exception("BPS fuera de rango");
                    out[outPos] = rom[outPos];
                    outPos++;
                }
            } else if (action == 1) {
                for (int i = 0; i < len; i++) {
                    if (outPos >= out.length || v.pos >= end)
                        throw new Exception("BPS truncado");
                    out[outPos++] = p[v.pos++];
                }
            } else if (action == 2) {
                long d = v.read(p);
                srcRel += ((d & 1) != 0 ? -1 : 1) * (int) (d >> 1);
                for (int i = 0; i < len; i++) {
                    if (outPos >= out.length || srcRel < 0 || srcRel >= rom.length)
                        throw new Exception("BPS fuera de rango");
                    out[outPos++] = rom[srcRel++];
                }
            } else {
                long d = v.read(p);
                tgtRel += ((d & 1) != 0 ? -1 : 1) * (int) (d >> 1);
                for (int i = 0; i < len; i++) {
                    if (outPos >= out.length || tgtRel < 0 || tgtRel >= outPos)
                        throw new Exception("BPS fuera de rango");
                    out[outPos++] = out[tgtRel++];
                }
            }
        }
        if (outPos != out.length) throw new Exception("BPS incompleto");
        if (crc32(rom, 0, rom.length) != le32(p, p.length - 12))
            throw new Exception("BPS: CRC de ROM no coincide");
        if (crc32(out, 0, out.length) != le32(p, p.length - 8))
            throw new Exception("BPS: CRC de salida no coincide");
        return out;
    }

    // ---------- .sav acotado ----------
    /** Escribe 1/2/4 bytes little-endian solo dentro del archivo. */
    static void writeSavValue(byte[] data, int offset, long value, int bytes) throws Exception {
        if (data == null || (bytes != 1 && bytes != 2 && bytes != 4))
            throw new Exception("tamaño .sav inválido");
        if (offset < 0 || offset > data.length - bytes)
            throw new Exception("fuera de la partida .sav");
        for (int i = 0; i < bytes; i++) data[offset + i] = (byte) ((value >> (8 * i)) & 0xFF);
    }

    /**
     * Valida una ventana de frames antes de usar frame % ring.  Tanto el límite
     * inferior como el superior evitan aceptar datos que ya no caben en el
     * anillo o que están demasiado adelantados respecto del emisor local.
     */
    static boolean validFrameWindow(int start, int count, int contiguous,
                                    int nextSample, int ring, int maxCount) {
        if (start < 0 || count < 0 || count > maxCount || ring <= 0) return false;
        if (count == 0) return true;
        long end = (long) start + count - 1L;
        if (end > Integer.MAX_VALUE) return false;
        long lower = Math.max(0L, (long) contiguous - ring + 1L);
        long upper = Math.min(Integer.MAX_VALUE,
                (long) Math.max(0, nextSample) + ring - 1L);
        return start >= lower && end <= upper;
    }

    /** Comprueba la longitud exacta de un paquete de frames de 16 bits. */
    static boolean validFramePayloadLength(int remaining, int fixedBytes, int count) {
        return remaining >= 0 && fixedBytes >= 0 && count >= 0
                && count <= (Integer.MAX_VALUE - fixedBytes) / 2
                && remaining == fixedBytes + count * 2;
    }

    // ---------- Pokémon Gen 3 ----------
    static final class PokemonResult {
        final int valid, total, repaired;
        PokemonResult(int valid, int total, int repaired) {
            this.valid = valid; this.total = total; this.repaired = repaired;
        }
    }

    /** Valida y, si repair, recalcula checksums en el arreglo recibido. */
    static PokemonResult pokemonChecksum(byte[] d, boolean repair) {
        int valid = 0, total = 0, repaired = 0;
        if (d == null || d.length < 131072) return new PokemonResult(0, 0, 0);
        for (int slot = 0; slot < 2; slot++) {
            int base = slot * 0xE000;
            for (int sec = 0; sec < 14; sec++) {
                int off = base + sec * 0x1000;
                if (off + 0x1000 > d.length) continue;
                int id = (d[off + 0xFF4] & 0xFF) | ((d[off + 0xFF5] & 0xFF) << 8);
                int sig = (d[off + 0xFF8] & 0xFF) | ((d[off + 0xFF9] & 0xFF) << 8)
                        | ((d[off + 0xFFA] & 0xFF) << 16) | ((d[off + 0xFFB] & 0xFF) << 24);
                if (sig != 0x08012025 || id > 13) continue;
                total++;
                int sum = 0;
                for (int i = 0; i < 0xF80; i += 4) {
                    int word = (d[off + i] & 0xFF) | ((d[off + i + 1] & 0xFF) << 8)
                            | ((d[off + i + 2] & 0xFF) << 16) | ((d[off + i + 3] & 0xFF) << 24);
                    sum += word;
                }
                int calc = ((sum >> 16) + (sum & 0xFFFF)) & 0xFFFF;
                int stored = (d[off + 0xFF6] & 0xFF) | ((d[off + 0xFF7] & 0xFF) << 8);
                if (calc == stored) valid++;
                else if (repair) {
                    d[off + 0xFF6] = (byte) calc;
                    d[off + 0xFF7] = (byte) (calc >> 8);
                    repaired++;
                    valid++;
                }
            }
        }
        return new PokemonResult(valid, total, repaired);
    }

    // ---------- Fecha local sin java.time (API 26) ----------
    /** Día local (días desde 1970) para un instante y desfase de zona dados. */
    static long epochDay(long millis, long offsetMillis) {
        return Math.floorDiv(millis + offsetMillis, 86400000L);
    }

    // ---------- Turbo / estadísticas ----------
    /** Turbo activo en la mitad del ciclo; periodFrames 2=rapidísimo, 6=suave. */
    static boolean turboOn(long frame, int periodFrames) {
        int period = Math.max(2, Math.min(12, periodFrames));
        return Math.floorMod(frame, period) < Math.max(1, period / 2);
    }

    /** Racha que termina hoy o ayer (días epoch locales ya normalizados). */
    static int streakDays(Set<Long> days, long today) {
        if (days == null || days.isEmpty()) return 0;
        long cursor = days.contains(today) ? today : today - 1;
        if (!days.contains(cursor)) return 0;
        int streak = 0;
        while (days.contains(cursor--)) streak++;
        return streak;
    }

    // ---------- Biblioteca: filtros, azar y tamaños ----------
    /** Hay algún filtro que oculte juegos de la vista «Todos». */
    static boolean hasActiveLibraryFilters(String search, int biblioteca,
                                           String system, String collection, String tag) {
        return biblioteca != 0
                || (search != null && !search.trim().isEmpty())
                || (system != null && !system.trim().isEmpty())
                || (collection != null && !collection.trim().isEmpty())
                || (tag != null && !tag.trim().isEmpty());
    }

    /**
     * Vista de biblioteca (v1.45): 0 Todos, 1 Favoritos, 2 Recientes,
     * 3 Más jugados (solo jugados de verdad), 4 Sin jugar, 5 Con partida.
     * Un índice desconocido se trata como Todos para no esconder juegos.
     */
    static boolean libraryViewMatches(int biblioteca, boolean favorite,
                                      int plays, long seconds, long lastPlayed,
                                      boolean hasSave) {
        boolean played = plays > 0 || seconds > 0 || lastPlayed > 0;
        switch (biblioteca) {
            case 1: return favorite;
            case 2: return lastPlayed > 0;
            case 3: return played;
            case 4: return !played;
            case 5: return hasSave;
            default: return true;
        }
    }

    /** Índice al azar acotado; -1 si la vista actual no tiene juegos. */
    static int randomIndex(int size, long entropy) {
        return size <= 0 ? -1 : (int) Math.floorMod(entropy, (long) size);
    }

    /** Tamaño legible en español, sin depender del idioma del teléfono. */
    static String formatBytes(long bytes) {
        long value = Math.max(0L, bytes);
        if (value < 1024L) return value + " B";
        String[] units = {"KB", "MB", "GB", "TB"};
        double size = value;
        int unit = -1;
        while (size >= 1024.0 && unit < units.length - 1) {
            size /= 1024.0;
            unit++;
        }
        String number = String.format(Locale.ROOT, "%.1f", size).replace('.', ',');
        if (number.endsWith(",0")) number = number.substring(0, number.length() - 2);
        return number + " " + units[unit];
    }

    // ---------- Menú lateral deslizable ----------
    /** Deslizar → desde el borde izquierdo abre el menú (sin robar scroll). */
    static boolean isDrawerOpenSwipe(float downX, float dx, float dy,
                                     float edgePx, float minDxPx) {
        return downX <= edgePx && dx >= minDxPx && Math.abs(dy) <= minDxPx * 0.75f;
    }

    /** Deslizar ← con el menú abierto lo cierra. */
    static boolean isDrawerCloseSwipe(float dx, float dy, float minDxPx) {
        return dx <= -minDxPx && Math.abs(dy) <= minDxPx * 0.75f;
    }

    static Set<Long> parseDays(String raw) {
        TreeSet<Long> out = new TreeSet<>();
        if (raw == null) return out;
        for (String part : raw.split(",")) {
            try {
                long day = Long.parseLong(part.trim());
                if (day > 0) out.add(day);
            } catch (Exception ignored) {}
        }
        return out;
    }
}
