package com.zakponeck.orangegba;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.zip.CRC32;

/** Pruebas JVM sin Android: parches, .sav, checksum Pokémon, turbo y racha. */
public final class SafeLogicTest {
    private static int checks = 0;

    public static void main(String[] args) throws Exception {
        testIps();
        testUps();
        testBps();
        testSavBounds();
        testPokemon();
        testTurboAndStreak();
        testEpochDay();
        testUrlSafety();
        testPackets();
        System.out.println("SafeLogicTest OK: " + checks + " comprobaciones");
    }

    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError(label);
    }

    private static void expectFail(ThrowingRunnable r, String label) {
        checks++;
        try {
            r.run();
        } catch (Exception expected) {
            return;
        }
        throw new AssertionError("debió fallar: " + label);
    }

    private interface ThrowingRunnable { void run() throws Exception; }

    private static void testIps() throws Exception {
        byte[] rom = new byte[16];
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write("PATCH".getBytes("UTF-8"));
        p.write(new byte[]{0, 0, 2, 0, 3, 9, 8, 7});       // escribe en offset 2
        p.write(new byte[]{0, 0, 8, 0, 0, 0, 4, 0x55});    // RLE offset 8, 4 veces
        p.write("EOF".getBytes("UTF-8"));
        byte[] out = SafeLogic.applyPatch(rom, p.toByteArray(), "x.ips");
        check(out[2] == 9 && out[3] == 8 && out[4] == 7, "IPS escritura");
        check(out[8] == 0x55 && out[11] == 0x55, "IPS RLE");
        check(rom[2] == 0, "IPS no toca ROM original");
        expectFail(() -> SafeLogic.applyPatch(rom,
                "PATCH\0\0\2\0\5\1".getBytes("UTF-8"), "x.ips"), "IPS truncado");
    }

    private static void writeVarint(ByteArrayOutputStream out, long value) {
        long v = value;
        while (true) {
            int b = (int) (v & 0x7F);
            v >>= 7;
            if (v == 0) {
                out.write(b | 0x80);
                return;
            }
            out.write(b);
            v--;
        }
    }

    private static long crc(byte[] d) {
        CRC32 c = new CRC32();
        c.update(d);
        return c.getValue();
    }

    private static void writeLe32(ByteArrayOutputStream out, long v) {
        out.write((int) v);
        out.write((int) (v >> 8));
        out.write((int) (v >> 16));
        out.write((int) (v >> 24));
    }

    private static byte[] finishPatch(ByteArrayOutputStream body, byte[] rom, byte[] expected) {
        writeLe32(body, crc(rom));
        writeLe32(body, crc(expected));
        byte[] beforePatchCrc = body.toByteArray();
        writeLe32(body, crc(beforePatchCrc));
        return body.toByteArray();
    }

    private static void testUps() throws Exception {
        byte[] rom = {1, 2, 3, 4};
        byte[] expected = {1, 2, (byte) (3 ^ 0xFF), 4};
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write("UPS1".getBytes("UTF-8"));
        writeVarint(p, rom.length);
        writeVarint(p, expected.length);
        writeVarint(p, 2);       // salta 2 bytes
        p.write(0xFF);           // XOR en offset 2
        p.write(0);              // fin del bloque
        byte[] patch = finishPatch(p, rom, expected);
        check(Arrays.equals(SafeLogic.applyPatch(rom, patch, "x.ups"), expected), "UPS válido");
        byte[] bad = patch.clone();
        bad[bad.length - 5] ^= 1;
        expectFail(() -> SafeLogic.applyPatch(rom, bad, "x.ups"), "UPS CRC corrupto");
        expectFail(() -> SafeLogic.applyPatch(new byte[3], patch, "x.ups"), "UPS otra ROM");
    }

    private static void testBps() throws Exception {
        byte[] rom = {10, 11, 12, 13};
        byte[] expected = {10, 11, 99, 13};
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write("BPS1".getBytes("UTF-8"));
        writeVarint(p, rom.length);
        writeVarint(p, expected.length);
        writeVarint(p, 0);                    // sin metadatos
        writeVarint(p, ((2 - 1) << 2) | 0);   // SourceRead 2
        writeVarint(p, ((1 - 1) << 2) | 1);   // TargetRead 1
        p.write(99);
        writeVarint(p, ((1 - 1) << 2) | 0);   // SourceRead 1 (offset 3)
        byte[] patch = finishPatch(p, rom, expected);
        check(Arrays.equals(SafeLogic.applyPatch(rom, patch, "x.bps"), expected), "BPS válido");
        byte[] bad = patch.clone();
        bad[10] ^= 1;
        expectFail(() -> SafeLogic.applyPatch(rom, bad, "x.bps"), "BPS CRC corrupto");
    }

    private static void testSavBounds() throws Exception {
        byte[] sav = new byte[8];
        SafeLogic.writeSavValue(sav, 4, 0x12345678L, 4);
        check((sav[4] & 0xFF) == 0x78 && (sav[7] & 0xFF) == 0x12, ".sav little-endian");
        expectFail(() -> SafeLogic.writeSavValue(sav, 5, 1, 4), ".sav fuera por la derecha");
        expectFail(() -> SafeLogic.writeSavValue(sav, -1, 1, 1), ".sav offset negativo");
        expectFail(() -> SafeLogic.writeSavValue(sav, 0, 1, 3), ".sav tamaño inválido");
    }

    private static void testPokemon() {
        byte[] sav = new byte[131072];
        int off = 0;
        sav[off + 0xFF4] = 0; // id sección 0
        int sig = 0x08012025;
        sav[off + 0xFF8] = (byte) sig;
        sav[off + 0xFF9] = (byte) (sig >> 8);
        sav[off + 0xFFA] = (byte) (sig >> 16);
        sav[off + 0xFFB] = (byte) (sig >> 24);
        sav[0] = 5; // suma de palabras = 5, checksum correcto = 5; guardado 0
        SafeLogic.PokemonResult before = SafeLogic.pokemonChecksum(sav, false);
        check(before.total == 1 && before.valid == 0, "Pokémon detecta checksum malo");
        SafeLogic.PokemonResult repaired = SafeLogic.pokemonChecksum(sav, true);
        check(repaired.repaired == 1 && repaired.valid == 1, "Pokémon repara checksum");
        check(SafeLogic.pokemonChecksum(sav, false).valid == 1, "Pokémon queda válido");
        check(SafeLogic.pokemonChecksum(new byte[10], true).total == 0, "Pokémon .sav chico");
    }

    private static void testEpochDay() {
        // Mismo resultado que LocalDate (API 26) sin usarlo en la app (Android 7).
        long[] instantes = {0L, 86400000L, 1700000000000L, -86400000L, 4102444800000L};
        long[] desfases = {0L, -6L * 3600000L, 14L * 3600000L, 5L * 3600000L + 1800000L};
        for (long ms : instantes) for (long off : desfases) {
            long esperado = java.time.LocalDate.ofEpochDay(
                    Math.floorDiv(ms + off, 86400000L)).toEpochDay();
            check(SafeLogic.epochDay(ms, off) == esperado, "epochDay " + ms + "/" + off);
        }
        check(SafeLogic.epochDay(0L, -1L) == -1L, "epochDay antes de medianoche local");
    }

    private static void testUrlSafety() throws Exception {
        UrlSafety.requireSafeForCredentials("https://dav.example.com/x.zip", true);
        UrlSafety.requireSafeForCredentials("http://192.168.1.5:8080/x.zip", true);
        UrlSafety.requireSafeForCredentials("http://10.0.0.2/x.zip", true);
        UrlSafety.requireSafeForCredentials("http://172.20.0.2/x.zip", true);
        UrlSafety.requireSafeForCredentials("http://localhost:8080/x.zip", true);
        UrlSafety.requireSafeForCredentials("http://dav.example.com/x.zip", false);
        check(UrlSafety.isLocalHost("192.168.0.1") && !UrlSafety.isLocalHost("8.8.8.8"), "red local");
        check(!UrlSafety.isLocalHost("192.168.0.999") && !UrlSafety.isLocalHost("evil192.168.0.1.com"), "host tramposo");
        expectFail(() -> UrlSafety.requireSafeForCredentials("http://dav.example.com/x.zip", true), "http público con clave");
        expectFail(() -> UrlSafety.requireSafeForCredentials("ftp://192.168.1.5/x", true), "esquema no http");
        expectFail(() -> UrlSafety.requireSafeForCredentials("no es url", true), "url inválida");
    }

    private static void testPackets() {
        check(SafeLogic.validInputPacket(100, 64, 128, 90, 8192), "paquete válido");
        check(SafeLogic.validInputPacket(0, 0, 0, 0, 8192), "paquete vacío");
        check(!SafeLogic.validInputPacket(-1, 1, 2, 0, 8192), "start negativo");
        check(!SafeLogic.validInputPacket(999999, 1, 2, 0, 8192), "start futuro absurdo");
        check(!SafeLogic.validInputPacket(0, 65, 200, 0, 8192), "conteo excesivo");
        check(!SafeLogic.validInputPacket(0, 10, 10, 0, 8192), "bytes insuficientes");
    }

    private static void testTurboAndStreak() {
        check(SafeLogic.turboOn(0, 2) && !SafeLogic.turboOn(1, 2), "turbo rápido alterna");
        check(SafeLogic.turboOn(2, 6) && !SafeLogic.turboOn(4, 6), "turbo suave");
        check(SafeLogic.streakDays(new HashSet<>(Arrays.asList(10L, 11L, 12L)), 12) == 3,
                "racha hasta hoy");
        check(SafeLogic.streakDays(new HashSet<>(Arrays.asList(10L, 11L)), 12) == 2,
                "racha hasta ayer");
        check(SafeLogic.streakDays(new HashSet<>(Arrays.asList(8L, 9L)), 12) == 0,
                "racha rota");
        check(SafeLogic.parseDays("10, x, 12").size() == 2, "parse días tolerante");
    }
}
