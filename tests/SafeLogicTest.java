package com.zakponeck.orangegba;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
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
        testFrameWindows();
        testBackupPolicy();
        testSavBackup();
        testRomPresentation();
        testLibraryPolish();
        testRomRefAndZipIndex();
        testAnalog();
        testHiddenControls();
        testPresentationSize();
        testTapGate();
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

    private static void testFrameWindows() {
        check(SafeLogic.validFramePayloadLength(12 + 6, 12, 3), "payload 2p exacto");
        check(!SafeLogic.validFramePayloadLength(12 + 4, 12, 3), "payload truncado");
        check(!SafeLogic.validFramePayloadLength(12 + 8, 12, 3), "payload con bytes extra");
        check(SafeLogic.validFrameWindow(10, 4, 9, 20, 32, 64), "ventana válida");
        check(!SafeLogic.validFrameWindow(-1, 1, 0, 20, 32, 64), "frame negativo");
        check(!SafeLogic.validFrameWindow(100, 1, 0, 20, 32, 64), "frame demasiado adelantado");
        check(!SafeLogic.validFrameWindow(1, 1, 40, 50, 32, 64), "frame demasiado atrasado");
        check(!SafeLogic.validFrameWindow(Integer.MAX_VALUE, 2, 0, 20, 32, 64), "desborde de frame");
    }

    private static void testBackupPolicy() throws Exception {
        check(Arrays.asList(BackupPolicy.directories()).contains("lua"), "respaldo incluye Lua");
        check(BackupPolicy.directories().length == 5, "respaldo usa un inventario único de cinco carpetas");
        BackupPolicy.requireHttps("https://example.org/webdav/archive.zip");
        expectFail(() -> BackupPolicy.requireHttps("http://example.org/archive.zip"),
                "WebDAV rechaza HTTP");
        expectFail(() -> BackupPolicy.requireHttps("https:///missing-host"),
                "WebDAV exige host");
        expectFail(() -> BackupPolicy.requireHttps("https://user:pass@example.org/dav"),
                "WebDAV no acepta secretos en URL");
    }

    private static void testSavBackup() throws Exception {
        File root = Files.createTempDirectory("orange-gba-save-test").toFile();
        try {
            File sav = new File(root, "game.sav");
            byte[] original = {1, 2, 3, 4};
            Files.write(sav.toPath(), original);
            File backupDir = new File(root, "saves/respaldos-editor");
            File backup = SafeFileOps.editSavWithBackup(sav, backupDir, 1, 9, 1, 123L);
            byte[] updated = {1, 9, 3, 4};
            check(Arrays.equals(Files.readAllBytes(backup.toPath()), original),
                    "respaldo .sav conserva bytes originales");
            check(Arrays.equals(Files.readAllBytes(sav.toPath()), updated),
                    "reemplazo .sav contiene bytes nuevos");
            expectFail(() -> SafeFileOps.editSavWithBackup(sav, backupDir, 3, 1, 2, 124L),
                    "edición fuera de límites no se aplica");
            check(Arrays.equals(Files.readAllBytes(sav.toPath()), updated),
                    "edición inválida no modifica partida");
            File backup2 = SafeFileOps.editSavWithBackup(sav, backupDir, 2, 0xAABB, 2, 123L);
            check(!backup.equals(backup2), "nombres de respaldos no colisionan");
            check(Arrays.equals(Files.readAllBytes(backup2.toPath()), updated),
                    "segundo respaldo guarda la versión inmediatamente anterior");
            byte[] second = {1, 9, (byte) 0xBB, (byte) 0xAA};
            check(Arrays.equals(Files.readAllBytes(sav.toPath()), second),
                    "edición de 2 bytes se escribe little-endian");
            check(!new File(sav.getAbsolutePath() + ".replace-bak").exists(),
                    "no queda reemplazo temporal tras éxito");
        } finally {
            deleteTree(root);
        }
    }

    private static void testRomPresentation() {
        check("GBA".equals(RomPresentation.systemLabel(new File("game.gba"))),
                "presentación detecta GBA");
        check("game".equals(RomPresentation.displayName(new File("game.gba"))),
                "presentación quita extensión");
        check("1 min jugados".equals(RomPresentation.formatPlayTime(60)),
                "presentación formatea tiempo");
    }

    private static void testLibraryPolish() {
        check(!SafeLogic.hasActiveLibraryFilters("", 0, "", "", ""),
                "biblioteca Todos sin filtros");
        check(!SafeLogic.hasActiveLibraryFilters("  ", 0, null, null, null),
                "filtros vacíos no cuentan");
        check(SafeLogic.hasActiveLibraryFilters("zelda", 0, "", "", ""),
                "búsqueda cuenta como filtro");
        check(SafeLogic.hasActiveLibraryFilters("", 1, "", "", ""),
                "Favoritos cuenta como filtro");
        check(SafeLogic.hasActiveLibraryFilters("", 0, "GBC", "", ""),
                "sistema cuenta como filtro");
        check(SafeLogic.hasActiveLibraryFilters("", 0, "", "Pokémon", ""),
                "colección cuenta como filtro");
        check(SafeLogic.hasActiveLibraryFilters("", 0, "", "", "rpg"),
                "etiqueta cuenta como filtro");
        // v1.45 vistas: Más jugados ya no incluye nunca jugados.
        check(SafeLogic.libraryViewMatches(0, false, 0, 0, 0, false), "Todos incluye sin jugar");
        check(SafeLogic.libraryViewMatches(1, true, 0, 0, 0, false), "Favoritos incluye favorito");
        check(!SafeLogic.libraryViewMatches(1, false, 9, 9, 9, true), "Favoritos excluye no favorito");
        check(SafeLogic.libraryViewMatches(2, false, 0, 0, 123, false), "Recientes con fecha");
        check(!SafeLogic.libraryViewMatches(2, false, 3, 60, 0, false), "Recientes sin fecha fuera");
        check(!SafeLogic.libraryViewMatches(3, false, 0, 0, 0, false), "Más jugados excluye nunca jugado");
        check(SafeLogic.libraryViewMatches(3, false, 1, 0, 0, false), "Más jugados por veces");
        check(SafeLogic.libraryViewMatches(3, false, 0, 30, 0, false), "Más jugados por tiempo");
        check(SafeLogic.libraryViewMatches(4, false, 0, 0, 0, false), "Sin jugar incluye nuevo");
        check(!SafeLogic.libraryViewMatches(4, false, 0, 0, 123, false), "Sin jugar excluye jugado");
        check(SafeLogic.libraryViewMatches(5, false, 0, 0, 0, true), "Con partida incluye .sav");
        check(!SafeLogic.libraryViewMatches(5, false, 9, 9, 9, false), "Con partida excluye sin .sav");
        check(SafeLogic.libraryViewMatches(99, false, 0, 0, 0, false), "vista desconocida no esconde");
        check(SafeLogic.randomIndex(0, 123L) == -1, "azar sin juegos");
        check(SafeLogic.randomIndex(-3, 123L) == -1, "azar tamaño inválido");
        check(SafeLogic.randomIndex(196, 0L) == 0, "azar primer juego");
        check(SafeLogic.randomIndex(196, 195L) == 195, "azar último juego");
        check(SafeLogic.randomIndex(196, 196L) == 0, "azar envuelve");
        check(SafeLogic.randomIndex(196, -1L) == 195, "azar entropía negativa");
        check("0 B".equals(SafeLogic.formatBytes(0)), "bytes cero");
        check("1023 B".equals(SafeLogic.formatBytes(1023)), "bytes sin unidad");
        check("1 KB".equals(SafeLogic.formatBytes(1024)), "kilobytes exactos");
        check("1,5 MB".equals(SafeLogic.formatBytes(1536L * 1024L)), "megabytes con coma");
        check("2 GB".equals(SafeLogic.formatBytes(2L * 1024L * 1024L * 1024L)),
                "gigabytes exactos");
        check("0 B".equals(SafeLogic.formatBytes(-99)), "bytes negativos acotados");
        check(SafeLogic.isDrawerOpenSwipe(10f, 90f, 20f, 84f, 192f) == false,
                "deslizar corto no abre menú");
        check(SafeLogic.isDrawerOpenSwipe(10f, 210f, 30f, 84f, 192f),
                "deslizar desde borde abre menú");
        check(!SafeLogic.isDrawerOpenSwipe(300f, 210f, 30f, 84f, 192f),
                "deslizar lejos del borde no abre menú");
        check(!SafeLogic.isDrawerOpenSwipe(10f, 210f, 300f, 84f, 192f),
                "deslizar vertical no abre menú");
        check(SafeLogic.isDrawerCloseSwipe(-210f, 30f, 192f),
                "deslizar izquierda cierra menú");
        check(!SafeLogic.isDrawerCloseSwipe(210f, 30f, 192f),
                "deslizar derecha no cierra menú");
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        file.delete();
    }

    private static void testAnalog() {
        check(SafeLogic.analogMask(0, 0) == 0, "palanca zona muerta");
        check(SafeLogic.analogMask(1, 0) == (1 << 7), "palanca derecha");
        check(SafeLogic.analogMask(0.7f, -0.7f) == ((1 << 4) | (1 << 7)), "palanca diagonal arriba-derecha");
        check(SafeLogic.analogMask(-0.7f, 0.7f) == ((1 << 5) | (1 << 6)), "palanca diagonal abajo-izquierda");
    }

    private static void testHiddenControls() {
        check(SafeLogic.controlShown(true, false, false), "botón normal visible en juego");
        check(!SafeLogic.controlShown(true, true, false), "botón oculto no se dibuja en juego");
        check(SafeLogic.controlShown(true, true, true), "botón oculto fantasma en editar");
        check(!SafeLogic.controlShown(false, false, true), "control que no aplica no sale ni editando");
        check(!SafeLogic.controlShown(false, true, true), "oculto que no aplica tampoco fantasma");
        check(SafeLogic.isEditTap(3f, 4f, 200, 36f), "toque corto abre ocultar/mostrar");
        check(!SafeLogic.isEditTap(80f, 0f, 200, 36f), "arrastre no abre ocultar/mostrar");
        check(!SafeLogic.isEditTap(0f, 0f, 900, 36f), "mantener presionado no es toque");
    }

    private static void testRomRefAndZipIndex() throws Exception {
        RomRef ref = new RomRef("zip", "content://docs/tree/primary%3AGames",
                "Juegos/Pokémon Esmeralda [E].gba", 16777216L, 123456789L);
        RomRef back = RomRef.parse(ref.encode());
        check(back != null && "zip".equals(back.kind)
                && back.source.equals(ref.source) && back.entry.equals(ref.entry)
                && back.size == ref.size && back.crc == ref.crc,
                "marcador referencia ZIP ida y vuelta");
        check(RomRef.parse("esto no es un marcador") == null,
                "ROM real no se confunde con referencia");
        // v1.48: descargas repetidas « (2)» = mismo juego, sin duplicar.
        check("Cristales-del-Cielo.gba".equals(
                RomRef.stripCopySuffix("Cristales-del-Cielo (2).gba")),
                "sufijo (2) de descarga se quita");
        check("Cristales-del-Cielo.gba".equals(
                RomRef.stripCopySuffix("Cristales-del-Cielo (12).gba")),
                "sufijo (12) de descarga se quita");
        check(RomRef.sameGameName("Cristales-del-Cielo (7).gba",
                "cristales-del-cielo.gba"), "mismo juego con (7)");
        check(!RomRef.sameGameName("Cristales-del-Cielo.gba",
                "Otro-Juego.gba"), "juegos distintos no se fusionan");
        check("Juego (USA).gba".equals(
                RomRef.stripCopySuffix("Juego (USA).gba")),
                "sufijo de región no se quita");
        RomRef updated = new RomRef("raw",
                "file:///storage/emulated/0/Download/Cristales-del-Cielo%20(2).gba",
                "", 4194304L, -1, 123456789L);
        RomRef updatedBack = RomRef.parse(updated.encode());
        check(updatedBack != null && updatedBack.size == 4194304L
                && updatedBack.mtime == 123456789L,
                "referencia 4 MB con fecha ida y vuelta");
        File dir = Files.createTempDirectory("orange-ref").toFile();
        File marker = new File(dir, "Juego.gba");
        check(ref.writeTo(marker) && marker.length() < 1024
                && RomRef.isRef(marker) && RomRef.displaySize(marker) == ref.size,
                "marcador ligero con tamaño real");
        // ZIP real: índice central sin descomprimir.
        File zipFile = new File(dir, "juegos.zip");
        byte[] rom = new byte[4096];
        Arrays.fill(rom, (byte) 7);
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(
                new java.io.FileOutputStream(zipFile))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("Juegos/Juego [E].gba"));
            zip.write(rom);
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("leeme.txt"));
            zip.write(1);
            zip.closeEntry();
        }
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(zipFile, "r")) {
            java.util.List<ZipIndex.Entry> entries = ZipIndex.read(raf.getChannel());
            check(entries.size() == 2
                    && entries.get(0).name.endsWith("Juego [E].gba")
                    && entries.get(0).size == rom.length
                    && entries.get(0).crc == crc(rom),
                    "índice ZIP central nombre/tamaño/CRC");
        }
    }

    private static void testTapGate() {
        TapGate gate = new TapGate();
        check(gate.tryAcquire("play", 1000, 1500), "primer toque pasa");
        check(!gate.tryAcquire("play", 1100, 1500), "doble toque bloqueado");
        check(gate.tryAcquire("menu", 1100, 700), "otra clave no bloqueada");
        check(!gate.tryAcquire("play", 2499, 1500), "dentro de ventana bloqueado");
        check(gate.tryAcquire("play", 2500, 1500), "tras ventana pasa");
        gate.reset("play");
        check(gate.tryAcquire("play", 2600, 1500), "reset libera la clave");
        check(gate.tryAcquire(null, 2600, 700), "clave nula no bloquea");
    }

    private static void testPresentationSize() {
        // Original: sin reescalar. GBA 240x160 -> 480p/720p/1080p proporcionales.
        check(java.util.Arrays.equals(SafeLogic.presentationSize(240, 160, 0), new int[]{240, 160}), "presentación original GBA");
        check(java.util.Arrays.equals(SafeLogic.presentationSize(240, 160, 480), new int[]{720, 480}), "presentación 480p GBA");
        check(java.util.Arrays.equals(SafeLogic.presentationSize(240, 160, 720), new int[]{1080, 720}), "presentación 720p GBA");
        check(java.util.Arrays.equals(SafeLogic.presentationSize(240, 160, 1080), new int[]{1620, 1080}), "presentación 1080p GBA");
        // GB/GBC 160x144 y SGB 256x224 conservan proporción; inválidos no explotan.
        check(java.util.Arrays.equals(SafeLogic.presentationSize(160, 144, 720), new int[]{800, 720}), "presentación 720p GB");
        check(java.util.Arrays.equals(SafeLogic.presentationSize(256, 224, 480), new int[]{549, 480}), "presentación 480p SGB");
        check(java.util.Arrays.equals(SafeLogic.presentationSize(0, 0, 720), new int[]{0, 0}), "presentación inválida");
    }
}
