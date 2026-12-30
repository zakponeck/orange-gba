package com.zakponeck.orangegba;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.provider.OpenableColumns;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.FileInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_ROM = 1, REQ_COVER = 2, REQ_BACKUP_OUT = 3, REQ_BACKUP_IN = 4, REQ_FOLDER = 5, REQ_SAV_OUT = 6, REQ_SAV_IN = 7, REQ_BIOS = 8, REQ_RELINK = 9;
    private Prefs prefs;
    private File romDir, coverDir;
    private List<File> roms = new ArrayList<>();
    private File coverTarget;
    private File savTarget;
    private File relinkTarget;
    private String biosTargetName = "gba_bios.bin";
    private int biosTargetSize = 16384;
    private GridView grid;
    private ListView list;
    private TextView empty;
    private TextView subtitle;
    private Button emptyAdd;
    private Button emptyScan;
    private TextView scanStatus;
    private android.widget.ProgressBar scanProgress;
    private boolean autoScanDone = false;
    private volatile boolean coversGenerating = false;
    private long lastCoverScanMs = 0;
    private int lastCoverScanCount = -1;
    private volatile boolean bulkCoversCancel = false;
    private final java.util.concurrent.atomic.AtomicBoolean scanning =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private int totalRoms = 0;
    private boolean pendingSystemScan = false;
    private volatile String lastScanError = "";
    private String searchQuery = "";
    /** Carátulas fuera del hilo UI; hilos según núcleos/RAM del celular. */
    private java.util.concurrent.ExecutorService coverExec;
    /** Celdas esperando cada carátula: si dos celdas piden la misma, ambas la reciben. */
    private final java.util.Map<String, java.util.List<ImageView>> coversWaiting =
            java.util.Collections.synchronizedMap(new java.util.HashMap<>());
    /** Caché de carátulas dimensionada a la RAM real (gama baja incluida). */
    private android.util.LruCache<String, Bitmap> coverCache;
    private android.widget.EditText searchInput;
    /** Búsqueda en vivo con pausa: no refiltra en cada tecla ni pierde foco. */
    private final android.os.Handler searchHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable searchPending;
    /** Datos de tarjeta ya calculados: evita 10 exists() y prefs por celda al desplazar. */
    private final java.util.Map<String, String> gameInfoCache = new java.util.HashMap<>();
    private final java.util.Map<String, Boolean> favoriteCache = new java.util.HashMap<>();
    /** Metadatos de portada (mtime:tamaño) ya leídos: getView no toca disco al desplazar. */
    private final java.util.Map<String, String> coverMetaCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** Juego más reciente ya calculado en refresh(): el drawer no re-escanea disco. */
    private File recentRomCache;
    private boolean recentRomKnown = false;
    /** ROM recién importada a resaltar/desplazar (nombre de archivo). */
    private String highlightRom = "";
    private View drawerView, drawerScrim;
    // v1.42: guarda anti doble-toque (jugar, selectores y menús).
    private final TapGate tapGate = new TapGate();
    private boolean gate(String key, long windowMs) {
        return tapGate.tryAcquire(key,
                android.os.SystemClock.elapsedRealtime(), windowMs);
    }
    private boolean drawerOpen = false;
    /** Drawer perezoso: no se construye (30+ botones) hasta abrirlo por 1ª vez. */
    private android.widget.FrameLayout frameRoot;
    private android.widget.FrameLayout.LayoutParams drawerLp;
    private int insetL, insetT, insetB;
    private float drawerDownX, drawerDownY;
    private boolean drawerSwipeHandled = false;
    /** Evita el doble refresh de arranque (buildUi + onResume seguidos). */
    private long lastRefreshMs = 0;
    /** Texto de búsqueda normalizado por juego: teclear no re-normaliza 196 nombres. */
    private final java.util.Map<String, String> searchTextCache = new java.util.HashMap<>();
    /** Vista de biblioteca cacheada: getView no lee prefs por celda al desplazar. */
    private int currentVista = 0;
    /** Nombres importados en la importación manual en curso (nueva/ya existía). */
    private final List<String> importNewNames = new ArrayList<>();
    private final List<String> importExistingNames = new ArrayList<>();
    private volatile boolean recordingImport = false;
    /** Conversión de copias internas a referencias (liberar espacio). */
    private volatile int lastConverted = 0;
    private volatile long lastFreedBytes = 0;
    /** Duplicados « (2)» fusionados en el último escaneo (v1.48). */
    private volatile int lastDeduped = 0;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        initDeviceBudget();
        prefs = new Prefs(this);
        romDir = new File(getFilesDir(), "roms"); romDir.mkdirs();
        coverDir = new File(getFilesDir(), "covers"); coverDir.mkdirs();
        // Temporales de sesiones anteriores (multijugador/7z/RAR): nunca
        // deben quedarse ocupando datos como si fueran juegos importados.
        new Thread(() -> {
            RomLoader.cleanupTemps(this);
            // v1.48: duplicados « (2)» de descargas anteriores se
            // fusionan al abrir, sin esperar a un escaneo.
            if (dedupeLibraryDuplicates() > 0) postUi(this::refresh);
        }).start();
        buildUi();
        autoScanSavedFolder();
        handleShortcutIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShortcutIntent(intent);
    }

    /** Acceso directo de pantalla de inicio: entra directo al juego. */
    private void handleShortcutIntent(Intent intent) {
        if (intent == null) return;
        String path = intent.getStringExtra("shortcutRom");
        if (path == null) return;
        intent.removeExtra("shortcutRom");
        File rom = new File(path);
        if (rom.exists()) play(rom);
        else Toast.makeText(this, "Ese juego ya no está en la biblioteca",
                Toast.LENGTH_LONG).show();
    }

    /**
     * Presupuesto según el equipo: en celulares de gama baja o con poca RAM
     * se usan menos hilos y una caché chica para no cerrar por memoria;
     * en gama media/alta se conserva la fluidez de la biblioteca.
     * La GPU (Mali/Adreno/PowerVR) no manda: el render es por software
     * RGB565, sin OpenGL/Vulkan que pueda fallar por driver.
     */
    private void initDeviceBudget() {
        int cacheMb = 16;
        int threads = 4;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager)
                    getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                int memoryClass = am.getMemoryClass();
                cacheMb = Math.max(4, Math.min(16, memoryClass / 8));
                if (am.isLowRamDevice()) {
                    cacheMb = Math.min(cacheMb, 6);
                    threads = 2;
                }
            }
        } catch (Exception ignored) {}
        int cores = Runtime.getRuntime().availableProcessors();
        if (cores > 0 && cores <= 4) threads = Math.min(threads, 2);
        // Cola acotada: desplazar una biblioteca enorme no acumula cientos
        // de decodificaciones viejas que gastan batería y memoria.
        java.util.concurrent.ThreadPoolExecutor exec =
                new java.util.concurrent.ThreadPoolExecutor(threads, threads,
                        20, java.util.concurrent.TimeUnit.SECONDS,
                        new java.util.concurrent.LinkedBlockingQueue<>(64),
                        new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
        // Sin esto los hilos núcleo quedan vivos para siempre tras la 1ª portada.
        exec.allowCoreThreadTimeOut(true);
        coverExec = exec;
        coverCache = new android.util.LruCache<String, Bitmap>(cacheMb * 1024 * 1024) {
            @Override protected int sizeOf(String key, Bitmap bmp) {
                return bmp.getByteCount();
            }
        };
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (coverCache != null) {
            if (level >= TRIM_MEMORY_MODERATE) coverCache.evictAll();
            else if (level >= TRIM_MEMORY_UI_HIDDEN) coverCache.trimToSize(
                    Math.max(1, coverCache.maxSize() / 2));
        }
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration cfg) {
        super.onConfigurationChanged(cfg);
        // Al girar no perder lo escrito en búsqueda aunque aún no se pulse Buscar.
        if (searchInput != null) searchQuery = searchInput.getText().toString().trim();
        // Tablet, plegable, TV o giro: reconstruir biblioteca sin perder
        // búsqueda/filtros (viven en prefs/campos, no en la vista).
        if (prefs != null) buildUi();
    }

    /** Carpetas SAF guardadas (varias; migra la única de versiones anteriores). */
    private java.util.List<Uri> savedFolders() {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        String legacy = prefs.texto("carpetaRoms", "");
        if (!legacy.isEmpty()) set.add(legacy);
        for (String line : prefs.texto("carpetasRoms", "").split("\n"))
            if (!line.trim().isEmpty()) set.add(line.trim());
        java.util.List<Uri> out = new ArrayList<>();
        for (String u : set) out.add(Uri.parse(u));
        return out;
    }

    private void saveFolder(Uri tree) {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        for (Uri u : savedFolders()) set.add(u.toString());
        set.add(tree.toString());
        prefs.set("carpetasRoms", Compat.join("\n", set));
        prefs.set("carpetaRoms", tree.toString());
    }

    private boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** Escaneo completo: carpetas guardadas y, con permiso, teléfono + SD. */
    private void scanEverything(boolean manual) {
        if (!scanning.compareAndSet(false, true)) {
            if (manual) Toast.makeText(this, "Ya hay un escaneo en curso…", Toast.LENGTH_SHORT).show();
            return;
        }
        lastScanError = "";
        lastConverted = 0;
        lastFreedBytes = 0;
        lastDeduped = 0;
        updateScanUi();
        if (manual) Toast.makeText(this, "🔎 Escaneando ROMs del teléfono, SD y carpetas…",
                Toast.LENGTH_LONG).show();
        new Thread(() -> {
            int[] counts = {0, 0};
            try {
                // v1.48: fusionar duplicados « (2)» de descargas anteriores
                // antes de escanear, para que el escaneo actualice la
                // entrada única con la versión más reciente.
                lastDeduped = dedupeLibraryDuplicates();
                for (Uri tree : savedFolders()) {
                    int[] c = scanFolder(tree);
                    counts[0] += c[0]; counts[1] += c[1];
                }
                if (hasAllFilesAccess()) {
                    int[] c = scanStorageRoots();
                    counts[0] += c[0]; counts[1] += c[1];
                    prefs.set("ultimoEscaneoSistemaNum", String.valueOf(System.currentTimeMillis()));
                } else if (manual && savedFolders().isEmpty()) {
                    lastScanError = "Sin acceso a todos los archivos ni carpeta elegida: "
                            + "toca «Escanear sistema» y concede el permiso, o elige una carpeta.";
                }
            } finally { scanning.set(false); postUi(this::updateScanUi); }
            int[] fc = counts;
            postUi(() -> {
                refresh();
                String msg = "🔎 Escaneo: " + fc[0] + " ROM(s) nuevas · " + fc[1]
                        + " ya existían/ignoradas · " + totalRoms + " en la biblioteca"
                        + (lastConverted > 0
                                ? "\n🧹 " + lastConverted + " copia(s) interna(s) convertidas "
                                        + "a referencia ZIP/original sin duplicar · liberados "
                                        + SafeLogic.formatBytes(lastFreedBytes)
                                        + " (partidas y estados intactos)"
                                : "")
                        + (lastDeduped > 0
                                ? "\n🧩 " + lastDeduped + " duplicado(s) « (2)» "
                                        + "fusionado(s) en su juego (partida "
                                        + "y estados conservados)"
                                : "");
                if (!lastScanError.isEmpty()) msg += "\n⚠ " + lastScanError;
                if (manual || fc[0] > 0 || !lastScanError.isEmpty())
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    /** Pide acceso a todos los archivos para analizar todo el teléfono/SD. */
    private void requestSystemScan() {
        if (hasAllFilesAccess()) { scanEverything(true); return; }
        if (Build.VERSION.SDK_INT < 30) {
            pendingSystemScan = true;
            requestPermissions(new String[]{
                    android.Manifest.permission.READ_EXTERNAL_STORAGE}, 42);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("🔎 Escanear todo el teléfono y la SD")
                .setMessage("Para encontrar todas tus ROMs .gba/.gb/.gbc/.sgb y "
                        + ".zip/.7z/.rar en cualquier carpeta, Android pide conceder "
                        + "«Acceso a todos los archivos» a Orange GBA. Solo se leen "
                        + "ROMs y carátulas con el mismo nombre; no se borra nada.\n\n"
                        + "Si prefieres no concederlo, elige carpetas con «Agregar carpeta».")
                .setPositiveButton("Conceder permiso", (d, w) -> {
                    pendingSystemScan = true;
                    try {
                        Intent i = new Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    } catch (Exception e) {
                        try { startActivity(new Intent(
                                Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                        catch (Exception e2) {
                            Toast.makeText(this, "No se pudo abrir Ajustes: elige una carpeta de ROMs",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                })
                .setNeutralButton("Elegir carpeta", (d, w) -> pickRomFolder())
                .setNegativeButton("Cancelar", null)
                .show();
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == 42 && pendingSystemScan) {
            pendingSystemScan = false;
            if (hasAllFilesAccess()) scanEverything(true);
            else Toast.makeText(this, "Permiso denegado: elige una carpeta de ROMs para escanearla",
                    Toast.LENGTH_LONG).show();
        }
    }

    /** Escaneo automático al iniciar: carpetas siempre; sistema cada 6 h. */
    private void autoScanSavedFolder() {
        if (autoScanDone) return;
        // Migración 1.38: si aún hay copias internas y ya hay acceso a las
        // carpetas/teléfono, un escaneo las convierte a referencias y libera
        // el espacio duplicado sin tocar partidas. Una sola vez automática;
        // después queda el botón «Liberar espacio» del menú.
        boolean migrationDue = !prefs.opcion("zipRefMig138", false)
                && hasInternalCopies()
                && (!savedFolders().isEmpty() || hasAllFilesAccess());
        if (migrationDue) {
            prefs.set("zipRefMig138", "1");
            autoScanDone = true;
            scanEverything(true);
            return;
        }
        if (!prefs.escaneoAutomatico()) return;
        boolean systemDue = hasAllFilesAccess()
                && System.currentTimeMillis() - ultimoEscaneoSistema() > 6L * 3600 * 1000;
        if (savedFolders().isEmpty() && !systemDue) return;
        autoScanDone = true;
        scanEverything(false);
    }

    private boolean hasInternalCopies() {
        File[] files = romDir == null ? null : romDir.listFiles();
        if (files == null) return false;
        for (File f : files) {
            String low = f.getName().toLowerCase(java.util.Locale.ROOT);
            if ((low.endsWith(".gba") || low.endsWith(".gb") || low.endsWith(".gbc")
                    || low.endsWith(".sgb")) && !RomRef.isRef(f)) return true;
        }
        return false;
    }

    /** Limpieza visible: temporales + convertir copias a referencias. */
    private void showFreeSpace() {
        if (!gate("free-space", 700)) return;
        long internal = 0, referenced = 0;
        int copies = 0, refs = 0;
        File[] files = romDir.listFiles();
        if (files != null) for (File f : files) {
            String low = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (!(low.endsWith(".gba") || low.endsWith(".gb") || low.endsWith(".gbc")
                    || low.endsWith(".sgb"))) continue;
            if (RomRef.isRef(f)) { refs++; referenced += Math.max(0, RomRef.displaySize(f)); }
            else { copies++; internal += f.length(); }
        }
        long temps = 0;
        File cache = getCacheDir();
        File[] cacheFiles = cache == null ? null : cache.listFiles();
        if (cacheFiles != null) for (File f : cacheFiles) {
            if (f.isDirectory() && f.getName().equals("romtemp")) {
                File[] inner = f.listFiles();
                if (inner != null) for (File g : inner) if (g.isFile()) temps += g.length();
            } else if (f.getName().startsWith("orange-archive")) temps += f.length();
        }
        String msg = "ZIP y ROMs se leen desde tu archivo original, sin "
                + "descomprimirlos ni duplicarlos en los datos de Orange GBA.\n\n"
                + "🔗 Referencias sin duplicar: " + refs + " juego(s) · "
                + SafeLogic.formatBytes(referenced) + " en tus archivos originales\n"
                + "💾 Copias internas antiguas: " + copies + " juego(s) · "
                + SafeLogic.formatBytes(internal) + " ocupando datos de la app\n"
                + "🗑 Temporales en caché: " + SafeLogic.formatBytes(temps)
                + " (borrar caché sí los quita; las copias internas están en datos)\n\n"
                + "«Liberar espacio» borra temporales y reescanea tus carpetas/"
                + "teléfono/SD: cada copia que coincida con su ZIP/ROM original "
                + "(tamaño y CRC) se convierte en referencia y se libera su espacio. "
                + "No se borran originales, partidas ni estados.";
        new AlertDialog.Builder(this)
                .setTitle("🧹 Liberar espacio · ZIP sin duplicar")
                .setMessage(msg)
                .setPositiveButton("Liberar espacio", (d, w) -> {
                    new Thread(() -> {
                        long freed = RomLoader.cleanupTemps(this);
                        postUi(() -> {
                            if (freed > 0) Toast.makeText(this,
                                    "🧹 Temporales borrados: "
                                            + SafeLogic.formatBytes(freed),
                                    Toast.LENGTH_LONG).show();
                            if (!savedFolders().isEmpty() || hasAllFilesAccess())
                                scanEverything(true);
                            else requestSystemScan();
                        });
                    }).start();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private long ultimoEscaneoSistema() {
        try { return Long.parseLong(prefs.texto("ultimoEscaneoSistemaNum", "0")); }
        catch (Exception e) { return 0; }
    }

    private void pickRomFolder() {
        if (!gate("pick-folder", 900)) return;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(pick, REQ_FOLDER);
    }

    @Override protected void onResume() {
        super.onResume();
        tapGate.reset("play");
        // Nube automática WebDAV (si Brandon la activó, máx. 1 vez/hora):
        // sin activarla no se crea ni el hilo en cada regreso a la biblioteca.
        if (prefs.texto("cloudAuto", "0").equals("1")
                && !prefs.texto("webdavUrl", "").isEmpty()) new Thread(() -> {
            String msg = CloudSync.autoUploadIfDue(this);
            if (msg != null) runOnUiThread(() ->
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
        }).start();
        // Al arrancar buildUi() ya refrescó hace milisegundos: repetirlo
        // re-leía la carpeta de 196 juegos y re-ordenaba sin necesidad.
        // Al volver de un juego/pantalla (más de 1,2 s) sí se refresca.
        if (System.currentTimeMillis() - lastRefreshMs > 1200) refresh();
        if (pendingSystemScan && hasAllFilesAccess()) {
            pendingSystemScan = false;
            scanEverything(true);
        }
    }

    private int fondo() { return Prefs.TEMA_FONDO[prefs.tema()]; }
    private int acento() { return Prefs.TEMA_ACENTO[prefs.tema()]; }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }


    private void updateScanUi() {
        boolean active = scanning.get();
        if (scanStatus != null) scanStatus.setVisibility(active ? View.VISIBLE : View.GONE);
        if (scanProgress != null) scanProgress.setVisibility(active ? View.VISIBLE : View.GONE);
    }


    private int stateCount(File rom) {
        File states = new File(getFilesDir(), "states");
        int count = 0;
        for (int slot = 1; slot <= 10; slot++)
            if (new File(states, rom.getName() + ".state" + slot).exists()) count++;
        return count;
    }

    private boolean hasSav(File rom) {
        return new File(new File(getFilesDir(), "saves"), rom.getName() + ".sav").exists();
    }


    private String gameInfoLine(File rom) {
        String cached = gameInfoCache.get(rom.getName());
        if (cached != null) return cached;
        String info = RomPresentation.systemLabel(rom) + " · " + RomPresentation.formatPlayTime(prefs.segundos(rom.getName()))
                + " · " + stateCount(rom) + "/10 estados"
                + (hasSav(rom) ? " · partida .sav ✓" : "");
        gameInfoCache.put(rom.getName(), info);
        return info;
    }

    private boolean isFavorite(File rom) {
        Boolean cached = favoriteCache.get(rom.getName());
        if (cached != null) return cached;
        boolean favorite = prefs.favorito(rom.getName());
        favoriteCache.put(rom.getName(), favorite);
        return favorite;
    }

    private File mostRecentRom() {
        if (recentRomKnown) return recentRomCache;
        File best = null; long bestTime = 0;
        for (File f : romFilesSorted()) {
            long t = prefs.ultimo(f.getName());
            if (t > bestTime) { bestTime = t; best = f; }
        }
        recentRomCache = best; recentRomKnown = true;
        return best;
    }

    private Button homeChip(String text, boolean selected, View.OnClickListener click) {
        Button b = chip(text);
        if (selected) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0x33FFFFFF); bg.setCornerRadius(dp(19));
            bg.setStroke(dp(2), acento());
            b.setBackground(bg); b.setTextColor(Color.WHITE);
            b.setTypeface(null, android.graphics.Typeface.BOLD);
        }
        b.setOnClickListener(click);
        return b;
    }

    /** Continuar jugando compacto: una sola fila fina sobre la biblioteca. */
    private View buildHomeSection() {
        File recent = mostRecentRom();
        if (recent == null) return new View(this);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.leftMargin = dp(12); cardLp.rightMargin = dp(12); cardLp.bottomMargin = dp(8);
        card.setLayoutParams(cardLp);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x1AFFFFFF); bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), 0x33FFFFFF);
        card.setBackground(bg);
        TextView playIcon = new TextView(this);
        playIcon.setText("▶");
        playIcon.setTextColor(acento()); playIcon.setTextSize(15);
        playIcon.setPadding(0, 0, dp(10), 0);
        card.addView(playIcon);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(RomPresentation.displayName(recent));
        name.setTextColor(Color.WHITE); name.setTextSize(15);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(name);
        TextView info = new TextView(this);
        info.setText("Continuar · " + gameInfoLine(recent));
        info.setTextColor(0xFFBBBBBB); info.setTextSize(12); info.setMaxLines(1);
        info.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(info);
        card.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button menu = chip("⋮");
        menu.setContentDescription("Opciones de " + RomPresentation.displayName(recent));
        menu.setOnClickListener(v -> romMenu(recent));
        card.addView(menu);
        card.setContentDescription("Continuar jugando " + RomPresentation.displayName(recent));
        card.setOnClickListener(v -> play(recent));
        card.setOnLongClickListener(v -> { romMenu(recent); return true; });
        return card;
    }

    /** Fila de filtros compacta: biblioteca y orden sin ocupar la pantalla. */
    private View buildFilterRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(12), 0, dp(12), dp(8));
        int bib = prefs.biblioteca();
        Button[] views = {
                homeChip("🎮 Todos", bib == 0, v -> { prefs.set("biblioteca", 0); buildUi(); }),
                homeChip("🕘 Recientes", bib == 2, v -> { prefs.set("biblioteca", 2); buildUi(); }),
                homeChip("★ Favoritos", bib == 1, v -> { prefs.set("biblioteca", 1); buildUi(); }),
                homeChip("🔥 Más jugados", bib == 3, v -> { prefs.set("biblioteca", 3); buildUi(); }),
                homeChip("🆕 Sin jugar", bib == 4, v -> { prefs.set("biblioteca", 4); buildUi(); }),
                homeChip("💾 Con partida", bib == 5, v -> { prefs.set("biblioteca", 5); buildUi(); })};
        for (int i = 0; i < views.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(6);
            row.addView(views[i], lp);
        }
        Button sort = chip("⇅ " + Prefs.ORDENES[prefs.orden()]);
        sort.setOnClickListener(v -> choose("Ordenar biblioteca", Prefs.ORDENES, prefs.orden(),
                i -> { prefs.set("orden", i); buildUi(); }));
        LinearLayout.LayoutParams lpSort = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSort.leftMargin = dp(6);
        row.addView(sort, lpSort);
        String sistemaSel = prefs.texto("sistemaSel", "");
        Button systemFilter = chip("🎮 " + (sistemaSel.isEmpty() ? "Sistema" : sistemaSel));
        systemFilter.setOnClickListener(v -> {
            String[] opts = {"Todos los sistemas", "GBA", "GBC", "GB", "SGB"};
            String cur = prefs.texto("sistemaSel", "");
            int idx = 0;
            for (int i = 1; i < opts.length; i++) if (opts[i].equals(cur)) idx = i;
            choose("Filtrar por sistema", opts, idx, i -> {
                prefs.set("sistemaSel", i == 0 ? "" : opts[i]);
                buildUi();
            });
        });
        LinearLayout.LayoutParams lpSystem = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpSystem.leftMargin = dp(6);
        row.addView(systemFilter, lpSystem);
        Button view = chip("▦ Vista");
        view.setOnClickListener(v -> choose("Vista de biblioteca", Prefs.VISTAS, prefs.vista(),
                i -> { prefs.set("vista", i); buildUi(); }));
        LinearLayout.LayoutParams lpView = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpView.leftMargin = dp(6);
        row.addView(view, lpView);
        return scrollableRow(row);
    }

    /** Barra lateral deslizable (☰): todo lo demás vive aquí, no sobre la biblioteca. */
    private View buildDrawer() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(18), dp(14), dp(18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fondo()); bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), 0x33FFFFFF);
        box.setBackground(bg);
        LinearLayout drawerHeader = new LinearLayout(this);
        drawerHeader.setOrientation(LinearLayout.HORIZONTAL);
        drawerHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("🍊 Orange GBA " + appVersion());
        title.setTextColor(Color.WHITE); title.setTextSize(17);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        drawerHeader.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button closeBtn = chip("✕");
        closeBtn.setContentDescription("Cerrar menú lateral");
        closeBtn.setOnClickListener(v -> closeDrawer(true));
        drawerHeader.addView(closeBtn);
        box.addView(drawerHeader);
        TextView credits = new TextView(this);
        credits.setText("zakponeck · vargvikernes05@gmail.com\nNúcleo mGBA (MPL-2.0) · sin juegos ni BIOS");
        credits.setTextColor(0xFFAAAAAA); credits.setTextSize(12);
        credits.setPadding(0, dp(2), 0, dp(10));
        box.addView(credits);
        File recent = mostRecentRom();
        if (recent != null) {
            addDrawerSection(box, "SEGUIR JUGANDO");
            addDrawerItem(box, "▶ " + RomPresentation.displayName(recent), false,
                    v -> { closeDrawer(false); play(recent); });
        }
        addDrawerSection(box, "BUSCAR");
        box.addView(buildSearchRow());
        int bib = prefs.biblioteca();
        addDrawerSection(box, "BIBLIOTECA");
        addDrawerItem(box, "🎮 Todos", bib == 0, v -> { prefs.set("biblioteca", 0); buildUi(); });
        addDrawerItem(box, "🕘 Recientes", bib == 2, v -> { prefs.set("biblioteca", 2); buildUi(); });
        addDrawerItem(box, "★ Favoritos", bib == 1, v -> { prefs.set("biblioteca", 1); buildUi(); });
        addDrawerItem(box, "🔥 Más jugados", bib == 3, v -> { prefs.set("biblioteca", 3); buildUi(); });
        addDrawerItem(box, "🆕 Sin jugar", bib == 4, v -> { prefs.set("biblioteca", 4); buildUi(); });
        addDrawerItem(box, "💾 Con partida (.sav)", bib == 5, v -> { prefs.set("biblioteca", 5); buildUi(); });
        addDrawerItem(box, "＋ Agregar ROMs", false, v -> { closeDrawer(false); pickRoms(); });
        addDrawerItem(box, "🔎 Escanear sistema y SD", false,
                v -> { closeDrawer(false); requestSystemScan(); });
        int nFolders = savedFolders().size();
        addDrawerItem(box, nFolders == 0 ? "📁 Agregar carpeta de ROMs"
                : "📁 Carpetas (" + nFolders + ") · escanear", false, v -> {
            closeDrawer(false);
            if (savedFolders().isEmpty()) pickRomFolder();
            else new AlertDialog.Builder(this).setTitle("ROMs: escanear")
                    .setItems(new String[]{"🔎 Escanear teléfono, SD y carpetas",
                            "📁 Escanear solo carpetas guardadas (" + savedFolders().size() + ")",
                            "➕ Agregar otra carpeta",
                            "↻ Refrescar biblioteca"}, (d, w) -> {
                        if (w == 0) requestSystemScan();
                        else if (w == 1) scanEverything(true);
                        else if (w == 2) pickRomFolder();
                        else { refresh(); Toast.makeText(this,
                                totalRoms + " juego(s) en la biblioteca", Toast.LENGTH_SHORT).show(); }
                    }).show();
        });
        addDrawerItem(box, "🧹 Liberar espacio · ZIP sin duplicar", false,
                v -> { closeDrawer(false); showFreeSpace(); });
        addDrawerItem(box, "↻ Refrescar", false, v -> {
            closeDrawer(false); refresh();
            Toast.makeText(this, totalRoms + " juego(s) en la biblioteca",
                    Toast.LENGTH_SHORT).show();
        });
        addDrawerSection(box, "JUGAR");
        addDrawerItem(box, "🎲 Juego al azar · vista actual", false,
                v -> playRandomGame());
        addDrawerItem(box, "🔗 Multijugador", false,
                v -> { closeDrawer(false); showMultiplayerMenu(); });
        addDrawerItem(box, "📶 WiFi · Crear partida", false,
                v -> { closeDrawer(false); startWifi(true); });
        addDrawerItem(box, "📶 WiFi · Unirse", false,
                v -> { closeDrawer(false); startWifi(false); });
        addDrawerItem(box, "🧩 Tercera ronda", false, v -> {
            closeDrawer(false);
            startActivity(new Intent(this, ExtrasActivity.class));
        });
        addDrawerItem(box, "🏆 Logros", false, v -> { closeDrawer(false); showAchievements(); });
        addDrawerItem(box, "📊 Estadísticas", false, v -> { closeDrawer(false); showStats(); });
        addDrawerSection(box, "EXTRAS");
        addDrawerItem(box, "🌐 Portadas online para todos", false,
                v -> { closeDrawer(false); confirmBulkOnlineCovers(); });
        addDrawerItem(box, "🏆 RetroAchievements", false, v -> {
            closeDrawer(false);
            startActivity(new Intent(this, ExtrasActivity.class));
        });
        addDrawerItem(box, "🌐 Link internet 3-4 jugadores", false,
                v -> { closeDrawer(false); showNetLinkMenu(); });
        addDrawerItem(box, "🎨 Skins y carcasa 3D", false,
                v -> { closeDrawer(false); showSkinsMenu(); });
        addDrawerItem(box, "🔎 OCR interno de pantalla", false,
                v -> { closeDrawer(false); showOcrInfo(); });
        addDrawerSection(box, "ORGANIZAR");
        String colSel = prefs.texto("coleccionSel", "");
        addDrawerItem(box, "🗂 " + (colSel.isEmpty() ? "Colecciones" : colSel), false,
                v -> { closeDrawer(false); chooseCollection(); });
        String tagSel = prefs.texto("etiquetaSel", "");
        addDrawerItem(box, "🏷 " + (tagSel.isEmpty() ? "Etiquetas" : tagSel), false,
                v -> { closeDrawer(false); chooseTag(); });
        addDrawerItem(box, "⇅ Ordenar: " + Prefs.ORDENES[prefs.orden()], false, v -> {
            closeDrawer(false);
            choose("Ordenar biblioteca", Prefs.ORDENES, prefs.orden(),
                    i -> { prefs.set("orden", i); buildUi(); });
        });
        String sistemaSel = prefs.texto("sistemaSel", "");
        addDrawerItem(box, "🎮 Sistema: " + (sistemaSel.isEmpty() ? "todos" : sistemaSel),
                false, v -> {
            closeDrawer(false);
            String[] opts = {"Todos los sistemas", "GBA", "GBC", "GB", "SGB"};
            String cur = prefs.texto("sistemaSel", "");
            int idx = 0;
            for (int i = 1; i < opts.length; i++) if (opts[i].equals(cur)) idx = i;
            choose("Filtrar por sistema", opts, idx, i -> {
                prefs.set("sistemaSel", i == 0 ? "" : opts[i]);
                buildUi();
            });
        });
        addDrawerItem(box, "▦ Vista de biblioteca", false, v -> {
            closeDrawer(false);
            choose("Vista de biblioteca", Prefs.VISTAS, prefs.vista(),
                    i -> { prefs.set("vista", i); buildUi(); });
        });
        addDrawerItem(box, "⚙ Ajustes", false, v -> { closeDrawer(false); showSettings(); });
        scroll.addView(box);
        return scroll;
    }

    private void addDrawerSection(LinearLayout box, String text) {
        TextView section = new TextView(this);
        section.setText(text);
        section.setTextColor(acento()); section.setTextSize(11);
        section.setTypeface(null, android.graphics.Typeface.BOLD);
        section.setPadding(dp(10), dp(14), 0, dp(4));
        box.addView(section);
    }

    private void addDrawerItem(LinearLayout box, String text, boolean selected,
                               View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setTextColor(selected ? Color.WHITE : 0xFFDDDDDD);
        b.setTextSize(15);
        // Texto completo: nombres largos de juego/colección caben en 2 líneas.
        b.setMaxLines(2);
        b.setLineSpacing(0, 1.05f);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setMinHeight(dp(48));
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(selected ? 0x2EFFFFFF : Color.TRANSPARENT);
        bg.setCornerRadius(dp(12));
        if (selected) bg.setStroke(dp(1), acento());
        b.setBackground(bg);
        b.setOnClickListener(click);
        box.addView(b, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void openDrawer() {
        if (drawerOpen || frameRoot == null) return;
        // v1.42: reconstruir al abrir: reciente, filtro elegido,
        // carpetas, colección/etiqueta/orden/sistema ya no quedan
        // viejos tras jugar o importar (antes se construía una vez).
        if (drawerView != null) {
            drawerView.animate().cancel();
            frameRoot.removeView(drawerView);
            drawerView = null;
        }
        drawerView = buildDrawer();
        int drawerWidth = Math.min(dp(260),
                (int) (getResources().getDisplayMetrics().widthPixels * 0.74f));
        drawerLp = new android.widget.FrameLayout.LayoutParams(drawerWidth,
                ViewGroup.LayoutParams.MATCH_PARENT);
        drawerLp.gravity = Gravity.START;
        drawerLp.topMargin = dp(8) + insetT;
        drawerLp.bottomMargin = dp(8) + insetB;
        drawerLp.leftMargin = dp(8) + insetL;
        drawerView.setLayoutParams(drawerLp);
        drawerView.setTranslationX(-drawerWidth - dp(24));
        drawerView.setVisibility(View.GONE);
        drawerView.setElevation(dp(16));
        frameRoot.addView(drawerView);
        drawerOpen = true;
        drawerScrim.animate().cancel();
        drawerScrim.setVisibility(View.VISIBLE);
        drawerScrim.setAlpha(0f);
        drawerScrim.animate().alpha(1f).setDuration(200).start();
        drawerView.setVisibility(View.VISIBLE);
        drawerView.animate().translationX(0).setDuration(220).start();
        if (isTv()) drawerView.post(() -> {
            View first = drawerView.findFocus();
            if (first == null) {
                java.util.ArrayList<View> all = new java.util.ArrayList<>();
                drawerView.findViewsWithText(all, "＋ Agregar ROMs",
                        View.FIND_VIEWS_WITH_TEXT);
                if (!all.isEmpty()) all.get(0).requestFocus();
            }
        });
    }

    private void closeDrawer(boolean animate) {
        if (drawerView == null || !drawerOpen) return;
        drawerOpen = false;
        drawerView.animate().cancel();
        drawerScrim.animate().cancel();
        float hidden = -drawerView.getWidth() - dp(24);
        if (animate) {
            drawerScrim.animate().alpha(0f).setDuration(200)
                    .withEndAction(() -> drawerScrim.setVisibility(View.GONE)).start();
            drawerView.animate().translationX(hidden).setDuration(220)
                    .withEndAction(() -> drawerView.setVisibility(View.GONE)).start();
        } else {
            drawerScrim.setVisibility(View.GONE);
            drawerView.setTranslationX(hidden);
            drawerView.setVisibility(View.GONE);
        }
    }


    /** Fire TV/Android TV: sin táctil, todo debe alcanzarse con D-pad. */
    private Boolean tvModeCache;
    private boolean isTv() {
        // Cacheado: se consulta al dibujar cada fotograma; en Fire TV Lite
        // (1 GB) preguntar a UiMode/PackageManager por frame cuesta fluidez.
        if (tvModeCache != null) return tvModeCache;
        android.app.UiModeManager ui = (android.app.UiModeManager)
                getSystemService(UI_MODE_SERVICE);
        tvModeCache = (ui != null && ui.getCurrentModeType()
                == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION)
                || getPackageManager().hasSystemFeature("android.software.leanback")
                || !getPackageManager().hasSystemFeature(
                        android.content.pm.PackageManager.FEATURE_TOUCHSCREEN);
        return tvModeCache;
    }
    private android.graphics.drawable.StateListDrawable tvStateDrawable(int radius, int normal) {
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(0x55FF8C1A); focused.setCornerRadius(radius);
        focused.setStroke(dp(3), 0xFFFF8C1A);
        GradientDrawable base = new GradientDrawable();
        base.setColor(normal); base.setCornerRadius(radius);
        base.setStroke(dp(1), 0x33FFFFFF);
        android.graphics.drawable.StateListDrawable out =
                new android.graphics.drawable.StateListDrawable();
        out.addState(new int[]{android.R.attr.state_focused}, focused);
        out.addState(new int[]{android.R.attr.state_selected}, focused);
        out.addState(new int[]{}, base);
        return out;
    }
    private GradientDrawable tvFocusDrawable(int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(0x33FF8C1A); d.setCornerRadius(radius);
        d.setStroke(dp(3), 0xFFFF8C1A);
        return d;
    }
    private void focusTvStart() {
        if (roms.isEmpty() && emptyAdd != null
                && emptyAdd.getVisibility() == View.VISIBLE) emptyAdd.requestFocus();
        else if (grid != null && grid.getVisibility() == View.VISIBLE) {
            grid.requestFocus(); grid.setSelection(0);
        } else if (list != null && list.getVisibility() == View.VISIBLE) {
            list.requestFocus(); list.setSelection(0);
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_MENU:
                case KeyEvent.KEYCODE_BUTTON_MODE:
                    if (drawerOpen) closeDrawer(true); else openDrawer();
                    return true;
                case KeyEvent.KEYCODE_BUTTON_Y:
                    openDrawerSearch(); return true;
                case KeyEvent.KEYCODE_BUTTON_X:
                    pickRoms(); return true;
                case KeyEvent.KEYCODE_BUTTON_L1:
                case KeyEvent.KEYCODE_BUTTON_R1: {
                    android.widget.AbsListView lv = grid != null
                            && grid.getVisibility() == View.VISIBLE ? grid : list;
                    if (lv != null && lv.getVisibility() == View.VISIBLE) {
                        int step = Math.max(1, lv.getLastVisiblePosition()
                                - lv.getFirstVisiblePosition());
                        int next = lv.getSelectedItemPosition()
                                + (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_R1
                                        ? step : -step);
                        lv.requestFocus();
                        lv.setSelection(Math.max(0,
                                Math.min(Math.max(0, roms.size() - 1), next)));
                        return true;
                    }
                    break;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (drawerOpen) { closeDrawer(true); return; }
        super.onBackPressed();
    }

    /** Menú lateral deslizable de verdad: → desde el borde abre, ← cierra. */
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                drawerDownX = event.getX();
                drawerDownY = event.getY();
                drawerSwipeHandled = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!drawerSwipeHandled) {
                    float dx = event.getX() - drawerDownX;
                    float dy = event.getY() - drawerDownY;
                    if (!drawerOpen && SafeLogic.isDrawerOpenSwipe(
                            drawerDownX, dx, dy, dp(28), dp(64))) {
                        drawerSwipeHandled = true;
                        openDrawer();
                        return true;
                    }
                    if (drawerOpen && SafeLogic.isDrawerCloseSwipe(dx, dy, dp(64))) {
                        drawerSwipeHandled = true;
                        closeDrawer(true);
                        return true;
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (drawerSwipeHandled) {
                    drawerSwipeHandled = false;
                    return true;
                }
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(event);
    }

    /** 🔎 de la cabecera: abre ☰ y deja el buscador listo para escribir. */
    private void openDrawerSearch() {
        openDrawer();
        if (searchInput != null) searchInput.post(() -> {
            searchInput.requestFocus();
            searchInput.setSelection(searchInput.getText().length());
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                            getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(searchInput,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
    }

    /** ▶ de la cabecera: sigue el último juego sin buscarlo en la lista. */
    private void continueRecentGame() {
        File recent = mostRecentRom();
        if (recent == null || !recent.isFile()) {
            Toast.makeText(this, "Aún no has jugado ningún juego",
                    Toast.LENGTH_LONG).show();
            return;
        }
        play(recent);
    }

    private void showMultiplayerMenu() {
        if (!gate("multiplayer-menu", 700)) return;
        new AlertDialog.Builder(this)
                .setTitle("🔗 Multijugador")
                .setItems(new String[]{"📱 Mismo teléfono · 2 jugadores",
                        "📱 Mismo teléfono · 3 jugadores (GBA)",
                        "📱 Mismo teléfono · 4 jugadores (GBA)",
                        "🖨 Game Boy Printer (juego GB/GBC)",
                        "🃏 e-Reader (juego GBA)",
                        "📶 WiFi · Crear partida (dos teléfonos)",
                        "📶 WiFi · Unirse a partida",
                        "🔵 Bluetooth · Crear partida",
                        "🔵 Bluetooth · Unirse a partida",
                        "🌐 Netplay 2 jugadores con código de sala",
                        "🌐 Link internet 3 jugadores · Crear sala",
                        "🌐 Link internet 3 jugadores · Unirse con código",
                        "🌐 Link internet 4 jugadores · Crear sala",
                        "🌐 Link internet 4 jugadores · Unirse con código"}, (d, w) -> {
                    if (w <= 2) startMultiplayerN(w + 2);
                    else if (w == 3) startSingleMode(1);
                    else if (w == 4) startSingleMode(2);
                    else if (w <= 6) startWifi(w == 5);
                    else if (w <= 8) startBluetooth(w == 7);
                    else if (w == 9) startNetplayExtras();
                    else if (w == 10) startNetLink(true, 3);
                    else if (w == 11) startNetLink(false, 3);
                    else if (w == 12) startNetLink(true, 4);
                    else startNetLink(false, 4);
                }).show();
    }

    /** Búsqueda visible en pantalla, sin depender de un diálogo. */
    private View buildSearchRow() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), 0, dp(12), dp(8));
        android.widget.EditText input = new android.widget.EditText(this);
        searchInput = input;
        input.setHint("Buscar nombre, etiqueta, colección o sistema…");
        input.setContentDescription("Buscar en la biblioteca");
        input.setText(searchQuery);
        input.setSingleLine(true);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(0xFFAAAAAA);
        input.setTextSize(14);
        input.setMinHeight(dp(48));
        input.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x1AFFFFFF); bg.setCornerRadius(dp(24));
        bg.setStroke(dp(1), 0x55FFFFFF);
        input.setBackground(bg);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        Runnable apply = () -> {
            searchQuery = input.getText().toString().trim();
            buildUi();
        };
        input.setOnEditorActionListener((v, actionId, event) -> { apply.run(); return true; });
        row.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button go = chip(searchQuery.isEmpty() ? "🔎" : "✕");
        go.setContentDescription(searchQuery.isEmpty() ? "Buscar" : "Limpiar búsqueda");
        boolean otherFilters = SafeLogic.hasActiveLibraryFilters("", prefs.biblioteca(),
                prefs.texto("sistemaSel", ""), prefs.texto("coleccionSel", ""),
                prefs.texto("etiquetaSel", ""));
        Button clearFilters = chip("✕ Limpiar búsqueda y filtros");
        clearFilters.setContentDescription("Limpiar búsqueda y filtros");
        clearFilters.setVisibility(hasActiveLibraryFilters() ? View.VISIBLE : View.GONE);
        clearFilters.setOnClickListener(v -> clearLibraryFilters());
        go.setOnClickListener(v -> {
            if (!searchQuery.isEmpty() && input.getText().toString().trim().equals(searchQuery)) {
                searchQuery = ""; buildUi();
            } else apply.run();
        });
        // En vivo (300 ms tras dejar de escribir): solo refiltra la lista,
        // sin reconstruir la pantalla, así no se pierde foco ni teclado.
        // El botón cambia al momento entre buscar y limpiar, sin quedar viejo.
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence t, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable t) {
                boolean hasText = !t.toString().trim().isEmpty();
                go.setText(hasText ? "✕" : "🔎");
                go.setContentDescription(hasText ? "Limpiar búsqueda" : "Buscar");
                clearFilters.setVisibility(hasText || otherFilters
                        ? View.VISIBLE : View.GONE);
                if (searchPending != null) searchHandler.removeCallbacks(searchPending);
                searchPending = () -> {
                    String q = input.getText().toString().trim();
                    if (!q.equals(searchQuery)) { searchQuery = q; refresh(false); }
                };
                searchHandler.postDelayed(searchPending, 300);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
        row.addView(go, lp);
        box.addView(row);
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clearLp.leftMargin = dp(12); clearLp.rightMargin = dp(12);
        clearLp.bottomMargin = dp(8);
        box.addView(clearFilters, clearLp);
        return box;
    }

    /** Búsqueda, vista, sistema, colección o etiqueta están ocultando juegos. */
    private boolean hasActiveLibraryFilters() {
        return SafeLogic.hasActiveLibraryFilters(searchQuery, prefs.biblioteca(),
                prefs.texto("sistemaSel", ""), prefs.texto("coleccionSel", ""),
                prefs.texto("etiquetaSel", ""));
    }

    /** Vuelve a «Todos» sin tocar orden, vista, favoritos ni partidas. */
    private void clearLibraryFilters() {
        searchQuery = "";
        prefs.set("biblioteca", 0);
        prefs.set("sistemaSel", "");
        prefs.set("coleccionSel", "");
        prefs.set("etiquetaSel", "");
        buildUi();
        Toast.makeText(this, "Filtros limpios · " + totalRoms
                + (totalRoms == 1 ? " juego" : " juegos"), Toast.LENGTH_SHORT).show();
    }

    /** Elige solo entre los juegos visibles con la búsqueda/filtros actuales. */
    private void playRandomGame() {
        List<File> visible = new ArrayList<>();
        for (File rom : roms) if (rom != null && rom.isFile()) visible.add(rom);
        if (visible.isEmpty()) {
            Toast.makeText(this, totalRoms == 0
                    ? "Primero agrega ROMs a la biblioteca"
                    : "Sin juegos en esta vista: limpia búsqueda y filtros en ☰",
                    Toast.LENGTH_LONG).show();
            return;
        }
        int index = SafeLogic.randomIndex(visible.size(), System.nanoTime());
        File chosen = visible.get(index);
        closeDrawer(false);
        Toast.makeText(this, "🎲 " + RomPresentation.displayName(chosen),
                Toast.LENGTH_SHORT).show();
        play(chosen);
    }

    private String normalizeSearch(String text) {
        String n = java.text.Normalizer.normalize(text == null ? "" : text,
                java.text.Normalizer.Form.NFD);
        return n.replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT);
    }

    /** Nombre+sistema+etiquetas+colección normalizados, una vez por juego. */
    private String searchText(File f) {
        String cached = searchTextCache.get(f.getName());
        if (cached != null) return cached;
        String text = normalizeSearch(RomPresentation.displayName(f) + " " + RomPresentation.systemLabel(f) + " "
                + prefs.etiquetas(f.getName()) + " " + prefs.coleccion(f.getName()));
        searchTextCache.put(f.getName(), text);
        return text;
    }

    private void buildUi() {
        // Conservar posición al cambiar tema/vista/búsqueda (antes saltaba arriba).
        final int savedScroll = grid != null && grid.getVisibility() == View.VISIBLE
                ? grid.getFirstVisiblePosition()
                : list != null ? list.getFirstVisiblePosition() : 0;
        drawerOpen = false;
        // Biblioteca arriba: barra compacta, búsqueda, filtros finos y la
        // cuadrícula; el resto vive en la barra lateral deslizable (☰).
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.setBackgroundColor(fondo());
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(fondo());
        // targetSdk 35 dibuja tras las barras del sistema: los insets se
        // aplican abajo al frame completo (raíz + barra lateral).

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(10), dp(12), dp(6));
        Button menuBtn = chip("☰");
        menuBtn.setTextSize(17);
        menuBtn.setContentDescription("Abrir menú lateral");
        menuBtn.setOnClickListener(v -> openDrawer());
        header.addView(menuBtn);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(10), 0, dp(8), 0);
        TextView title = new TextView(this);
        title.setText("🍊 Orange GBA");
        title.setTextColor(Color.WHITE);
        title.setTextSize(19);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        titles.addView(title);
        subtitle = new TextView(this);
        subtitle.setTextColor(0xFFAAAAAA); subtitle.setTextSize(12);
        subtitle.setMaxLines(2);
        subtitle.setLineSpacing(0, 1.05f);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        // Acciones frecuentes visibles sin abrir ☰: buscar, azar y continuar.
        // La biblioteca sigue arriba; son iconos compactos en la cabecera.
        Button searchBtn = chip("🔎");
        searchBtn.setTextSize(16);
        searchBtn.setContentDescription("Buscar en la biblioteca");
        searchBtn.setOnClickListener(v -> openDrawerSearch());
        Button randomBtn = chip("🎲");
        randomBtn.setTextSize(16);
        randomBtn.setContentDescription("Juego al azar de la vista actual");
        randomBtn.setOnClickListener(v -> playRandomGame());
        Button continueBtn = chip("▶");
        continueBtn.setTextSize(16);
        continueBtn.setContentDescription("Continuar el último juego");
        continueBtn.setOnClickListener(v -> continueRecentGame());
        for (Button quick : new Button[]{searchBtn, randomBtn, continueBtn}) {
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qlp.leftMargin = dp(6);
            header.addView(quick, qlp);
        }
        root.addView(header);
        // Biblioteca arriba: sin filas de menú tapando portadas. Buscar,
        // filtros, continuar y todo lo demás está en la sidebar (☰),
        // que se cierra al elegir, con ✕, tocando fuera o con Atrás.
        scanStatus = new TextView(this);
        scanStatus.setText("🔎 Escaneando ROMs… puedes seguir usando la biblioteca.");
        scanStatus.setTextColor(Color.WHITE); scanStatus.setTextSize(13);
        scanStatus.setPadding(dp(12), dp(2), dp(12), dp(2));
        root.addView(scanStatus);
        scanProgress = new android.widget.ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        scanProgress.setIndeterminate(true);
        scanProgress.setMinHeight(dp(6));
        LinearLayout.LayoutParams scanLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scanLp.leftMargin = dp(12); scanLp.rightMargin = dp(12); scanLp.bottomMargin = dp(6);
        root.addView(scanProgress, scanLp);
        updateScanUi();

        empty = new TextView(this);
        empty.setText("Sin juegos en esta vista.\nAbre el menú ☰ → Agregar ROMs y elige archivos .gba, .gb, .gbc o .zip/.7z/.rar con ROMs.\n\nOrange GBA no incluye juegos: usa copias de tus propios cartuchos.");
        empty.setTextColor(0xFFCCCCCC); empty.setTextSize(15);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(24), dp(36), dp(24), dp(16));
        root.addView(empty);
        emptyAdd = chip("＋ Agregar ROMs");
        emptyAdd.setMinHeight(dp(48));
        emptyAdd.setOnClickListener(v -> {
            if (totalRoms > 0 && roms.isEmpty() && hasActiveLibraryFilters())
                clearLibraryFilters();
            else pickRoms();
        });
        LinearLayout.LayoutParams emptyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        emptyLp.gravity = Gravity.CENTER_HORIZONTAL;
        emptyLp.bottomMargin = dp(10);
        root.addView(emptyAdd, emptyLp);
        emptyScan = chip("🔎 Escanear sistema y SD");
        emptyScan.setMinHeight(dp(48));
        emptyScan.setOnClickListener(v -> requestSystemScan());
        LinearLayout.LayoutParams emptyScanLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        emptyScanLp.gravity = Gravity.CENTER_HORIZONTAL;
        emptyScanLp.bottomMargin = dp(20);
        root.addView(emptyScan, emptyScanLp);

        grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        // Grande también se adapta a horizontal/tablet/plegable, sin forzar 2 columnas.
        grid.setColumnWidth(dp(prefs.vista() == 2 ? 176 : 124));
        grid.setFastScrollEnabled(true);
        grid.setSmoothScrollbarEnabled(true);
        grid.setPadding(dp(10), 0, dp(10), dp(16));
        grid.setClipToPadding(false);
        grid.setHorizontalSpacing(dp(10)); grid.setVerticalSpacing(dp(12));
        grid.setAdapter(new RomAdapter());
        grid.setFocusable(true); grid.setFocusableInTouchMode(false);
        grid.setSelector(tvFocusDrawable(dp(14))); grid.setDrawSelectorOnTop(true);
        root.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        list = new ListView(this);
        list.setFastScrollEnabled(true);
        list.setSmoothScrollbarEnabled(true);
        list.setDividerHeight(dp(1));
        list.setPadding(dp(10), 0, dp(10), dp(16));
        list.setClipToPadding(false);
        list.setAdapter(new RomAdapter());
        list.setFocusable(true); list.setFocusableInTouchMode(false);
        list.setSelector(tvFocusDrawable(dp(14))); list.setDrawSelectorOnTop(true);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        frame.addView(root, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Barra lateral deslizable sobre la biblioteca, con velo tocable.
        drawerScrim = new View(this);
        drawerScrim.setBackgroundColor(0x99000000);
        drawerScrim.setVisibility(View.GONE);
        drawerScrim.setOnClickListener(v -> closeDrawer(true));
        frame.addView(drawerScrim, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // El drawer se construye al abrirlo por primera vez (openDrawer):
        // arrancar la biblioteca no crea sus 30+ botones ni lee el reciente.
        // Cerrado no tapa ninguna portada; abierto es compacto (260 dp máx).
        frameRoot = frame;
        drawerView = null;
        searchInput = null; // el buscador vive en el drawer perezoso
        drawerLp = null;
        // Insets para raíz y drawer: título, última fila y menú lateral
        // quedan fuera de barra de estado, gestos, navegación y notch,
        // en vertical y horizontal (antes el drawer usaba márgenes fijos).
        frame.setOnApplyWindowInsetsListener((v, insets) -> {
            int l, t, r, b;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(
                        android.view.WindowInsets.Type.ime());
                l = bars.left; t = bars.top; r = bars.right;
                b = Math.max(bars.bottom, ime.bottom);
            } else {
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                b = insets.getSystemWindowInsetBottom();
            }
            root.setPadding(l, t, r, b);
            insetL = l; insetT = t; insetB = b;
            if (drawerView != null && drawerLp != null) {
                drawerLp.topMargin = dp(8) + t;
                drawerLp.bottomMargin = dp(8) + b;
                drawerLp.leftMargin = dp(8) + l;
                drawerView.setLayoutParams(drawerLp);
            }
            return insets;
        });

        setContentView(frame);
        frame.requestApplyInsets();
        if (isTv()) frame.post(this::focusTvStart);
        refresh();
        if (savedScroll > 0) frame.post(() -> {
            if (grid != null && grid.getVisibility() == View.VISIBLE)
                grid.setSelection(Math.min(savedScroll, Math.max(0, roms.size() - 1)));
            else if (list != null && list.getVisibility() == View.VISIBLE)
                list.setSelection(Math.min(savedScroll, Math.max(0, roms.size() - 1)));
        });
    }

    /** No tocar la UI si la pantalla ya se cerró (hilos de fondo). */
    private void postUi(Runnable r) {
        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) r.run(); });
    }

    /** Fila de botones deslizable: nada queda cortado fuera de la pantalla. */
    private HorizontalScrollView scrollableRow(LinearLayout row) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.addView(row, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    /** Botón compacto premium: superficie neutra translúcida, sin cuadro naranja. */
    private Button chip(String text) {
        Button b = new Button(this);
        b.setText(text); b.setTextColor(Color.WHITE); b.setTextSize(13);
        b.setAllCaps(false);
        b.setMaxLines(1);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // Objetivo táctil mínimo 48x48 dp (☰, ✕, 🔎 y ⋮ de cada tarjeta).
        b.setMinWidth(dp(48));
        b.setFocusable(true);
        b.setBackground(tvStateDrawable(dp(24), 0x26FFFFFF));
        b.setMinHeight(dp(48));
        b.setPadding(dp(12), dp(4), dp(12), dp(4));
        return b;
    }

    private void showSearch() {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("Nombre del juego…");
        input.setSingleLine(true);
        input.setPadding(dp(20), dp(12), dp(20), dp(12));
        input.setMinHeight(dp(52));
        input.setTextColor(Color.WHITE); input.setHintTextColor(0xFFAAAAAA);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        styleOrangeDialog(new AlertDialog.Builder(this)
                .setTitle("🔎 Buscar en la biblioteca").setView(input)
                .setPositiveButton("Buscar", (d, w) -> {
                    searchQuery = input.getText().toString().trim();
                    buildUi();
                })
                .setNegativeButton("Cancelar", null).create()).show();
    }

    /** Versión real instalada (nunca queda vieja en los créditos). */
    private String appVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return ""; }
    }

    @Override protected void onDestroy() {
        if (searchPending != null) searchHandler.removeCallbacks(searchPending);
        if (coverExec != null) coverExec.shutdownNow();
        if (coverCache != null) coverCache.evictAll();
        super.onDestroy();
    }

    private void refresh() { refresh(true); }

    /**
     * full=false (búsqueda en vivo): refiltra sin tirar las cachés de tarjeta,
     * así teclear con 196 juegos no recalcula estados/.sav de cada celda.
     */
    private void refresh(boolean full) {
        lastRefreshMs = System.currentTimeMillis();
        currentVista = prefs.vista();
        if (full) {
            gameInfoCache.clear();
            favoriteCache.clear();
            searchTextCache.clear();
            recentRomKnown = false;
        }
        File[] files = romDir.listFiles((d, n) -> {
            String s = n.toLowerCase(java.util.Locale.ROOT);
            return s.endsWith(".gba") || s.endsWith(".gb") || s.endsWith(".gbc") || s.endsWith(".sgb");
        });
        totalRoms = files == null ? 0 : files.length;
        roms = files == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(files));
        if (!searchQuery.isEmpty()) {
            String q = normalizeSearch(searchQuery);
            roms.removeIf(f -> !searchText(f).contains(q));
        }
        String sistemaSel = prefs.texto("sistemaSel", "");
        if (!sistemaSel.isEmpty()) roms.removeIf(f -> !sistemaSel.equals(RomPresentation.systemLabel(f)));
        // v1.45: vista unificada; .sav solo se comprueba en «Con partida»
        // para no tocar disco por juego en las demás vistas.
        final int bibView = prefs.biblioteca();
        if (bibView != 0) roms.removeIf(f -> !SafeLogic.libraryViewMatches(bibView,
                prefs.favorito(f.getName()), prefs.veces(f.getName()),
                prefs.segundos(f.getName()), prefs.ultimo(f.getName()),
                bibView == 5 && hasSav(f)));
        String colSel = prefs.texto("coleccionSel", "");
        if (!colSel.isEmpty()) roms.removeIf(f -> !colSel.equals(prefs.coleccion(f.getName())));
        String tagSel = prefs.texto("etiquetaSel", "");
        if (!tagSel.isEmpty()) roms.removeIf(f -> {
            for (String t : prefs.etiquetas(f.getName()).split(","))
                if (t.trim().equalsIgnoreCase(tagSel)) return false;
            return true;
        });
        // Claves de orden calculadas una vez por juego: el comparador ya no
        // lee SharedPreferences ni pasa a minúsculas en cada comparación
        // (con 196 juegos eran miles de lecturas por refresco/búsqueda).
        final java.util.Map<String, String> nameKey = new java.util.HashMap<>();
        final java.util.Map<String, Long> numKey = new java.util.HashMap<>();
        int orden = prefs.orden();
        for (File f : roms) {
            String n = f.getName();
            nameKey.put(n, n.toLowerCase(java.util.Locale.ROOT));
            long v;
            switch (orden) {
                case 3: v = prefs.ultimo(n); break;
                case 4: v = prefs.veces(n); break;
                case 5: v = prefs.segundos(n); break;
                case 6: v = RomRef.displaySize(f); break;
                default:
                    v = prefs.biblioteca() == 2 ? prefs.ultimo(n)
                            : prefs.biblioteca() == 3 ? prefs.veces(n)
                            : prefs.favorito(n) ? 1 : 0;
            }
            numKey.put(n, v);
        }
        Comparator<File> byName = Comparator.comparing((File f) -> nameKey.get(f.getName()));
        Comparator<File> byNumDesc = Comparator
                .comparingLong((File f) -> numKey.get(f.getName())).reversed()
                .thenComparing(byName);
        switch (orden) {
            case 1: roms.sort(byName); break;
            case 2: roms.sort(byName.reversed()); break;
            case 3: case 4: case 5: case 6: roms.sort(byNumDesc); break;
            default:
                if (prefs.biblioteca() == 2 || prefs.biblioteca() == 3) roms.sort(byNumDesc);
                else roms.sort(byNumDesc); // favorito (1) primero, luego nombre
        }
        if (empty != null) {
            if (totalRoms == 0) {
                empty.setText("Sin juegos todavía.\nToca «Agregar ROMs» y elige archivos .gba, .gb, .gbc o .zip/.7z/.rar con ROMs, o toca «Escanear sistema» / elige tu carpeta de ROMs.\n\nOrange GBA no incluye juegos: usa copias de tus propios cartuchos.");
            } else if (roms.isEmpty()) {
                String col = prefs.texto("coleccionSel", "");
                empty.setText("Sin juegos en esta vista (" + totalRoms + " en la biblioteca).\n"
                        + (!searchQuery.isEmpty() ? "Ningún juego coincide con «" + searchQuery
                                + "»: toca «Limpiar búsqueda y filtros»."
                        : !col.isEmpty() ? "La colección «" + col + "» está vacía: limpia los filtros o cambia de colección en ☰."
                        : prefs.biblioteca() == 1 ? "Marca favoritos manteniendo presionado un juego, o limpia los filtros."
                        : prefs.biblioteca() == 2 ? "Aún no has jugado ninguno, o limpia los filtros."
                        : prefs.biblioteca() == 3 ? "Aún no hay juegos jugados: juega uno o limpia los filtros."
                        : prefs.biblioteca() == 4 ? "Ya jugaste todos los de esta vista, o limpia los filtros."
                        : prefs.biblioteca() == 5 ? "Ningún juego de esta vista tiene partida .sav todavía, o limpia los filtros."
                        : hasActiveLibraryFilters() ? "Toca «Limpiar búsqueda y filtros» para volver a Todos."
                        : "Prueba con la vista «Todos» en ☰."));
            }
        }
        if (subtitle != null) subtitle.setText(totalRoms == 0
                ? "Emulador GBA/GB/GBC · núcleo mGBA · ☰ o desliza →"
                : totalRoms + (totalRoms == 1 ? " juego" : " juegos")
                        + (prefs.biblioteca() != 0
                                ? " · " + Prefs.BIBLIOTECA[prefs.biblioteca()] : "")
                        + " · mostrando " + roms.size()
                        + (!searchQuery.isEmpty() ? " · 🔎 «" + searchQuery + "» (☰ para limpiar)"
                                : hasActiveLibraryFilters() ? " · filtros activos (☰ para limpiar)"
                                : " · ☰ o desliza →"));
        if (emptyAdd != null) {
            boolean clearFilters = totalRoms > 0 && roms.isEmpty()
                    && hasActiveLibraryFilters();
            emptyAdd.setText(clearFilters ? "✕ Limpiar búsqueda y filtros" : "＋ Agregar ROMs");
            emptyAdd.setContentDescription(clearFilters
                    ? "Limpiar búsqueda y filtros" : "Agregar ROMs");
            emptyAdd.setVisibility(roms.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if (emptyScan != null)
            emptyScan.setVisibility(totalRoms == 0 ? View.VISIBLE : View.GONE);
        updateScanUi();
        boolean isList = prefs.vista() == 1;
        if (grid != null) grid.setVisibility(isList || roms.isEmpty() ? View.GONE : View.VISIBLE);
        if (list != null) list.setVisibility(isList && !roms.isEmpty() ? View.VISIBLE : View.GONE);
        if (empty != null) empty.setVisibility(roms.isEmpty() ? View.VISIBLE : View.GONE);
        // Solo se repinta la vista visible; la oculta no gasta batería.
        if (isList && list != null && list.getAdapter() != null)
            ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
        else if (grid != null && grid.getAdapter() != null)
            ((BaseAdapter) grid.getAdapter()).notifyDataSetChanged();
        generateMissingCovers(files);
    }

    /** Portadas automáticas: genera y guarda la carátula de cada ROM que no tenga una. */
    private void generateMissingCovers(File[] files) {
        if (coversGenerating || files == null || files.length == 0) return;
        // No re-escanear disco en cada refresh/búsqueda: solo si cambió el
        // número de juegos o pasó un minuto (batería y fluidez).
        long now = System.currentTimeMillis();
        if (files.length == lastCoverScanCount && now - lastCoverScanMs < 60_000) return;
        lastCoverScanMs = now; lastCoverScanCount = files.length;
        coversGenerating = true;
        File[] all = files.clone();
        new Thread(() -> {
            // exists() de los 196 juegos fuera del hilo UI (antes en cada
            // refresh) y de paso se precargan los metadatos de portada para
            // que getView no toque disco al desplazar la biblioteca.
            java.util.List<File> missing = new ArrayList<>();
            for (File f : all) {
                File cf = coverFile(f);
                if (cf.exists()) coverMetaCache.put(f.getName(),
                        cf.lastModified() + ":" + cf.length());
                else { coverMetaCache.put(f.getName(), "gen"); missing.add(f); }
            }
            // Lote acotado por apertura: una biblioteca enorme no genera
            // cientos de PNG (ni peticiones online) de golpe.
            java.util.List<File> batch = missing.size() > 32
                    ? new ArrayList<>(missing.subList(0, 32)) : missing;
            for (File rom : batch) {
                if (isFinishing() || isDestroyed()) break;
                Bitmap cover = prefs.caratulasOnline() ? fetchOnlineCover(rom) : null;
                if (cover == null) cover = generatedCover(rom, 400, 500);
                writeCoverPng(rom, cover);
                cover.recycle();
            }
            coversGenerating = false;
            postUi(() -> {
                if (grid != null && grid.getAdapter() != null) ((BaseAdapter) grid.getAdapter()).notifyDataSetChanged();
                if (list != null && list.getAdapter() != null) ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
            });
        }).start();
    }

    /**
     * Carátula online opcional (interruptor apagado por defecto) desde las
     * miniaturas públicas de libretro. Solo se llama si Brandon lo activa;
     * si no hay red o no existe, devuelve null y se genera la local.
     */
    private Bitmap fetchOnlineCover(File rom) {
        String system = RomPresentation.systemLabel(rom);
        String repo = "GBA".equals(system) ? "Nintendo - Game Boy Advance"
                : "GBC".equals(system) ? "Nintendo - Game Boy Color"
                : "Nintendo - Game Boy";
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        names.add(RomPresentation.displayName(rom));
        names.add(RomPresentation.displayName(rom).replaceAll("\\s*\\([^)]*\\)", "").trim());
        names.add(RomPresentation.displayName(rom).replaceAll("\\s*\\[[^]]*\\]", "").trim());
        for (String name : names) {
            if (name.isEmpty()) continue;
            try {
                String url = "https://raw.githubusercontent.com/libretro-thumbnails/"
                        + java.net.URLEncoder.encode(repo, "UTF-8").replace("+", "%20")
                        + "/master/Named_Boxarts/"
                        + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
                        + ".png";
                java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                        new java.net.URL(url).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(8000);
                c.setRequestProperty("User-Agent", "OrangeGBA/" + appVersion());
                if (c.getResponseCode() != 200) { c.disconnect(); continue; }
                try (InputStream in = c.getInputStream()) {
                    Bitmap bmp = BitmapFactory.decodeStream(in);
                    if (bmp != null) {
                        Bitmap scaled = Bitmap.createScaledBitmap(bmp, 400, 500, true);
                        if (scaled != bmp) bmp.recycle();
                        return scaled;
                    }
                } finally { c.disconnect(); }
            } catch (Exception ignored) {}
        }
        return null;
    }

    private void fetchOnlineCoverForced(File rom) {
        Toast.makeText(this, "🌐 Buscando carátula online…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            Bitmap cover = fetchOnlineCover(rom);
            boolean ok = cover != null;
            if (ok) { writeCoverPng(rom, cover); cover.recycle(); }
            postUi(() -> {
                if (coverCache != null) coverCache.evictAll();
                refresh();
                Toast.makeText(this, ok ? "Carátula online guardada"
                        : "No se encontró carátula online para este nombre",
                        Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    /** Portadas online en lote: solo al tocarlo, nunca automático. */
    private void confirmBulkOnlineCovers() {
        File[] files = romDir.listFiles((d, n) -> {
            String x = n.toLowerCase(java.util.Locale.ROOT);
            return x.endsWith(".gba") || x.endsWith(".gb")
                    || x.endsWith(".gbc") || x.endsWith(".sgb");
        });
        int total = files == null ? 0 : files.length;
        if (total == 0) {
            Toast.makeText(this, "Sin juegos en la biblioteca", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("🌐 Portadas online para todos")
                .setMessage("Buscaré en libretro-thumbnails la portada de tus " + total
                        + " juego(s), una por una. Solo se reemplaza la portada si se "
                        + "encuentra una online (puede reemplazar una carátula propia). "
                        + "Usa internet; puedes cancelar cuando quieras.")
                .setPositiveButton("Buscar portadas", (d, w) -> bulkOnlineCovers(files))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void bulkOnlineCovers(File[] files) {
        bulkCoversCancel = false;
        // Diálogo de progreso propio Orange (antes ProgressDialog de sistema).
        LinearLayout progressBox = new LinearLayout(this);
        progressBox.setOrientation(LinearLayout.VERTICAL);
        progressBox.setPadding(dp(20), dp(8), dp(20), dp(8));
        TextView progressText = new TextView(this);
        progressText.setText("Buscando… 0/" + files.length);
        progressText.setTextColor(0xFFEEEEEE); progressText.setTextSize(15);
        progressText.setMaxLines(2); progressText.setLineSpacing(0, 1.05f);
        progressBox.addView(progressText);
        android.widget.ProgressBar progressBar = new android.widget.ProgressBar(
                this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(files.length);
        progressBar.setMinHeight(dp(12));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = dp(12);
        progressBox.addView(progressBar, barLp);
        AlertDialog progress = styleOrangeDialog(new AlertDialog.Builder(this)
                .setTitle("🌐 Portadas online")
                .setView(progressBox)
                .setCancelable(true)
                .setNegativeButton("Cancelar", (d, w) -> bulkCoversCancel = true)
                .setOnCancelListener(d -> bulkCoversCancel = true)
                .create());
        progress.show();
        new Thread(() -> {
            int found = 0, done = 0;
            for (File rom : files) {
                if (bulkCoversCancel || isFinishing() || isDestroyed()) break;
                Bitmap cover = fetchOnlineCover(rom);
                if (cover != null) { writeCoverPng(rom, cover); cover.recycle(); found++; }
                done++;
                final int dNow = done, fNow = found;
                postUi(() -> {
                    progressBar.setProgress(dNow);
                    progressText.setText("Buscando… " + dNow + "/" + files.length
                            + " · encontradas " + fNow);
                });
            }
            final int fFinal = found, dFinal = done;
            postUi(() -> {
                progress.dismiss();
                if (coverCache != null) coverCache.evictAll();
                refresh();
                Toast.makeText(this, (bulkCoversCancel ? "Cancelado. " : "")
                        + "Portadas online: " + fFinal + " de " + dFinal + " revisadas",
                        Toast.LENGTH_LONG).show();
            });
        }, "orange-covers-bulk").start();
    }

    private void showNetLinkMenu() {
        new AlertDialog.Builder(this)
                .setTitle("🌐 Link internet 3-4 jugadores (GBA)")
                .setItems(new String[]{"Crear sala · 3 jugadores",
                        "Unirse con código · 3 jugadores",
                        "Crear sala · 4 jugadores",
                        "Unirse con código · 4 jugadores"}, (d, w) ->
                        startNetLink(w == 0 || w == 2, w < 2 ? 3 : 4))
                .show();
    }

    private void showSkinsMenu() {
        choose("🎨 Carcasa horizontal (skins 3D)", Prefs.CARCASAS_HORIZONTAL,
                prefs.carcasaHorizontal(), i -> {
                    prefs.set("carcasaHorizontal", i);
                    choose("🖼 Relleno de pantalla", Prefs.MARCOS, prefs.marco(),
                            j -> {
                                prefs.set("marco", j);
                                Toast.makeText(this, "Skin guardada: "
                                        + Prefs.CARCASAS_HORIZONTAL[i] + " · "
                                        + Prefs.MARCOS[j], Toast.LENGTH_LONG).show();
                            });
                });
    }

    private void showOcrInfo() {
        File recent = mostRecentRom();
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("🔎 OCR interno de pantalla")
                .setMessage("Dentro de un juego toca ☰ → «OCR interno de pantalla (ML Kit)»: "
                        + "lee el texto de la pantalla dentro de Orange GBA, lo copias y lo "
                        + "pegas en el traductor offline. El modelo se descarga una vez por "
                        + "Google Play Services y luego funciona sin internet; Google Lens "
                        + "queda de respaldo si no lee texto.")
                .setNegativeButton("Entendido", null);
        if (recent != null) b.setPositiveButton("▶ Seguir jugando",
                (d, w) -> play(recent));
        b.show();
    }


    private File coverFile(File rom) { return new File(coverDir, rom.getName() + ".png"); }

    /** Decodifica una imagen ya reducida al tamaño destino (sin cargar la foto completa). */
    private static Bitmap decodeScaled(File file, int w, int h) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= w && bounds.outHeight / (sample * 2) >= h)
            sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        if (bmp == null) return null;
        if (bmp.getWidth() == w && bmp.getHeight() == h) return bmp;
        Bitmap scaled = Bitmap.createScaledBitmap(bmp, w, h, true);
        if (scaled != bmp) bmp.recycle();
        return scaled;
    }

    private String coverKey(File rom, int w, int h) {
        // Sin exists()/lastModified() por celda: el metadato vive en caché y
        // se actualiza al escribir una portada (writeCoverPng).
        String meta = coverMetaCache.get(rom.getName());
        if (meta == null) {
            File cf = coverFile(rom);
            meta = cf.exists() ? cf.lastModified() + ":" + cf.length() : "gen";
            coverMetaCache.put(rom.getName(), meta);
        }
        return rom.getName() + "|" + w + "x" + h + "|" + meta;
    }

    /** Carátula ya en caché o null; nunca decodifica en el hilo UI. */
    private Bitmap cachedCover(String key) {
        Bitmap cached = coverCache.get(key);
        return cached != null && !cached.isRecycled() ? cached : null;
    }

    /** Carga la carátula en segundo plano y la pone solo si la celda sigue siendo ese juego. */
    private void loadCoverAsync(File rom, int w, int h, String key, ImageView target) {
        synchronized (coversWaiting) {
            java.util.List<ImageView> waiting = coversWaiting.get(key);
            if (waiting != null) {
                if (!waiting.contains(target) && waiting.size() < 8) waiting.add(target);
                return;
            }
            waiting = new ArrayList<>();
            waiting.add(target);
            coversWaiting.put(key, waiting);
        }
        try {
            coverExec.execute(() -> {
                File cf = coverFile(rom);
                Bitmap bmp = cf.exists() ? decodeScaled(cf, w, h) : null;
                if (bmp == null) bmp = generatedCover(rom, w, h);
                coverCache.put(key, bmp);
                java.util.List<ImageView> waiting;
                synchronized (coversWaiting) { waiting = coversWaiting.remove(key); }
                Bitmap loaded = bmp;
                postUi(() -> {
                    if (waiting != null) for (ImageView iv : waiting)
                        if (key.equals(iv.getTag())) {
                            iv.setBackgroundColor(Color.TRANSPARENT);
                            iv.setImageBitmap(loaded);
                        }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            synchronized (coversWaiting) { coversWaiting.remove(key); }
        }
    }

    private Bitmap generatedCover(File rom, int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        int hash = rom.getName().hashCode();
        float hue = Math.abs(hash % 360);
        int c1 = Color.HSVToColor(new float[]{hue, 0.85f, 0.95f});
        int c2 = Color.HSVToColor(new float[]{(hue + 60) % 360, 0.9f, 0.55f});
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, w, h, c1, c2, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        // Franja tipo cartucho
        p.setShader(null); p.setColor(0x55000000);
        c.drawRect(0, 0, w, h * 0.16f, p);
        p.setColor(Color.WHITE); p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        String name = RomPresentation.displayName(rom).trim();
        String initials = name.isEmpty() ? "?" : name.substring(0,
                Math.min(name.length(), name.offsetByCodePoints(0,
                        Math.min(2, name.codePointCount(0, name.length())))))
                .toUpperCase(java.util.Locale.ROOT);
        p.setTextSize(w * 0.42f);
        c.drawText(initials, w / 2f, h * 0.62f, p);
        p.setTextSize(w * 0.10f);
        String shortTitle = name.length() > 22 ? name.substring(0, 22) + "…" : name;
        c.drawText(shortTitle, w / 2f, h * 0.78f, p);
        p.setTextSize(w * 0.11f);
        int dot = rom.getName().lastIndexOf('.');
        String ext = (dot >= 0 ? rom.getName().substring(dot + 1) : "ROM")
                .toUpperCase(java.util.Locale.ROOT);
        c.drawText(ext, w / 2f, h * 0.88f, p);
        return bmp;
    }

    private class RomAdapter extends BaseAdapter {
        @Override public int getCount() { return roms.size(); }
        @Override public Object getItem(int i) { return roms.get(i); }
        @Override public long getItemId(int i) { return roms.get(i).getName().hashCode(); }
        @Override public boolean hasStableIds() { return true; }
        private class Holder {
            LinearLayout cell; ImageView img; TextView label; TextView info; Button menu;
            boolean isList; boolean highlighted; File rom;
        }

        @Override public View getView(int i, View convert, ViewGroup parent) {
            File rom = roms.get(i);
            boolean isList = currentVista == 1;
            Holder holder;
            if (convert != null && convert.getTag() instanceof Holder
                    && ((Holder) convert.getTag()).isList == isList) {
                holder = (Holder) convert.getTag();
            } else {
                holder = new Holder();
                holder.isList = isList;
                holder.cell = new LinearLayout(MainActivity.this);
                holder.cell.setOrientation(isList ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
                holder.cell.setGravity(isList ? Gravity.CENTER_VERTICAL : Gravity.CENTER_HORIZONTAL);
                holder.cell.setPadding(dp(6), dp(6), dp(6), dp(6));
                holder.cell.setBackground(tvStateDrawable(dp(14), 0x22FFFFFF));
                holder.img = new ImageView(MainActivity.this);
                holder.img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                holder.cell.addView(holder.img);
                LinearLayout texts = new LinearLayout(MainActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                holder.label = new TextView(MainActivity.this);
                holder.label.setTextColor(Color.WHITE);
                holder.label.setTextSize(isList ? 16 : 13);
                holder.label.setGravity(isList ? Gravity.START : Gravity.CENTER);
                holder.label.setTypeface(null, android.graphics.Typeface.BOLD);
                holder.label.setMaxLines(isList ? 2 : 3);
                holder.label.setLineSpacing(0, 1.05f);
                holder.label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                texts.addView(holder.label);
                holder.info = new TextView(MainActivity.this);
                holder.info.setTextColor(0xFFCCCCCC);
                holder.info.setGravity(isList ? Gravity.START : Gravity.CENTER);
                holder.info.setTextSize(isList ? 14 : 13);
                holder.info.setLineSpacing(0, 1.05f);
                holder.info.setMaxLines(3);
                holder.info.setEllipsize(android.text.TextUtils.TruncateAt.END);
                texts.addView(holder.info);
                holder.cell.addView(texts, new LinearLayout.LayoutParams(
                        isList ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, isList ? 1 : 0));
                holder.menu = chip("⋮");
                holder.menu.setTextSize(17);
                LinearLayout.LayoutParams menuLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (isList) menuLp.leftMargin = dp(6);
                else menuLp.gravity = Gravity.END;
                holder.cell.addView(holder.menu, menuLp);
                holder.cell.setFocusable(true);
                holder.cell.setMinimumHeight(dp(isList ? 88 : 48));
                // Listeners una sola vez por celda reciclada (antes se
                // reasignaban con lambdas nuevas en cada getView al desplazar).
                final Holder fh = holder;
                holder.menu.setOnClickListener(v -> { if (fh.rom != null) romMenu(fh.rom); });
                holder.cell.setOnClickListener(v -> { if (fh.rom != null) play(fh.rom); });
                holder.cell.setOnLongClickListener(v -> {
                    if (fh.rom == null) return false;
                    romMenu(fh.rom); return true;
                });
                holder.cell.setTag(holder);
            }
            holder.rom = rom;
            int cw = isList ? dp(72) : dp(currentVista == 2 ? 160 : 112);
            int ch = isList ? dp(52) : (int) (cw * 1.25f);
            // Sin asignar LayoutParams nuevos si el tamaño no cambió (scroll).
            ViewGroup.LayoutParams curLp = holder.img.getLayoutParams();
            if (curLp == null || curLp.width != cw || curLp.height != ch)
                holder.img.setLayoutParams(new LinearLayout.LayoutParams(cw, ch));
            int bw = Math.max(cw, 60), bh = Math.max(ch, 60);
            String key = coverKey(rom, bw, bh);
            holder.img.setTag(key);
            Bitmap cached = cachedCover(key);
            if (cached != null) {
                holder.img.setBackgroundColor(Color.TRANSPARENT);
                holder.img.setImageBitmap(cached);
            }
            else {
                holder.img.setImageBitmap(null);
                holder.img.setBackgroundColor(0x33FFFFFF);
                loadCoverAsync(rom, bw, bh, key, holder.img);
            }
            boolean highlighted = rom.getName().equals(highlightRom);
            if (highlighted != holder.highlighted) {
                holder.highlighted = highlighted;
                holder.cell.setBackground(tvStateDrawable(dp(14),
                        highlighted ? 0x38FFFFFF : 0x22FFFFFF));
            }
            String name = RomPresentation.displayName(rom);
            boolean favorite = isFavorite(rom);
            holder.img.setContentDescription("Carátula de " + name);
            holder.label.setText((highlighted ? "🆕 " : favorite ? "★ " : "") + name);
            holder.info.setText(gameInfoLine(rom));
            holder.menu.setContentDescription("Opciones de " + name);
            holder.cell.setContentDescription(name
                    + (favorite ? ", favorito" : "")
                    + ". Toca para jugar, mantén presionado para opciones");
            return holder.cell;
        }
    }

    private File[] romFilesSorted() {
        File[] files = romDir.listFiles((d, n) -> {
            String s = n.toLowerCase(java.util.Locale.ROOT);
            return s.endsWith(".gba") || s.endsWith(".gb") || s.endsWith(".gbc") || s.endsWith(".sgb");
        });
        if (files == null) return new File[0];
        java.util.Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return files;
    }

    private void startMultiplayerN(int players) {
        pickGames(players, 0, new java.util.ArrayList<>());
    }

    private void pickGames(int players, int idx, java.util.List<String> chosen) {
        File[] files = romFilesSorted();
        if (files.length == 0) {
            Toast.makeText(this, "Primero agrega ROMs a la biblioteca", Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = RomPresentation.displayName(files[i]);
        new AlertDialog.Builder(this)
                .setTitle("🔗 Elige juego del Jugador " + (idx + 1) + " de " + players)
                .setItems(names, (d, w) -> {
                    chosen.add(files[w].getAbsolutePath());
                    if (chosen.size() < players) pickGames(players, idx + 1, chosen);
                    else {
                        Intent i = new Intent(this, MultiplayerActivity.class);
                        i.putExtra("roms", chosen.toArray(new String[0]));
                        i.putExtra("mode", 0);
                        startActivity(i);
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void startSingleMode(int mode) {
        File[] files = romFilesSorted();
        java.util.List<File> filtered = new java.util.ArrayList<>();
        for (File f : files) {
            String n = f.getName().toLowerCase(java.util.Locale.ROOT);
            boolean gb = n.endsWith(".gb") || n.endsWith(".gbc") || n.endsWith(".sgb");
            if (mode == 1 && gb) filtered.add(f);
            if (mode == 2 && n.endsWith(".gba")) filtered.add(f);
        }
        if (filtered.isEmpty()) {
            Toast.makeText(this, mode == 1 ? "Agrega un juego GB/GBC para Printer"
                    : "Agrega un juego GBA para e-Reader", Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[filtered.size()];
        for (int i = 0; i < filtered.size(); i++) names[i] = RomPresentation.displayName(filtered.get(i));
        new AlertDialog.Builder(this)
                .setTitle(mode == 1 ? "🖨 Elige juego GB/GBC" : "🃏 Elige juego GBA e-Reader")
                .setItems(names, (d, w) -> {
                    Intent i = new Intent(this, MultiplayerActivity.class);
                    i.putExtra("roms", new String[]{filtered.get(w).getAbsolutePath()});
                    i.putExtra("mode", mode);
                    startActivity(i);
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void startWifi(boolean host) {
        File[] files = romFilesSorted();
        if (files.length == 0) {
            Toast.makeText(this, "Primero agrega ROMs a la biblioteca", Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = RomPresentation.displayName(files[i]);
        new AlertDialog.Builder(this)
                .setTitle(host ? "📶 WiFi · elige tu juego (Jugador 1)"
                        : "📶 WiFi · elige tu juego (Jugador 2)")
                .setItems(names, (d, w) -> {
                    Intent i = new Intent(this, WifiActivity.class);
                    i.putExtra("host", host);
                    i.putExtra("rom", files[w].getAbsolutePath());
                    startActivity(i);
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void startBluetooth(boolean host) {
        File[] files = romFilesSorted();
        if (files.length == 0) {
            Toast.makeText(this, "Primero agrega ROMs a la biblioteca", Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = RomPresentation.displayName(files[i]);
        new AlertDialog.Builder(this)
                .setTitle(host ? "🔵 Bluetooth · elige tu juego (Jugador 1)"
                        : "🔵 Bluetooth · elige tu juego (Jugador 2)")
                .setItems(names, (d, w) -> {
                    Intent i = new Intent(this, WifiActivity.class);
                    i.putExtra("host", host);
                    i.putExtra("transport", "bluetooth");
                    i.putExtra("rom", files[w].getAbsolutePath());
                    startActivity(i);
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void startNetplayExtras() {
        File[] files = romFilesSorted();
        if (files.length == 0) { Toast.makeText(this, "Primero agrega ROMs", Toast.LENGTH_LONG).show(); return; }
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = RomPresentation.displayName(files[i]);
        new AlertDialog.Builder(this).setTitle("🌐 Netplay sala · elige tu juego")
                .setItems(names, (d, w) -> { Intent i = new Intent(this, ExtrasActivity.class); i.putExtra("rom", files[w].getAbsolutePath()); startActivity(i); })
                .setNegativeButton("Cancelar", null).show();
    }

    /** Link internet/WiFi 3-4 jugadores GBA: anfitrión relay estrella. */
    private void startNetLink(boolean host, int players) {
        java.util.List<File> gba = new java.util.ArrayList<>();
        for (File f : romFilesSorted())
            if (f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".gba")) gba.add(f);
        if (gba.isEmpty()) {
            Toast.makeText(this, "Link 3-4 solo GBA: agrega un juego .gba",
                    Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[gba.size()];
        for (int i = 0; i < gba.size(); i++) names[i] = RomPresentation.displayName(gba.get(i));
        new AlertDialog.Builder(this)
                .setTitle("🌐 Link " + players + " jugadores · elige tu juego GBA")
                .setItems(names, (d, w) -> {
                    File rom = gba.get(w);
                    if (host) {
                        Intent i = new Intent(this, NetLinkActivity.class);
                        i.putExtra("host", true);
                        i.putExtra("players", players);
                        i.putExtra("rom", rom.getAbsolutePath());
                        startActivity(i);
                    } else {
                        android.widget.EditText input = new android.widget.EditText(this);
                        input.setHint("Código OGB" + players + "-… o IP del anfitrión");
                        input.setSingleLine(true);
                        input.setMinHeight(dp(52));
                        new AlertDialog.Builder(this)
                                .setTitle("🌐 Unirse a sala de " + players + " jugadores")
                                .setMessage("Pega el código de sala del anfitrión o su IP "
                                        + "(pública con puertos TCP 47620 + UDP 47622, o IP de VPN/Tailscale).")
                                .setView(input)
                                .setPositiveButton("Unirse", (dd, ww) -> {
                                    String[] decoded = NetLinkActivity.decodeRoom(
                                            input.getText().toString());
                                    if (decoded == null) {
                                        Toast.makeText(this, "Código/IP inválido",
                                                Toast.LENGTH_LONG).show();
                                        return;
                                    }
                                    int roomPlayers = players;
                                    try { roomPlayers = Integer.parseInt(decoded[1]); }
                                    catch (Exception ignored) {}
                                    Intent i = new Intent(this, NetLinkActivity.class);
                                    i.putExtra("host", false);
                                    i.putExtra("players", roomPlayers);
                                    i.putExtra("peerIp", decoded[0]);
                                    i.putExtra("rom", rom.getAbsolutePath());
                                    startActivity(i);
                                })
                                .setNegativeButton("Cancelar", null)
                                .show();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }
    private void play(File rom) {
        // v1.42: doble toque en una tarjeta abría dos emuladores.
        if (rom == null || !gate("play", 1500)) return;
        // v1.43: si Android no deja leer el original (descarga de otra
        // app vista por el escaneo), ofrecer re-vincularlo con el
        // selector del sistema en vez de fallar dentro del emulador.
        if (RomRef.isRef(rom)) {
            new Thread(() -> {
                boolean ok = RomLoader.probe(this, rom);
                if (ok) postUi(() -> playNow(rom));
                else postUi(() -> showRelink(rom));
            }).start();
            return;
        }
        playNow(rom);
    }

    private void showRelink(File rom) {
        new AlertDialog.Builder(this)
                .setTitle("📂 No se puede leer el archivo original")
                .setMessage("Android no deja abrir «" + rom.getName()
                        + "» desde su carpeta (suele pasar con descargas "
                        + "de otra app). Elige el mismo archivo con el "
                        + "selector y Orange GBA guardará ese permiso; "
                        + "tu partida y estados no se tocan.")
                .setPositiveButton("Elegir el archivo", (d, w) -> {
                    relinkTarget = rom;
                    Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    pick.setType("*/*");
                    pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    pick.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(pick, REQ_RELINK);
                })
                .setNeutralButton("Acceso a todos los archivos",
                        (d, w) -> requestSystemScan())
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void playNow(File rom) {
        long today = Compat.epochDay();
        java.util.Set<Long> days = SafeLogic.parseDays(prefs.texto("diasJugados", ""));
        days.add(today);
        java.util.List<String> dayText = new ArrayList<>();
        for (Long d : days) dayText.add(String.valueOf(d));
        prefs.set("diasJugados", Compat.join(",", dayText));
        prefs.set("last:" + rom.getName(), System.currentTimeMillis());
        prefs.set("plays:" + rom.getName(), prefs.veces(rom.getName()) + 1);
        Intent i = new Intent(this, EmulatorActivity.class);
        i.putExtra("rom", rom.getAbsolutePath());
        startActivity(i);
    }

    private void chooseTag() {
        java.util.TreeSet<String> all = new java.util.TreeSet<>();
        File[] files = romDir.listFiles();
        if (files != null) for (File f : files)
            for (String t : prefs.etiquetas(f.getName()).split(","))
                if (!t.trim().isEmpty()) all.add(t.trim());
        java.util.List<String> opts = new ArrayList<>();
        opts.add("Todas las etiquetas"); opts.addAll(all);
        if (all.isEmpty()) {
            Toast.makeText(this, "Sin etiquetas: mantén presionado un juego → Tercera ronda", Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("🏷 Filtrar por etiqueta")
                .setItems(opts.toArray(new String[0]), (d, w) -> {
                    prefs.set("etiquetaSel", w == 0 ? "" : opts.get(w));
                    buildUi();
                }).show();
    }

    private void romMenu(File rom) {
        if (rom == null || !gate("rom-menu:" + rom.getName(), 700)) return;
        String[] opts = {"▶ Jugar", prefs.favorito(rom.getName()) ? "☆ Quitar favorito" : "★ Marcar favorito",
                "🖼 Cambiar carátula", "↺ Quitar carátula", "🗂 Colección",
                "💾 Exportar partida (.sav)", "📂 Importar partida (.sav)",
                "ℹ Información", "✎ Renombrar", "🧩 Tercera ronda (etiquetas/notas/parche/editor)",
                "📌 Acceso directo en pantalla de inicio", "🌐 Buscar carátula online",
                "🗑 Eliminar ROM"};
        new AlertDialog.Builder(this)
                .setTitle(RomPresentation.displayName(rom))
                .setItems(opts, (d, w) -> {
                    switch (w) {
                        case 0: play(rom); break;
                        case 1:
                            prefs.set("fav:" + rom.getName(), !prefs.favorito(rom.getName()));
                            refresh(); break;
                        case 2:
                            coverTarget = rom;
                            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            pick.setType("image/*");
                            startActivityForResult(pick, REQ_COVER);
                            break;
                        case 3:
                            coverFile(rom).delete(); refresh(); break;
                        case 4: assignCollection(rom); break;
                        case 5: {
                            savTarget = rom;
                            File sav = new File(new File(getFilesDir(), "saves"), rom.getName() + ".sav");
                            if (!sav.exists()) {
                                Toast.makeText(this, "Este juego aún no tiene partida .sav",
                                        Toast.LENGTH_LONG).show();
                                break;
                            }
                            Intent out = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            out.setType("application/octet-stream");
                            out.putExtra(Intent.EXTRA_TITLE, RomPresentation.displayName(rom) + ".sav");
                            startActivityForResult(out, REQ_SAV_OUT);
                            break;
                        }
                        case 6: {
                            savTarget = rom;
                            new AlertDialog.Builder(this)
                                    .setTitle("Importar partida (.sav)")
                                    .setMessage("La partida elegida reemplazará la .sav actual de «"
                                            + RomPresentation.displayName(rom) + "». Se guarda una copia .bak de la anterior.")
                                    .setPositiveButton("Elegir .sav", (dd, ww) -> {
                                        Intent in = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                                        in.setType("*/*");
                                        in.addCategory(Intent.CATEGORY_OPENABLE);
                                        startActivityForResult(in, REQ_SAV_IN);
                                    })
                                    .setNegativeButton("Cancelar", null).show();
                            break;
                        }
                        case 7:
                            new AlertDialog.Builder(this).setTitle(RomPresentation.displayName(rom))
                                    .setMessage("Archivo: " + rom.getName() + "\nTamaño: " +
                                            String.format(java.util.Locale.ROOT, "%.2f MB", RomRef.displaySize(rom) / 1048576.0)
                                            + "\nOrigen: " + (RomRef.isRef(rom)
                                                    ? "archivo original (ZIP/ROM sin duplicar)"
                                                    : "copia interna antigua · ☰ → Liberar espacio") +
                                            "\nVeces jugado: " + prefs.veces(rom.getName()) +
                                            "\nFavorito: " + (prefs.favorito(rom.getName()) ? "sí" : "no") +
                                            "\nColección: " + (prefs.coleccion(rom.getName()).isEmpty() ? "—" : prefs.coleccion(rom.getName())) +
                                            "\nEtiquetas: " + (prefs.etiquetas(rom.getName()).isEmpty() ? "—" : prefs.etiquetas(rom.getName())) +
                                            "\nSistema: " + RomPresentation.systemLabel(rom) +
                                            "\nTiempo jugado: " + RomPresentation.formatPlayTime(prefs.segundos(rom.getName())) +
                                            "\nEstados guardados: " + stateCount(rom) + "/10" +
                                            "\nPartida .sav: " + (hasSav(rom) ? "sí" : "no") +
                                            "\nÚltimo jugado: " + (prefs.ultimo(rom.getName()) == 0 ? "nunca"
                                                    : new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm",
                                                            java.util.Locale.ROOT).format(
                                                            new java.util.Date(prefs.ultimo(rom.getName())))))
                                    .setPositiveButton("Cerrar", null).show(); break;
                        case 8: renameRom(rom); break;
                        case 9: {
                            Intent ex = new Intent(this, ExtrasActivity.class);
                            ex.putExtra("rom", rom.getAbsolutePath());
                            startActivity(ex);
                            break;
                        }
                        case 10: createShortcut(rom); break;
                        case 11: fetchOnlineCoverForced(rom); break;
                        case 12:
                            new AlertDialog.Builder(this)
                                    .setTitle("Eliminar ROM")
                                    .setMessage("Se borra «" + RomPresentation.displayName(rom) + "» de Orange GBA. Tu archivo original no se toca y tu partida/estados se conservan por si la vuelves a agregar.")
                                    .setPositiveButton("Eliminar", (dd, ww) -> {
                                        rom.delete(); coverFile(rom).delete(); refresh();
                                    })
                                    .setNegativeButton("Cancelar", null).show();
                            break;
                    }
                }).show();
    }

    /** Acceso directo fijado: icono del juego y entrada directa con estado automático. */
    private void createShortcut(File rom) {
        if (Build.VERSION.SDK_INT < 26) {
            Toast.makeText(this, "Accesos directos fijados requieren Android 8+",
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            android.content.pm.ShortcutManager sm =
                    getSystemService(android.content.pm.ShortcutManager.class);
            if (sm == null || !sm.isRequestPinShortcutSupported()) {
                Toast.makeText(this, "Tu lanzador no permite fijar accesos directos",
                        Toast.LENGTH_LONG).show();
                return;
            }
            Intent launch = new Intent(this, MainActivity.class);
            launch.setAction(Intent.ACTION_VIEW);
            launch.putExtra("shortcutRom", rom.getAbsolutePath());
            android.graphics.drawable.Icon icon;
            File cover = coverFile(rom);
            Bitmap bmp = cover.exists() ? decodeScaled(cover, 192, 192) : null;
            if (bmp != null) icon = android.graphics.drawable.Icon.createWithBitmap(bmp);
            else icon = android.graphics.drawable.Icon.createWithResource(
                    this, R.drawable.ic_launcher);
            android.content.pm.ShortcutInfo info =
                    new android.content.pm.ShortcutInfo.Builder(this, "rom:" + rom.getName())
                            .setShortLabel(RomPresentation.displayName(rom))
                            .setLongLabel("Jugar " + RomPresentation.displayName(rom) + " en Orange GBA")
                            .setIcon(icon)
                            .setIntent(launch)
                            .build();
            boolean ok = sm.requestPinShortcut(info, null);
            Toast.makeText(this, ok
                            ? "📌 Confirma el acceso directo en tu pantalla de inicio"
                            : "No se pudo pedir el acceso directo",
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo crear el acceso directo", Toast.LENGTH_LONG).show();
        }
    }

    /** Estadísticas: biblioteca, sistemas, tiempo, racha y más jugados. */
    private void showStats() {
        if (!gate("stats", 700)) return;
        File[] files = romDir.listFiles();
        java.util.List<File> games = new ArrayList<>();
        long totalSecs = 0;
        long totalRomBytes = 0;
        int totalPlays = 0;
        int favorites = 0, neverPlayed = 0, saves = 0, manualStates = 0, autoStates = 0;
        int gba = 0, gbc = 0, gb = 0, sgb = 0;
        long internalBytes = 0;
        int refGames = 0, copyGames = 0;
        File statesDir = new File(getFilesDir(), "states");
        if (files != null) for (File f : files) {
            String low = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (!(low.endsWith(".gba") || low.endsWith(".gb") || low.endsWith(".gbc")
                    || low.endsWith(".sgb"))) continue;
            games.add(f);
            totalSecs += prefs.segundos(f.getName());
            totalPlays += prefs.veces(f.getName());
            totalRomBytes += Math.max(0L, RomRef.displaySize(f));
            if (RomRef.isRef(f)) refGames++;
            else { copyGames++; internalBytes += f.length(); }
            if (prefs.favorito(f.getName())) favorites++;
            if (prefs.veces(f.getName()) <= 0 && prefs.segundos(f.getName()) <= 0
                    && prefs.ultimo(f.getName()) <= 0) neverPlayed++;
            if (hasSav(f)) saves++;
            manualStates += stateCount(f);
            if (new File(statesDir, f.getName() + ".autostate").isFile()) autoStates++;
            String system = RomPresentation.systemLabel(f);
            if ("GBA".equals(system)) gba++;
            else if ("GBC".equals(system)) gbc++;
            else if ("SGB".equals(system)) sgb++;
            else gb++;
        }
        games.sort(Comparator.comparingLong((File f) -> prefs.segundos(f.getName()))
                .reversed().thenComparing(File::getName));
        long today = Compat.epochDay();
        int streak = SafeLogic.streakDays(
                SafeLogic.parseDays(prefs.texto("diasJugados", "")), today);
        StringBuilder msg = new StringBuilder();
        msg.append("🎮 Juegos en biblioteca: ").append(games.size());
        msg.append("\n🕹 Sistemas: GBA ").append(gba).append(" · GBC ").append(gbc)
                .append(" · GB ").append(gb).append(" · SGB ").append(sgb);
        msg.append("\n★ Favoritos: ").append(favorites)
                .append(" · nunca jugados: ").append(neverPlayed);
        msg.append("\n💾 Juegos (tamaño real): ").append(SafeLogic.formatBytes(totalRomBytes))
                .append(" · partidas .sav: ").append(saves);
        msg.append("\n🔗 Sin duplicar (ZIP/original): ").append(refGames)
                .append(" · copias internas: ").append(copyGames)
                .append(" (").append(SafeLogic.formatBytes(internalBytes))
                .append(" en datos de la app)");
        msg.append("\n📂 Estados manuales: ").append(manualStates)
                .append(" · automáticos: ").append(autoStates);
        msg.append("\n⏱ Tiempo total jugado: ").append(RomPresentation.formatPlayTime(totalSecs));
        msg.append("\n▶ Partidas iniciadas: ").append(totalPlays);
        msg.append("\n🔥 Racha: ").append(streak)
                .append(streak == 1 ? " día" : " días");
        msg.append("\n\n🏆 Más jugados:");
        int shown = 0;
        for (File f : games) {
            if (prefs.segundos(f.getName()) <= 0 && prefs.veces(f.getName()) <= 0) continue;
            msg.append("\n").append(++shown).append(". ").append(RomPresentation.displayName(f))
                    .append(" · ").append(RomPresentation.formatPlayTime(prefs.segundos(f.getName())))
                    .append(" · ").append(prefs.veces(f.getName())).append(" veces");
            if (shown >= 5) break;
        }
        if (shown == 0) msg.append("\nAún no hay tiempo registrado: juega un rato y vuelve.");
        new AlertDialog.Builder(this)
                .setTitle("📊 Estadísticas Orange GBA")
                .setMessage(msg.toString())
                .setPositiveButton("Listo", null)
                .show();
    }

    private File biosFile(String name) {
        File dir = new File(getFilesDir(), "system");
        dir.mkdirs();
        return new File(dir, name);
    }

    private String biosStatus() {
        StringBuilder sb = new StringBuilder();
        String[][] known = {{"gba_bios.bin", "GBA"}, {"gbc_bios.bin", "GBC"},
                {"sgb_bios.bin", "SGB"}, {"gb_bios.bin", "GB"}};
        for (String[] k : known) {
            File f = biosFile(k[0]);
            if (f.exists()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(k[1]).append(" (").append(f.length()).append(" bytes)");
            }
        }
        return sb.length() == 0 ? "ninguno importado" : sb.toString();
    }

    private void chooseBiosToImport() {
        String[] labels = {"GBA · gba_bios.bin (16384 bytes)",
                "GBC · gbc_bios.bin (2304 bytes)",
                "SGB · sgb_bios.bin (256 bytes)",
                "GB · gb_bios.bin (256 bytes)"};
        String[] names = {"gba_bios.bin", "gbc_bios.bin", "sgb_bios.bin", "gb_bios.bin"};
        int[] sizes = {16384, 2304, 256, 256};
        new AlertDialog.Builder(this)
                .setTitle("Importar tu BIOS propio (opcional)")
                .setMessage("Orange GBA no incluye BIOS. Importa solo el tuyo, "
                        + "extraído de tu consola. Se guarda privado en la app.")
                .setItems(labels, (d, w) -> {
                    biosTargetName = names[w];
                    biosTargetSize = sizes[w];
                    Intent in = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    in.setType("*/*");
                    in.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(in, REQ_BIOS);
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private java.util.Set<String> allCollections() {
        java.util.TreeSet<String> out = new java.util.TreeSet<>();
        File[] files = romDir.listFiles();
        if (files != null) for (File f : files) {
            String c = prefs.coleccion(f.getName());
            if (!c.isEmpty()) out.add(c);
        }
        return out;
    }

    private void chooseCollection() {
        java.util.List<String> opts = new ArrayList<>();
        opts.add("Todas");
        opts.addAll(allCollections());
        String cur = prefs.texto("coleccionSel", "");
        int idx = cur.isEmpty() ? 0 : Math.max(0, opts.indexOf(cur));
        new AlertDialog.Builder(this).setTitle("Colección")
                .setSingleChoiceItems(opts.toArray(new String[0]), idx, (d, w) -> {
                    prefs.set("coleccionSel", w == 0 ? "" : opts.get(w));
                    d.dismiss(); buildUi();
                }).show();
    }

    private void assignCollection(File rom) {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("Ej. Pokémon, Mario, Hacks, Favoritos");
        input.setPadding(dp(20), dp(12), dp(20), dp(12));
        input.setMinHeight(dp(52));
        input.setText(prefs.coleccion(rom.getName()));
        new AlertDialog.Builder(this).setTitle("Colección de " + RomPresentation.displayName(rom)).setView(input)
                .setPositiveButton("Guardar", (d, w) -> {
                    prefs.set("col:" + rom.getName(), input.getText().toString().trim());
                    refresh();
                })
                .setNeutralButton("Quitar", (d, w) -> { prefs.set("col:" + rom.getName(), ""); refresh(); })
                .setNegativeButton("Cancelar", null).show();
    }

    private void showAchievements() {
        if (!gate("achievements", 700)) return;
        File[] files = romDir.listFiles((d, n) -> {
            String s = n.toLowerCase(java.util.Locale.ROOT);
            return s.endsWith(".gba") || s.endsWith(".gb") || s.endsWith(".gbc") || s.endsWith(".sgb");
        });
        int total = files == null ? 0 : files.length;
        int played = 0, favs = 0; long secs = 0; int plays = 0;
        if (files != null) for (File f : files) {
            if (prefs.veces(f.getName()) > 0) played++;
            if (prefs.favorito(f.getName())) favs++;
            secs += prefs.segundos(f.getName());
            plays += prefs.veces(f.getName());
        }
        int colecciones = allCollections().size();
        String msg = (total >= 1 ? "✅" : "⬜") + " Primer juego en biblioteca (" + total + ")\n"
                + (total >= 10 ? "✅" : "⬜") + " Coleccionista: 10 juegos\n"
                + (played >= 1 ? "✅" : "⬜") + " Primera partida\n"
                + (plays >= 25 ? "✅" : "⬜") + " 25 partidas (" + plays + ")\n"
                + (secs >= 3600 ? "✅" : "⬜") + " 1 hora jugada (" + (secs / 60) + " min)\n"
                + (secs >= 36000 ? "✅" : "⬜") + " 10 horas jugadas\n"
                + (favs >= 5 ? "✅" : "⬜") + " 5 favoritos (" + favs + ")\n"
                + (colecciones >= 3 ? "✅" : "⬜") + " 3 colecciones (" + colecciones + ")";
        new AlertDialog.Builder(this).setTitle("🏆 Logros locales").setMessage(msg)
                .setPositiveButton("Cerrar", null).show();
    }

    private void renameRom(File rom) {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setText(RomPresentation.displayName(rom));
        input.setPadding(dp(20), dp(12), dp(20), dp(12));
        input.setMinHeight(dp(52));
        input.setSingleLine(true);
        input.setSelection(input.getText().length());
        new AlertDialog.Builder(this).setTitle("Renombrar").setView(input)
                .setPositiveButton("Guardar", (d, w) -> {
                    String name = input.getText().toString().trim()
                            .replaceAll("[/\\\\:*?\"<>|]", "_");
                    if (name.isEmpty()) return;
                    String ext = rom.getName().substring(rom.getName().lastIndexOf('.'));
                    File dst = new File(romDir, name + ext);
                    if (dst.getName().equals(rom.getName())) return;
                    if (dst.exists()) {
                        Toast.makeText(this, "Ya existe un juego con ese nombre",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (!rom.renameTo(dst)) {
                        Toast.makeText(this, "No se pudo renombrar", Toast.LENGTH_LONG).show();
                        return;
                    }
                    // Mover todo lo asociado: antes la partida/estados quedaban
                    // huérfanos bajo el nombre viejo y el juego parecía nuevo.
                    File cf = coverFile(rom);
                    if (cf.exists()) cf.renameTo(coverFile(dst));
                    moveAssociated(new File(getFilesDir(), "saves"),
                            rom.getName() + ".sav", dst.getName() + ".sav");
                    moveAssociated(new File(getFilesDir(), "saves"),
                            rom.getName() + ".p2.sav", dst.getName() + ".p2.sav");
                    File states = new File(getFilesDir(), "states");
                    for (int slot = 1; slot <= 10; slot++) {
                        moveAssociated(states, rom.getName() + ".state" + slot,
                                dst.getName() + ".state" + slot);
                        moveAssociated(states, rom.getName() + ".state" + slot + ".png",
                                dst.getName() + ".state" + slot + ".png");
                    }
                    moveAssociated(states, rom.getName() + ".autostate",
                            dst.getName() + ".autostate");
                    prefs.renombrarRom(rom.getName(), dst.getName());
                    coverCache.evictAll();
                    refresh();
                    Toast.makeText(this, "Renombrado con su partida y estados",
                            Toast.LENGTH_SHORT).show();
                }).setNegativeButton("Cancelar", null).show();
    }

    private static void moveAssociated(File dir, String from, String to) {
        File src = new File(dir, from);
        if (src.exists()) src.renameTo(new File(dir, to));
    }

    private void recordImport(File dst, boolean existed) {
        if (!recordingImport) return;
        String name = RomPresentation.displayName(dst);
        List<String> list = existed ? importExistingNames : importNewNames;
        if (!list.contains(name)) list.add(name);
    }

    /** Tras importar: Todos, sin filtros, aviso con nombre y salto a la ROM. */
    private void showImportedRoms(int bad) {
        // Recientes/Favoritos/búsqueda ocultan una ROM nunca jugada: por eso
        // un ZIP importado parecía no aparecer. Se limpia todo filtro.
        prefs.set("biblioteca", 0);
        prefs.set("sistemaSel", "");
        prefs.set("coleccionSel", "");
        prefs.set("etiquetaSel", "");
        searchQuery = "";
        String focusName = !importNewNames.isEmpty() ? importNewNames.get(0)
                : !importExistingNames.isEmpty() ? importExistingNames.get(0) : "";
        highlightRom = "";
        if (!focusName.isEmpty()) {
            File[] files = romDir.listFiles();
            if (files != null) for (File f : files)
                if (RomPresentation.displayName(f).equals(focusName)) { highlightRom = f.getName(); break; }
        }
        buildUi();
        if (!highlightRom.isEmpty()) {
            View target = prefs.vista() == 1 ? list : grid;
            if (target != null) target.post(() -> {
                for (int i = 0; i < roms.size(); i++) {
                    if (roms.get(i).getName().equals(highlightRom)) {
                        if (list != null && list.getVisibility() == View.VISIBLE)
                            list.smoothScrollToPosition(i);
                        else if (grid != null) grid.smoothScrollToPosition(i);
                        break;
                    }
                }
            });
        }
        StringBuilder msg = new StringBuilder();
        if (!importNewNames.isEmpty())
            msg.append("🆕 Nueva en tu biblioteca: ")
                    .append(Compat.join(", ", importNewNames));
        if (!importExistingNames.isEmpty()) {
            if (msg.length() > 0) msg.append("\n");
            msg.append("Ya existía (actualizada): ")
                    .append(Compat.join(", ", importExistingNames));
        }
        if (msg.length() == 0)
            msg.append("No se importó ninguna ROM válida");
        if (bad > 0) msg.append("\n").append(bad)
                .append(" ignorada(s): no .gba/.gb/.gbc/.sgb ni ZIP/7z/RAR con ROMs");
        Toast.makeText(this, msg.toString(), Toast.LENGTH_LONG).show();
    }


    private long crc32File(File f) {
        try (InputStream in = new FileInputStream(f)) {
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) crc.update(buf, 0, n);
            return crc.getValue();
        } catch (Exception e) { return -1; }
    }

    private long crc32Uri(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return -1;
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) crc.update(buf, 0, n);
            return crc.getValue();
        } catch (Exception e) { return -1; }
    }

    private long querySize(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.SIZE);
                if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx);
            }
        } catch (Exception ignored) {}
        if ("file".equals(uri.getScheme()) && uri.getPath() != null)
            return new File(uri.getPath()).length();
        return -1;
    }

    private void takePersistable(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {}
    }

    /**
     * Agrega una referencia ligera al archivo original. Devuelve 1 si es
     * nueva/convertida, 0 si ya existía y -1 si no se pudo.
     * Una copia interna solo se libera si tamaño y CRC coinciden con el
     * original: nunca se borra un juego sin verificar su reemplazo.
     */
    private int addReference(String name, String kind, Uri source, String entry,
                             long size, long crc, boolean overwriteExisting) {
        // v1.48: «Cristales-del-Cielo (2).gba» es la descarga nueva del
        // mismo juego, no otro juego: la entrada se llama sin el « (n)».
        String clean = RomRef.stripCopySuffix(new File(name).getName());
        if (clean.isEmpty() || size > RomRef.MAX_ROM_BYTES) return -1;
        RomRef ref = new RomRef(kind, source.toString(), entry, size, crc,
                queryModified(source));
        // Misma referencia ya en biblioteca (aunque tenga nombre (2)).
        File[] all = romDir.listFiles();
        if (all != null) for (File f : all) {
            RomRef old = RomRef.read(f);
            if (old != null && old.source.equals(ref.source)
                    && old.entry.equals(ref.entry)) {
                // Refrescar tamaño/fecha: el original pudo crecer
                // (256 KB -> 4 MB) sin cambiar de ruta.
                if (size > 0 && (old.size != size || old.mtime != ref.mtime))
                    ref.writeTo(f);
                recordImport(f, true);
                return 0;
            }
        }
        // Mismo juego con otra copia descargada (« (2)», otra carpeta o
        // versión de otro tamaño): actualizar la entrada existente en
        // vez de crear un duplicado. La copia vieja escaneada después
        // no pisa a la nueva: manda la fecha del archivo original.
        if (all != null) for (File f : all) {
            RomRef old = RomRef.read(f);
            if (old == null || !RomRef.sameGameName(f.getName(), clean))
                continue;
            boolean compatible = ("raw".equals(kind) && "raw".equals(old.kind))
                    || RomRef.sameGameName(entry, old.entry);
            if (!compatible) continue;
            long oldMtime = old.mtime > 0 ? old.mtime
                    : queryModified(Uri.parse(old.source));
            boolean oldBroken = isBrokenFileSource(old.source);
            boolean newer = ref.mtime > 0 && (oldMtime <= 0
                    || ref.mtime >= oldMtime);
            if (overwriteExisting || oldBroken || newer
                    || (size > 0 && old.size == size)) {
                if (ref.writeTo(f)) { recordImport(f, true); return 0; }
                return -1;
            }
            recordImport(f, true);
            return 0;
        }
        File dst = new File(romDir, clean);
        if (!dst.exists()) {
            if (ref.writeTo(dst)) { recordImport(dst, false); return 1; }
            return -1;
        }
        RomRef oldRef = RomRef.read(dst);
        if (oldRef != null) {
            if (ref.writeTo(dst)) { recordImport(dst, true); return 0; }
            return -1;
        }
        // Copia interna antigua: convertir solo con tamaño+CRC verificados,
        // o si el original es una versión más reciente y legible del
        // mismo juego (256 KB interno -> descarga nueva de 4 MB).
        boolean verifiedCopy = size > 0 && dst.length() == size
                && crc >= 0 && crc32File(dst) == crc;
        boolean newerReadable = ref.mtime > dst.lastModified()
                && isReadableFileSource(source, size);
        if (verifiedCopy || overwriteExisting || newerReadable) {
            long freed = dst.length();
            if (ref.writeTo(dst)) {
                if (verifiedCopy) {
                    lastConverted++;
                    lastFreedBytes += Math.max(0, freed - dst.length());
                }
                recordImport(dst, true);
                return 1;
            }
            return -1;
        }
        // Otro juego con el mismo nombre y sin fecha más reciente:
        // referencia con nombre (2), sin tocar la copia existente.
        return addReferenceUnique(clean, ref);
    }

    /** Fecha del archivo original (ms) o -1 si Android no la da. */
    private long queryModified(Uri uri) {
        try {
            if (uri != null && ("file".equals(uri.getScheme())
                    || uri.getScheme() == null) && uri.getPath() != null) {
                long m = new File(uri.getPath()).lastModified();
                return m > 0 ? m : -1;
            }
            try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int idx = c.getColumnIndex(
                            DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                    if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx);
                }
            }
        } catch (Exception ignored) {}
        return -1;
    }

    private boolean isBrokenFileSource(String source) {
        try {
            Uri uri = Uri.parse(source);
            if (("file".equals(uri.getScheme()) || uri.getScheme() == null)
                    && uri.getPath() != null)
                return !new File(uri.getPath()).isFile();
        } catch (Exception ignored) {}
        return false;
    }

    private boolean isReadableFileSource(Uri source, long size) {
        try {
            if (source != null && ("file".equals(source.getScheme())
                    || source.getScheme() == null) && source.getPath() != null) {
                File f = new File(source.getPath());
                return f.isFile() && f.canRead()
                        && (size <= 0 || f.length() == size);
            }
        } catch (Exception ignored) {}
        return false;
    }

    /**
     * v1.48: fusiona entradas duplicadas «Juego.gba» + «Juego (2).gba»
     * creadas por descargas repetidas. Gana la referencia cuyo original
     * es legible y más reciente; queda la entrada con el nombre limpio,
     * se borra solo el marcador duplicado (nunca el archivo original) y
     * la partida/estados del duplicado se mueven si la entrada que
     * queda no tenía. Devuelve cuántos duplicados se fusionaron.
     */
    private int dedupeLibraryDuplicates() {
        File[] all = romDir == null ? null : romDir.listFiles();
        if (all == null) return 0;
        java.util.Map<String, java.util.List<File>> groups =
                new java.util.LinkedHashMap<>();
        for (File f : all) {
            if (RomRef.read(f) == null) continue;
            String key = RomRef.stripCopySuffix(f.getName())
                    .toLowerCase(java.util.Locale.ROOT);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
        }
        int merged = 0;
        for (java.util.List<File> group : groups.values()) {
            if (group.size() < 2) continue;
            String baseName = RomRef.stripCopySuffix(group.get(0).getName());
            File target = new File(romDir, baseName);
            if (target.exists() && RomRef.read(target) == null)
                continue; // copia interna con ese nombre: no tocar
            File winner = null;
            RomRef winnerRef = null;
            long winnerScore = Long.MIN_VALUE;
            for (File f : group) {
                RomRef ref = RomRef.read(f);
                if (ref == null) continue;
                long mtime = ref.mtime > 0 ? ref.mtime
                        : queryModified(Uri.parse(ref.source));
                long score = isBrokenFileSource(ref.source)
                        ? Long.MIN_VALUE / 2
                        : (mtime > 0 ? mtime : 0);
                if (score > winnerScore
                        || (score == winnerScore && winnerRef != null
                        && ref.size > winnerRef.size)) {
                    winner = f;
                    winnerRef = ref;
                    winnerScore = score;
                }
            }
            if (winnerRef == null || !winnerRef.writeTo(target)) continue;
            for (File loser : group) {
                if (loser.getName().equals(target.getName())) continue;
                moveAssociatedIfAbsent(new File(getFilesDir(), "saves"),
                        loser.getName() + ".sav", target.getName() + ".sav");
                moveAssociatedIfAbsent(new File(getFilesDir(), "saves"),
                        loser.getName() + ".p2.sav",
                        target.getName() + ".p2.sav");
                File states = new File(getFilesDir(), "states");
                for (int slot = 1; slot <= 10; slot++) {
                    moveAssociatedIfAbsent(states,
                            loser.getName() + ".state" + slot,
                            target.getName() + ".state" + slot);
                    moveAssociatedIfAbsent(states,
                            loser.getName() + ".state" + slot + ".png",
                            target.getName() + ".state" + slot + ".png");
                }
                moveAssociatedIfAbsent(states, loser.getName() + ".autostate",
                        target.getName() + ".autostate");
                if (prefs.veces(target.getName()) <= 0
                        && prefs.veces(loser.getName()) > 0)
                    prefs.renombrarRom(loser.getName(), target.getName());
                if (loser.delete()) merged++;
            }
        }
        return merged;
    }

    private static void moveAssociatedIfAbsent(File dir, String from, String to) {
        File src = new File(dir, from);
        File dst = new File(dir, to);
        if (src.exists() && !dst.exists()) src.renameTo(dst);
    }

    private int addReferenceUnique(String clean, RomRef ref) {
        int dot = clean.lastIndexOf('.');
        String base = dot > 0 ? clean.substring(0, dot) : clean;
        String ext = dot > 0 ? clean.substring(dot) : "";
        for (int i = 2; i < 100; i++) {
            File alt = new File(romDir, base + " (" + i + ")" + ext);
            if (!alt.exists()) {
                if (ref.writeTo(alt)) { recordImport(alt, false); return 1; }
                return -1;
            }
            RomRef old = RomRef.read(alt);
            if (old != null && old.source.equals(ref.source)
                    && old.entry.equals(ref.entry)) {
                recordImport(alt, true);
                return 0;
            }
        }
        return -1;
    }

    private void pickRoms() {
        if (!gate("pick-roms", 900)) return;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.setType("*/*");
        pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(pick, REQ_ROM);
        } catch (android.content.ActivityNotFoundException e) {
            // Fire OS Lite puede no traer selector SAF: explorador interno
            // navegable con D-pad sobre el almacenamiento compartido.
            showInternalRomBrowser(Environment.getExternalStorageDirectory());
        }
    }


    private void showInternalRomBrowser(File dir) {
        File base = dir != null && dir.isDirectory() ? dir
                : Environment.getExternalStorageDirectory();
        File[] all = base.listFiles();
        java.util.List<File> entries = new ArrayList<>();
        if (base.getParentFile() != null) entries.add(base.getParentFile());
        if (all != null) {
            Arrays.sort(all, (a, b) -> a.isDirectory() != b.isDirectory()
                    ? (a.isDirectory() ? -1 : 1)
                    : a.getName().compareToIgnoreCase(b.getName()));
            for (File f : all) {
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (f.isDirectory() || n.endsWith(".gba") || n.endsWith(".gb")
                        || n.endsWith(".gbc") || n.endsWith(".sgb")
                        || n.endsWith(".zip") || n.endsWith(".7z")
                        || n.endsWith(".rar")) entries.add(f);
            }
        }
        String[] labels = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            File f = entries.get(i);
            labels[i] = i == 0 && base.getParentFile() != null
                    && f.equals(base.getParentFile()) ? "⬆ .."
                    : (f.isDirectory() ? "📁 " : "🎮 ") + f.getName();
        }
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("Agregar ROMs · " + base.getAbsolutePath())
                .setItems(labels, (dialog, which) -> {
                    File chosen = entries.get(which);
                    if (chosen.isDirectory()) showInternalRomBrowser(chosen);
                    else {
                        Intent data = new Intent();
                        data.setData(Uri.fromFile(chosen));
                        onActivityResult(REQ_ROM, RESULT_OK, data);
                    }
                })
                .setNegativeButton("Cancelar", null).create();
        styleOrangeDialog(d).show();
        if (d.getListView() != null) d.getListView().requestFocus();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_ROM) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++)
                    uris.add(data.getClipData().getItemAt(i).getUri());
            } else if (data.getData() != null) uris.add(data.getData());
            new Thread(() -> {
                importNewNames.clear();
                importExistingNames.clear();
                recordingImport = true;
                int ok = 0, bad = 0;
                lastConverted = 0;
                lastFreedBytes = 0;
                for (Uri uri : uris) {
                    takePersistable(uri);
                    String name = queryName(uri);
                    String low = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
                    if (low.endsWith(".zip") || low.endsWith(".7z") || low.endsWith(".rar")) {
                        int extracted = extractArchiveRoms(uri, low, true);
                        if (extracted > 0) ok += extracted; else bad++;
                        continue;
                    }
                    if (!(low.endsWith(".gba") || low.endsWith(".gb") || low.endsWith(".gbc") || low.endsWith(".sgb"))) {
                        bad++; continue;
                    }
                    long size = querySize(uri);
                    File dst = new File(romDir, new File(name).getName());
                    long crc = dst.exists() && !RomRef.isRef(dst)
                            && size > 0 && dst.length() == size ? crc32Uri(uri) : -1;
                    int added = addReference(name, "raw", uri, "", size, crc, true);
                    if (added >= 0) ok++;
                    else if (!dst.exists() && copyUri(uri, dst)) {
                        // Solo si Android no deja referencia persistente.
                        ok++; recordImport(dst, false);
                    } else bad++;
                }
                recordingImport = false;
                int fbad = bad;
                runOnUiThread(() -> showImportedRoms(fbad));
            }).start();
        } else if (req == REQ_RELINK && data.getData() != null
                && relinkTarget != null) {
            Uri uri = data.getData();
            File target = relinkTarget;
            relinkTarget = null;
            takePersistable(uri);
            new Thread(() -> {
                RomRef old = RomRef.read(target);
                boolean ok = false;
                if (old != null) {
                    long size = "raw".equals(old.kind) ? querySize(uri) : old.size;
                    if (size <= 0) size = old.size;
                    ok = new RomRef(old.kind, uri.toString(), old.entry,
                            size, old.crc).writeTo(target)
                            && RomLoader.probe(this, target);
                }
                boolean done = ok;
                postUi(() -> {
                    if (done) playNow(target);
                    else Toast.makeText(this,
                            "Ese archivo tampoco se pudo leer; elige la ROM/ZIP original",
                            Toast.LENGTH_LONG).show();
                });
            }).start();
        } else if (req == REQ_FOLDER && data.getData() != null) {
            Uri tree = data.getData();
            boolean persisted = false;
            try {
                getContentResolver().takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
                persisted = true;
            } catch (Exception ignored) {}
            saveFolder(tree);
            if (!persisted) Toast.makeText(this,
                    "⚠ Android no guardó el permiso permanente de esa carpeta; "
                            + "se escanea ahora, pero puede pedirla otra vez",
                    Toast.LENGTH_LONG).show();
            Toast.makeText(this, "Buscando ROMs en la carpeta…", Toast.LENGTH_SHORT).show();
            if (!scanning.compareAndSet(false, true)) return;
            new Thread(() -> {
                int[] counts;
                try { counts = scanFolder(tree); } finally { scanning.set(false); }
                postUi(() -> {
                    if (counts[0] > 0) {
                        prefs.set("biblioteca", 0);
                        prefs.set("sistemaSel", "");
                        prefs.set("coleccionSel", "");
                        prefs.set("etiquetaSel", "");
                        searchQuery = "";
                    }
                    refresh(); buildUi();
                    String msg = counts[0] + " ROM(s) importadas de la carpeta · "
                            + counts[1] + " ya existían/ignoradas · " + totalRoms + " en total";
                    if (!lastScanError.isEmpty()) msg += "\n⚠ " + lastScanError;
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                });
            }).start();
        } else if (req == REQ_BACKUP_OUT && data.getData() != null) {
            Uri uri = data.getData();
            new Thread(() -> {
                boolean ok = exportBackup(uri);
                runOnUiThread(() -> Toast.makeText(this, ok ? "Respaldo exportado" : "No se pudo exportar", Toast.LENGTH_LONG).show());
            }).start();
        } else if (req == REQ_BACKUP_IN && data.getData() != null) {
            Uri uri = data.getData();
            new AlertDialog.Builder(this)
                    .setTitle("Importar respaldo")
                    .setMessage("Las partidas, estados y carátulas del respaldo reemplazarán "
                            + "las que tengan el mismo nombre en Orange GBA. "
                            + "Tus ROMs no se tocan. ¿Continuar?")
                    .setPositiveButton("Importar", (d, w) -> new Thread(() -> {
                        boolean ok = importBackup(uri);
                        postUi(() -> { refresh(); Toast.makeText(this, ok
                                ? "Respaldo importado"
                                : "Respaldo no válido: no se encontró partidas/estados/carátulas",
                                Toast.LENGTH_LONG).show(); });
                    }).start())
                    .setNegativeButton("Cancelar", null)
                    .show();
        } else if (req == REQ_SAV_OUT && data.getData() != null && savTarget != null) {
            Uri uri = data.getData();
            File rom = savTarget;
            new Thread(() -> {
                boolean ok = false;
                File sav = new File(new File(getFilesDir(), "saves"), rom.getName() + ".sav");
                try (InputStream in = new FileInputStream(sav);
                     java.io.OutputStream out = getContentResolver().openOutputStream(uri)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    ok = true;
                } catch (Exception ignored) {}
                boolean done = ok;
                runOnUiThread(() -> Toast.makeText(this, done
                        ? "Partida .sav exportada (puedes guardarla en SD/carpeta)"
                        : "No se pudo exportar la partida", Toast.LENGTH_LONG).show());
            }).start();
        } else if (req == REQ_SAV_IN && data.getData() != null && savTarget != null) {
            Uri uri = data.getData();
            File rom = savTarget;
            new Thread(() -> {
                boolean ok = false;
                File saveDir = new File(getFilesDir(), "saves"); saveDir.mkdirs();
                File sav = new File(saveDir, rom.getName() + ".sav");
                try {
                    if (sav.exists()) {
                        File bak = new File(saveDir, rom.getName() + ".sav.bak");
                        try (InputStream in = new FileInputStream(sav);
                             FileOutputStream out = new FileOutputStream(bak)) {
                            byte[] buf = new byte[65536]; int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        }
                    }
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        ok = in != null && writeStreamAtomic(in, sav, 4L * 1024 * 1024);
                    }
                } catch (Exception ignored) {}
                boolean done = ok;
                runOnUiThread(() -> Toast.makeText(this, done
                        ? "Partida .sav importada (anterior en .bak)"
                        : "No se pudo importar: .sav no válido o demasiado grande",
                        Toast.LENGTH_LONG).show());
            }).start();
        } else if (req == REQ_COVER && data.getData() != null && coverTarget != null) {
            Uri uri = data.getData();
            File target = coverTarget;
            new Thread(() -> {
                // Decodificar ya reducida: una foto grande no debe agotar memoria.
                Bitmap bmp = decodeScaledUri(uri, 400, 500);
                boolean ok = bmp != null;
                if (ok) { writeCoverPng(target, bmp); bmp.recycle(); }
                runOnUiThread(() -> {
                    refresh();
                    Toast.makeText(this, ok ? "Carátula actualizada"
                            : "No se pudo usar esa imagen", Toast.LENGTH_SHORT).show();
                });
            }).start();
        } else if (req == REQ_BIOS && data.getData() != null) {
            Uri uri = data.getData();
            String targetName = biosTargetName;
            int targetSize = biosTargetSize;
            new Thread(() -> {
                boolean ok = false;
                String error = "";
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new Exception("sin acceso");
                    java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
                    byte[] chunk = new byte[8192];
                    int n;
                    while ((n = in.read(chunk)) > 0) {
                        buf.write(chunk, 0, n);
                        if (buf.size() > 65536) throw new Exception("demasiado grande");
                    }
                    byte[] bytes = buf.toByteArray();
                    if (bytes.length != targetSize)
                        throw new Exception("tamaño " + bytes.length
                                + " ≠ " + targetSize + " esperado");
                    File dst = biosFile(targetName);
                    File tmp = new File(dst.getAbsolutePath() + ".tmp");
                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        out.write(bytes);
                        out.getFD().sync();
                    }
                    if (!tmp.renameTo(dst)) {
                        try (FileOutputStream out = new FileOutputStream(dst)) {
                            out.write(bytes);
                        }
                        tmp.delete();
                    }
                    prefs.set("biosPropio", true);
                    ok = true;
                } catch (Exception e) {
                    error = e.getMessage() == null ? "" : e.getMessage();
                }
                boolean done = ok;
                String msg = error;
                postUi(() -> Toast.makeText(this, done
                                ? "BIOS propio importado y activado: " + targetName
                                : "BIOS no importado: " + msg,
                        Toast.LENGTH_LONG).show());
            }).start();
        }
    }

    private final java.util.Map<String, Uri> pendingCovers = new java.util.HashMap<>();

    /** Destino único: mismo nombre y tamaño = ya existe (null); otro tamaño = copia (2). */
    private File uniqueDst(String name, long size) {
        String clean = new File(name).getName();
        File dst = new File(romDir, clean);
        if (!dst.exists()) return dst;
        if (size > 0 && dst.length() == size) return null;
        int dot = clean.lastIndexOf('.');
        String base = dot > 0 ? clean.substring(0, dot) : clean;
        String ext = dot > 0 ? clean.substring(dot) : "";
        for (int i = 2; i < 100; i++) {
            File alt = new File(romDir, base + " (" + i + ")" + ext);
            if (!alt.exists()) return alt;
            if (size > 0 && alt.length() == size) return null;
        }
        return null;
    }

    private int[] scanFolder(Uri tree) {
        int[] counts = {0, 0};
        pendingCovers.clear();
        boolean granted = false;
        for (android.content.UriPermission perm
                : getContentResolver().getPersistedUriPermissions())
            if (perm.getUri().equals(tree) && perm.isReadPermission()) granted = true;
        if (!granted) lastScanError = "Permiso perdido de una carpeta guardada: "
                + "vuelve a agregarla con «Agregar carpeta de ROMs».";
        try {
            String rootId = DocumentsContract.getTreeDocumentId(tree);
            scanFolderRec(tree, rootId, counts, 0);
        } catch (Exception e) {
            lastScanError = "No se pudo leer una carpeta guardada (" + e.getClass().getSimpleName()
                    + "): vuelve a agregarla.";
        }
        applyPendingCovers();
        return counts;
    }

    private void applyPendingCovers() {
        File[] files = romDir.listFiles();
        if (files != null) for (File rom : files) {
            Uri img = pendingCovers.get(RomPresentation.displayName(rom).toLowerCase(java.util.Locale.ROOT));
            if (img != null && !coverFile(rom).exists()) {
                Bitmap bmp = decodeScaledUri(img, 400, 500);
                if (bmp != null) { writeCoverPng(rom, bmp); bmp.recycle(); }
            }
        }
        pendingCovers.clear();
    }

    private void scanFolderRec(Uri tree, String docId, int[] counts, int depth) {
        if (depth > 10 || counts[0] + counts[1] > 3000) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        try (Cursor c = getContentResolver().query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE}, null, null, null)) {
            if (c == null) {
                lastScanError = "Una carpeta no devolvió archivos (permiso o SD retirada).";
                return;
            }
            while (c.moveToNext()) {
                if (counts[0] + counts[1] > 3000) return;
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                long size = c.isNull(3) ? -1 : c.getLong(3);
                if (name == null) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    scanFolderRec(tree, id, counts, depth + 1);
                    continue;
                }
                String low = name.toLowerCase(java.util.Locale.ROOT);
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                if (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".webp")) {
                    pendingCovers.put(name.substring(0, name.lastIndexOf('.')).toLowerCase(java.util.Locale.ROOT), doc);
                    continue;
                }
                if (low.endsWith(".zip") || low.endsWith(".7z") || low.endsWith(".rar")) {
                    int n = extractArchiveRoms(doc, low, false);
                    if (n > 0) counts[0] += n; else counts[1]++;
                } else if (isRomName(low)) {
                    // Referencia a la carpeta original: no copiar la ROM.
                    File dst = new File(romDir, new File(name).getName());
                    long crc = dst.exists() && !RomRef.isRef(dst)
                            && size > 0 && dst.length() == size ? crc32Uri(doc) : -1;
                    int added = addReference(name, "raw", doc, "", size, crc, false);
                    if (added > 0) counts[0]++; else counts[1]++;
                }
            }
        } catch (Exception e) {
            lastScanError = "Error leyendo una carpeta (" + e.getClass().getSimpleName() + ").";
        }
    }

    /**
     * Escaneo del sistema: memoria interna y SD completas (con «Acceso a
     * todos los archivos»). Encuentra ROMs en cualquier carpeta, no solo la
     * última agregada; referencia los originales sin copiarlos ni tocarlos.
     */
    private int[] scanStorageRoots() {
        int[] counts = {0, 0};
        pendingCovers.clear();
        java.util.LinkedHashSet<String> roots = new java.util.LinkedHashSet<>();
        try {
            File ext = Environment.getExternalStorageDirectory();
            if (ext != null) roots.add(ext.getCanonicalPath());
        } catch (Exception ignored) {}
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                android.os.storage.StorageManager sm = (android.os.storage.StorageManager)
                        getSystemService(STORAGE_SERVICE);
                if (sm != null) for (android.os.storage.StorageVolume vol
                        : sm.getStorageVolumes()) {
                    File dir = vol.getDirectory();
                    if (dir != null) roots.add(dir.getCanonicalPath());
                }
            } catch (Exception ignored) {}
        }
        try {
            for (File f : getExternalFilesDirs(null)) {
                if (f == null) continue;
                String path = f.getCanonicalPath();
                int idx = path.indexOf("/Android/data/");
                if (idx > 0) roots.add(path.substring(0, idx));
            }
        } catch (Exception ignored) {}
        if (roots.isEmpty()) {
            lastScanError = "No se encontró memoria interna ni SD para escanear.";
            return counts;
        }
        int[] examined = {0};
        int[] unreadable = {0};
        for (String root : roots) scanDirRec(new File(root), counts, 0, examined, unreadable);
        applyPendingCovers();
        if (unreadable[0] > 0 && lastScanError.isEmpty())
            lastScanError = unreadable[0] + " carpeta(s) no se pudieron leer "
                    + "(protegidas por Android); el resto sí se escaneó.";
        return counts;
    }

    private void scanDirRec(File dir, int[] counts, int depth, int[] examined, int[] unreadable) {
        if (depth > 9 || examined[0] > 80000 || counts[0] > 3000) return;
        File[] files;
        try { files = dir.listFiles(); } catch (Exception e) { files = null; }
        if (files == null) { unreadable[0]++; return; }
        for (File f : files) {
            if (examined[0]++ > 80000 || counts[0] > 3000) return;
            String name = f.getName();
            if (f.isDirectory()) {
                String low = name.toLowerCase(java.util.Locale.ROOT);
                String path = f.getAbsolutePath().replace('\\', '/').toLowerCase(java.util.Locale.ROOT);
                if (low.equals(".trash") || low.equals("system volume information")
                        || low.equals("node_modules") || low.equals(".git")
                        || path.endsWith("/android/data") || path.endsWith("/android/obb")
                        || path.contains("/android/data/") || path.contains("/android/obb/"))
                    continue;
                scanDirRec(f, counts, depth + 1, examined, unreadable);
                continue;
            }
            String low = name.toLowerCase(java.util.Locale.ROOT);
            if (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg")
                    || low.endsWith(".webp")) {
                pendingCovers.put(name.substring(0, name.lastIndexOf('.'))
                        .toLowerCase(java.util.Locale.ROOT), Uri.fromFile(f));
                continue;
            }
            if (low.endsWith(".zip") || low.endsWith(".7z") || low.endsWith(".rar")) {
                // Solo archivos que parezcan contener juegos por tamaño razonable;
                // extractArchiveRoms ignora los que no traen ROMs.
                if (f.length() > 256L * 1024 * 1024) { counts[1]++; continue; }
                int n = extractArchiveRoms(Uri.fromFile(f), low, false);
                if (n > 0) counts[0] += n; else counts[1]++;
            } else if (isRomName(low)) {
                if (f.length() == 0 || f.length() > 64L * 1024 * 1024) { counts[1]++; continue; }
                // v1.43: no crear referencias que Android no deja abrir
                // (descargas de otra app visibles pero ilegibles).
                boolean readable;
                try (java.io.InputStream in = new java.io.FileInputStream(f)) {
                    readable = in.read() >= 0;
                } catch (Exception e) { readable = false; }
                if (!readable) {
                    counts[1]++;
                    if (lastScanError.isEmpty()) lastScanError =
                            "Alguna ROM se ve pero Android no deja abrirla "
                            + "(descarga de otra app): concéde «Acceso a "
                            + "todos los archivos» o agrégala con el selector.";
                    continue;
                }
                // Referencia al archivo del teléfono/SD: no duplicar.
                File dst = new File(romDir, name);
                long crc = dst.exists() && !RomRef.isRef(dst)
                        && dst.length() == f.length() ? crc32File(f) : -1;
                int added = addReference(name, "raw", Uri.fromFile(f), "",
                        f.length(), crc, false);
                if (added > 0) counts[0]++; else counts[1]++;
            }
        }
    }

    private boolean isRomName(String low) {
        return low.endsWith(".gba") || low.endsWith(".gb")
                || low.endsWith(".gbc") || low.endsWith(".sgb");
    }

    private boolean isCoverName(String low) {
        return low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg");
    }

    private void applyArchiveCover(String name, byte[] imgBytes) {
        String base = name.substring(0, name.lastIndexOf('.'));
        for (String ext : new String[]{".gba", ".gb", ".gbc", ".sgb"}) {
            File romGuess = new File(romDir, base + ext);
            if (romGuess.exists() && !coverFile(romGuess).exists()) {
                Bitmap bmp = decodeScaledBytes(imgBytes, 400, 500);
                if (bmp != null) { writeCoverPng(romGuess, bmp); bmp.recycle(); }
                break;
            }
        }
    }

    /**
     * Referencia ROMs desde ZIP, 7z o RAR sin descomprimirlas a la biblioteca.
     * ZIP se indexa por su directorio central (instantáneo); 7z/RAR usan un
     * temporal del contenedor solo para listar y se borra al terminar.
     */
    private int extractArchiveRoms(Uri uri, String lowName, boolean overwriteExisting) {
        if (lowName.endsWith(".zip")) return referenceZipRoms(uri, overwriteExisting);
        String kind = lowName.endsWith(".7z") ? "7z" : "rar";
        File tmp = null;
        int count = 0;
        try {
            tmp = File.createTempFile("orange-archive", "." + kind, getCacheDir());
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null || !writeStreamAtomic(in, tmp, 256L * 1024 * 1024)) return 0;
            }
            if ("7z".equals(kind)) {
                try (org.apache.commons.compress.archivers.sevenz.SevenZFile seven =
                             new org.apache.commons.compress.archivers.sevenz.SevenZFile(tmp)) {
                    org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry entry;
                    while ((entry = seven.getNextEntry()) != null) {
                        if (entry.isDirectory()) continue;
                        String name = new File(entry.getName()).getName();
                        String low = name.toLowerCase(java.util.Locale.ROOT);
                        if (isCoverName(low)) {
                            if (entry.getSize() > 8L * 1024 * 1024) continue;
                            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                            byte[] buf = new byte[65536]; int n;
                            InputStream in = seven.getInputStream(entry);
                            while ((n = in.read(buf)) > 0 && bos.size() < 8 * 1024 * 1024)
                                bos.write(buf, 0, n);
                            applyArchiveCover(name, bos.toByteArray());
                            continue;
                        }
                        if (!isRomName(low) || entry.getSize() > RomRef.MAX_ROM_BYTES) continue;
                        long crc = -1;
                        File dst = new File(romDir, name);
                        if (dst.exists() && !RomRef.isRef(dst)
                                && dst.length() == entry.getSize()) {
                            // Solo para verificar conversión: CRC en memoria.
                            java.util.zip.CRC32 c = new java.util.zip.CRC32();
                            byte[] buf = new byte[65536]; int n;
                            InputStream in = seven.getInputStream(entry);
                            while ((n = in.read(buf)) > 0) c.update(buf, 0, n);
                            crc = c.getValue();
                        }
                        if (addReference(name, kind, uri, entry.getName(),
                                entry.getSize(), crc, overwriteExisting) > 0) count++;
                    }
                }
            } else {
                try (com.github.junrar.Archive rar = new com.github.junrar.Archive(tmp)) {
                    for (com.github.junrar.rarfile.FileHeader header : rar.getFileHeaders()) {
                        if (header.isDirectory() || header.isEncrypted()) continue;
                        String name = new File(header.getFileName()).getName();
                        String low = name.toLowerCase(java.util.Locale.ROOT);
                        if (isCoverName(low)) {
                            if (header.getFullUnpackSize() > 8L * 1024 * 1024) continue;
                            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                            rar.extractFile(header, bos);
                            applyArchiveCover(name, bos.toByteArray());
                            continue;
                        }
                        if (!isRomName(low)
                                || header.getFullUnpackSize() > RomRef.MAX_ROM_BYTES) continue;
                        long crc = -1;
                        File dst = new File(romDir, name);
                        if (dst.exists() && !RomRef.isRef(dst)
                                && dst.length() == header.getFullUnpackSize()) {
                            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                            rar.extractFile(header, bos);
                            java.util.zip.CRC32 c = new java.util.zip.CRC32();
                            c.update(bos.toByteArray());
                            crc = c.getValue();
                        }
                        if (addReference(name, kind, uri, header.getFileName(),
                                header.getFullUnpackSize(), crc, overwriteExisting) > 0) count++;
                    }
                }
            }
        } catch (Exception ignored) {
            // Archivo con contraseña, dañado o formato no soportado: se cuenta como ignorado.
        } finally {
            if (tmp != null) tmp.delete();
        }
        return count;
    }

    private int referenceZipRoms(Uri uri, boolean overwriteExisting) {
        // Ruta rápida: directorio central, sin descomprimir ningún juego.
        try {
            java.util.List<ZipIndex.Entry> entries = null;
            if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
                try (java.io.RandomAccessFile raf =
                             new java.io.RandomAccessFile(new File(uri.getPath()), "r")) {
                    entries = ZipIndex.read(raf.getChannel());
                }
            } else {
                android.os.ParcelFileDescriptor pfd =
                        getContentResolver().openFileDescriptor(uri, "r");
                if (pfd != null) {
                    try (android.os.ParcelFileDescriptor closeMe = pfd;
                         java.io.FileInputStream in =
                                 new java.io.FileInputStream(pfd.getFileDescriptor())) {
                        entries = ZipIndex.read(in.getChannel());
                    }
                }
            }
            if (entries != null) {
                int count = 0;
                boolean wantCover = false;
                for (ZipIndex.Entry entry : entries) {
                    String name = new File(entry.name).getName();
                    String low = name.toLowerCase(java.util.Locale.ROOT);
                    if (isCoverName(low)) { wantCover = true; continue; }
                    if (!isRomName(low) || entry.size <= 0
                            || entry.size > RomRef.MAX_ROM_BYTES) continue;
                    if (addReference(name, "zip", uri, entry.name,
                            entry.size, entry.crc, overwriteExisting) > 0) count++;
                }
                if (wantCover) extractZipCoversOnly(uri);
                return count;
            }
        } catch (Exception ignored) {
            // ZIP64/dañado/sin seek: respaldo por flujo, descartando bytes.
        }
        int count = 0;
        try (InputStream raw = getContentResolver().openInputStream(uri);
             ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry;
            byte[] buf = new byte[65536];
            while ((entry = zip.getNextEntry()) != null) {
                String name = new File(entry.getName()).getName();
                String low = name.toLowerCase(java.util.Locale.ROOT);
                if (!entry.isDirectory() && isCoverName(low)) {
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    int n;
                    while ((n = zip.read(buf)) > 0 && bos.size() < 8 * 1024 * 1024)
                        bos.write(buf, 0, n);
                    applyArchiveCover(name, bos.toByteArray());
                    continue;
                }
                if (entry.isDirectory() || !isRomName(low)) continue;
                java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                long total = 0;
                int n;
                while ((n = zip.read(buf)) > 0) {
                    total += n;
                    if (total > RomRef.MAX_ROM_BYTES) break;
                    crc.update(buf, 0, n);
                }
                if (total <= 0 || total > RomRef.MAX_ROM_BYTES) continue;
                if (addReference(name, "zip", uri, entry.getName(),
                        total, crc.getValue(), overwriteExisting) > 0) count++;
            }
        } catch (Exception ignored) {}
        return count;
    }

    /** Portadas dentro del ZIP: solo imágenes pequeñas, nunca las ROMs. */
    private void extractZipCoversOnly(Uri uri) {
        try (InputStream raw = getContentResolver().openInputStream(uri);
             ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry;
            byte[] buf = new byte[65536];
            while ((entry = zip.getNextEntry()) != null) {
                String name = new File(entry.getName()).getName();
                String low = name.toLowerCase(java.util.Locale.ROOT);
                if (entry.isDirectory() || !isCoverName(low)) continue;
                String base = name.substring(0, name.lastIndexOf('.'));
                boolean needed = false;
                for (String ext : new String[]{".gba", ".gb", ".gbc", ".sgb"}) {
                    File romGuess = new File(romDir, base + ext);
                    if (romGuess.exists() && !coverFile(romGuess).exists()) {
                        needed = true;
                        break;
                    }
                }
                if (!needed) continue;
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                int n;
                while ((n = zip.read(buf)) > 0 && bos.size() < 8 * 1024 * 1024)
                    bos.write(buf, 0, n);
                applyArchiveCover(name, bos.toByteArray());
            }
        } catch (Exception ignored) {}
    }

    private void addDirToZip(ZipOutputStream zip, File dir, String prefix) throws Exception {
        File[] files = dir.listFiles();
        if (files == null) return;
        byte[] buf = new byte[65536];
        for (File f : files) {
            if (f.isDirectory()) { addDirToZip(zip, f, prefix + f.getName() + "/"); continue; }
            String fn = f.getName();
            if (fn.endsWith(".tmp") || fn.endsWith(".bak") || fn.endsWith(".restore-tmp")
                    || fn.endsWith(".restore-bak")) continue;
            zip.putNextEntry(new ZipEntry(prefix + f.getName()));
            try (FileInputStream in = new FileInputStream(f)) {
                int n; while ((n = in.read(buf)) > 0) zip.write(buf, 0, n);
            }
            zip.closeEntry();
        }
    }

    private boolean exportBackup(Uri uri) {
        try (ZipOutputStream zip = new ZipOutputStream(getContentResolver().openOutputStream(uri))) {
            addDirToZip(zip, new File(getFilesDir(), "saves"), "saves/");
            addDirToZip(zip, new File(getFilesDir(), "states"), "states/");
            addDirToZip(zip, coverDir, "covers/");
            addDirToZip(zip, new File(getFilesDir(), "notes"), "notes/");
            addDirToZip(zip, new File(getFilesDir(), "lua"), "lua/");
            return true;
        } catch (Exception e) { return false; }
    }

    private boolean importBackup(Uri uri) {
        int count = 0, failed = 0;
        try (ZipInputStream zip = new ZipInputStream(getContentResolver().openInputStream(uri))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/');
                if (entry.isDirectory() || !(name.startsWith("saves/") || name.startsWith("states/")
                        || name.startsWith("covers/") || name.startsWith("notes/") || name.startsWith("lua/"))) continue;
                String base = new File(name).getName();
                if (base.isEmpty()) { failed++; continue; }
                File dir = new File(getFilesDir(), name.substring(0, name.indexOf('/')));
                dir.mkdirs();
                // Atómico por archivo; y si una entrada falla o el ZIP se corta,
                // no se anuncia éxito con una restauración a medias.
                if (writeStreamAtomic(zip, new File(dir, base), 64L * 1024 * 1024)) count++;
                else failed++;
            }
        } catch (Exception e) { failed++; }
        return count > 0 && failed == 0;
    }

    private String queryName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        return uri.getLastPathSegment();
    }

    /**
     * Copia un flujo a destino vía temporal: si falla o excede el límite, no
     * queda un archivo parcial que parezca una ROM/partida válida.
     */
    private static boolean writeStreamAtomic(InputStream in, File dst, long maxBytes) {
        File tmp = new File(dst.getAbsolutePath() + ".tmp");
        try {
            if (dst.getParentFile() != null) dst.getParentFile().mkdirs();
            long total = 0;
            byte[] buf = new byte[65536];
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) { tmp.delete(); return false; }
                    out.write(buf, 0, n);
                }
                out.getFD().sync();
            }
            if (total == 0) { tmp.delete(); return false; }
            if (tmp.renameTo(dst)) return true;
            // Algunos sistemas no renombran sobre un destino existente: apartar
            // el viejo y restaurar si el nuevo no entra (copiar encima lo
            // destruía si la copia fallaba a mitad).
            File bak = new File(dst.getAbsolutePath() + ".bak");
            bak.delete();
            boolean movedOld = !dst.exists() || dst.renameTo(bak);
            if (movedOld && tmp.renameTo(dst)) { bak.delete(); return true; }
            if (movedOld && bak.exists() && !dst.exists()) bak.renameTo(dst);
            tmp.delete();
            return false;
        } catch (Exception e) {
            tmp.delete();
            return false;
        }
    }

    /** Decodifica bytes ya reducidos: una imagen enorme en el ZIP no agota memoria. */
    private static Bitmap decodeScaledBytes(byte[] data, int w, int h) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= w
                && bounds.outHeight / (sample * 2) >= h) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    }

    private boolean copyUri(Uri uri, File dst) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            return in != null && writeStreamAtomic(in, dst, 64L * 1024 * 1024);
        } catch (Exception e) { return false; }
    }

    private Bitmap decodeScaledUri(Uri uri, int w, int h) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= w
                    && bounds.outHeight / (sample * 2) >= h) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                return BitmapFactory.decodeStream(in, null, opts);
            }
        } catch (Exception e) { return null; }
    }

    private void writeCoverPng(File rom, Bitmap bmp) {
        Bitmap scaled = Bitmap.createScaledBitmap(bmp, 400, 500, true);
        File tmp = new File(coverFile(rom).getAbsolutePath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            if (!scaled.compress(Bitmap.CompressFormat.PNG, 100, out))
                throw new java.io.IOException("compress");
            out.getFD().sync();
        } catch (Exception e) {
            tmp.delete();
            if (scaled != bmp) scaled.recycle();
            return;
        }
        if (!tmp.renameTo(coverFile(rom))) {
            // Apartar la carátula anterior y restaurarla si la nueva no entra.
            File dst = coverFile(rom);
            File bak = new File(dst.getAbsolutePath() + ".bak");
            bak.delete();
            boolean movedOld = !dst.exists() || dst.renameTo(bak);
            if (movedOld && tmp.renameTo(dst)) bak.delete();
            else {
                if (movedOld && bak.exists() && !dst.exists()) bak.renameTo(dst);
                tmp.delete();
            }
        }
        File cf = coverFile(rom);
        if (cf.exists()) coverMetaCache.put(rom.getName(),
                cf.lastModified() + ":" + cf.length());
        if (scaled != bmp) scaled.recycle();
    }

    private interface Chooser { void onChoose(int i); }

    /** Diálogo con tema propio Orange (fondo del tema, acento, texto blanco):
     *  nada de aspecto de Ajustes de Android. */
    private AlertDialog styleOrangeDialog(AlertDialog dialog) {
        dialog.setOnShowListener(d -> {
            if (dialog.getWindow() != null) {
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(fondo()); bg.setCornerRadius(dp(20));
                bg.setStroke(dp(1), acento());
                dialog.getWindow().setBackgroundDrawable(bg);
            }
            int titleId = getResources().getIdentifier("alertTitle", "id", "android");
            View titleView = titleId != 0 ? dialog.findViewById(titleId) : null;
            if (titleView instanceof TextView) {
                ((TextView) titleView).setTextColor(Color.WHITE);
                ((TextView) titleView).setMaxLines(2);
                ((TextView) titleView).setLineSpacing(0, 1.05f);
            }
            View msg = dialog.findViewById(android.R.id.message);
            if (msg instanceof TextView) {
                ((TextView) msg).setTextColor(0xFFEEEEEE);
                ((TextView) msg).setTextSize(15);
                ((TextView) msg).setLineSpacing(0, 1.12f);
            }
            for (int which : new int[]{AlertDialog.BUTTON_POSITIVE,
                    AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
                Button b = dialog.getButton(which);
                if (b != null) {
                    b.setTextColor(acento()); b.setTextSize(15);
                    b.setMinHeight(dp(48)); b.setAllCaps(false);
                    b.setMaxLines(2);
                }
            }
        });
        return dialog;
    }

    private void choose(String title, String[] opts, int current, Chooser cb) {
        // Lista propia: botones grandes (52 dp), texto completo en 2 líneas
        // y marca en la opción actual, con el tema elegido.
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(16));
        scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title).setView(scroll)
                .setNegativeButton("Cancelar", null).create();
        for (int i = 0; i < opts.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setText((i == current ? "● " : "○ ") + opts[i]);
            b.setAllCaps(false);
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            b.setTextColor(Color.WHITE); b.setTextSize(15);
            b.setMaxLines(2); b.setLineSpacing(0, 1.05f);
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            b.setMinHeight(dp(52));
            b.setPadding(dp(14), dp(8), dp(14), dp(8));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(i == current ? 0x33FFFFFF : 0x1AFFFFFF);
            bg.setCornerRadius(dp(14));
            bg.setStroke(dp(1), i == current ? acento() : 0x44FFFFFF);
            b.setBackground(bg);
            b.setOnClickListener(v -> { cb.onChoose(idx); dialog.dismiss(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(4); lp.bottomMargin = dp(4);
            box.addView(b, lp);
        }
        styleOrangeDialog(dialog).show();
    }

    private void showSettings() {
        if (!gate("settings", 700)) return;
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(fondo());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(fondo());
        box.setPadding(dp(20), dp(10), dp(20), dp(10));
        scroll.addView(box);

        addSection(box, "📚 Biblioteca");
        addChoiceSetting(box, "🎨 Tema", Prefs.TEMAS, prefs.tema(),
                i -> { prefs.set("tema", i); buildUi(); });
        addChoiceSetting(box, "▦ Vista biblioteca", Prefs.VISTAS, prefs.vista(),
                i -> { prefs.set("vista", i); buildUi(); });
        addChoiceSetting(box, "⇅ Ordenar biblioteca", Prefs.ORDENES, prefs.orden(),
                i -> { prefs.set("orden", i); buildUi(); });
        addToggle(box, "🔎 Escaneo automático de carpeta al iniciar", prefs.escaneoAutomatico(),
                v -> prefs.set("escaneoAutomatico", v));
        addSettingButton(box, "🔎 Escanear teléfono y SD (todas las ROMs)",
                v -> requestSystemScan());
        addSettingButton(box, "📁 Agregar carpeta de ROMs (guardadas: "
                + savedFolders().size() + ")", v -> pickRomFolder());
        addSettingButton(box, "↻ Escanear carpetas guardadas y refrescar",
                v -> scanEverything(true));
        addToggle(box, "🌐 Carátulas online automáticas (libretro, apagado por defecto)",
                prefs.caratulasOnline(), v -> {
                    prefs.set("caratulasOnline", v);
                    Toast.makeText(this, v
                                    ? "Carátulas online activadas para juegos sin portada; "
                                    + "para reemplazar una generada usa ⋮ → Buscar carátula online"
                                    : "Carátulas online desactivadas",
                            Toast.LENGTH_LONG).show();
                });
        addSettingButton(box, "📊 Estadísticas: tiempo, racha y más jugados",
                v -> showStats());

        addSection(box, "🕹 Controles");
        addChoiceSetting(box, "🕹 Estilo de botones", Prefs.ESTILOS_BOTON, prefs.estiloBoton(),
                i -> prefs.set("estiloBoton", i));
        addChoiceSetting(box, "🌈 Color de botones", Prefs.COLORES_BOTON, prefs.colorBoton(),
                i -> prefs.set("colorBoton", i));
        addChoiceSetting(box, "⬢ Forma de botones", Prefs.FORMAS_BOTON, prefs.formaBoton(),
                i -> prefs.set("formaBoton", i));
        addChoiceSetting(box, "🕹 Palanca analógica (8 direcciones)", Prefs.PALANCA, prefs.palanca(),
                i -> prefs.set("palanca", i));
        addSlider(box, "Opacidad de botones", prefs.opacidad(), 20, 100,
                v -> prefs.set("opacidad", v));
        addSlider(box, "Tamaño de botones", prefs.tamanoBotones(), 60, 160,
                v -> prefs.set("tamano", v));
        addChoiceSetting(box, "🔘 Tamaño preferido (Chico/Mediano/Grande)",
                Prefs.TAMANOS_BOTONES, prefs.tamanoPreset(),
                i -> prefs.set("tamano", Prefs.TAMANO_BOTONES_VALOR[i]));
        addToggle(box, "Vibración al tocar", prefs.vibracion(), v -> prefs.set("vibracion", v));
        addToggle(box, "Perfil de controles por juego", prefs.perfilPorJuego(),
                v -> prefs.set("perfilPorJuego", v));
        addSettingButton(box, "↺ Restablecer posición de botones y mostrar ocultos", v -> {
            prefs.borrarPosiciones();
            Toast.makeText(this, "Posiciones restablecidas y botones visibles", Toast.LENGTH_SHORT).show();
        });

        addSection(box, "🔊 Audio y compatibilidad");
        addChoiceSetting(box, "🎧 Filtro de audio", Prefs.AUDIO_FILTRO_ETIQUETA, prefs.audioFiltro(),
                i -> prefs.set("audioFiltro", i));
        addChoiceSetting(box, "⚙ Optimización de bucles", Prefs.IDLE_ETIQUETA, prefs.idleOpt(),
                i -> prefs.set("idleOpt", i));
        addChoiceSetting(box, "🖼 Bordes Super Game Boy", new String[]{"Ocultos", "Mostrar"},
                prefs.bordesSgb() ? 1 : 0, i -> prefs.set("bordesSgb", i == 1));
        addChoiceSetting(box, "↕ Direcciones opuestas a la vez", new String[]{"Bloquear (como consola)", "Permitir (trucos y glitches)"},
                prefs.direccionesOpuestas() ? 1 : 0, i -> prefs.set("direccionesOpuestas", i == 1));
        addSection(box, "📺 Pantalla");
        addChoiceSetting(box, "📐 Pantalla del juego", Prefs.ESCALA_PANTALLA,
                prefs.escalaPantalla(), i -> prefs.set("escalaPantalla", i));
        addChoiceSetting(box, "🖥 Resolución de presentación", Prefs.RESOLUCIONES,
                prefs.resolucionPresentacion(), i -> prefs.set("resolucionPresentacion", i));
        TextView resolucionNota = new TextView(this);
        resolucionNota.setText("El juego se sigue dibujando en su resolución nativa "
                + "(GBA 240×160, GB/GBC 160×144). 480p/720p/1080p solo escalan esa imagen "
                + "ya dibujada con suavizado bilineal al mostrarla: se ve más suave, pero "
                + "no es render interno en HD ni agrega detalle. Original = píxel perfecto "
                + "sin suavizar (salvo que elijas el filtro Suave). 1080p usa más batería.");
        resolucionNota.setTextColor(0xFFBBBBBB);
        resolucionNota.setTextSize(13);
        resolucionNota.setLineSpacing(0, 1.12f);
        resolucionNota.setPadding(dp(4), dp(2), dp(4), dp(8));
        box.addView(resolucionNota);
        addChoiceSetting(box, "📺 Filtro de pantalla", Prefs.FILTROS, prefs.filtroPantalla(),
                i -> { prefs.set("filtroPantalla", i); prefs.set("filtro", i == 1); });
        addChoiceSetting(box, "🎨 Paleta Game Boy", Prefs.PALETAS_GB, prefs.paletaGb(),
                i -> prefs.set("paletaGb", i));
        addChoiceSetting(box, "🌈 Corrección de color", Prefs.CORRECCION_COLOR_ETIQUETA,
                prefs.correccionColor(), i -> prefs.set("correccionColor", i));
        addChoiceSetting(box, "🔄 Orientación", Prefs.ORIENTACIONES, prefs.orientacion(),
                i -> prefs.set("orientacion", i));
        addChoiceSetting(box, "🖼 Relleno de pantalla", Prefs.MARCOS, prefs.marco(),
                i -> prefs.set("marco", i));
        addChoiceSetting(box, "🎮 Carcasa horizontal", Prefs.CARCASAS_HORIZONTAL,
                prefs.carcasaHorizontal(), i -> prefs.set("carcasaHorizontal", i));

        addSection(box, "🎮 Juego");
        addToggle(box, "Sonido", prefs.sonido(), v -> prefs.set("sonido", v));
        addSettingButton(box, "⚡ Turbo configurable: botones y velocidad",
                v -> showTurboSettings());
        addToggle(box, "🧬 Usar mi BIOS propio importado (" + biosStatus() + ")",
                prefs.biosPropio(), v -> prefs.set("biosPropio", v));
        addToggle(box, "🧬 Saltar intro/logo del BIOS", prefs.biosSaltarIntro(),
                v -> prefs.set("biosSaltarIntro", v));
        addSettingButton(box, "🧬 Importar BIOS propio (GBA/GBC/SGB/GB, opcional)",
                v -> chooseBiosToImport());
        addSettingButton(box, "🗑 Quitar BIOS importados", v -> {
            int removed = 0;
            for (String name : new String[]{"gba_bios.bin", "gbc_bios.bin",
                    "sgb_bios.bin", "gb_bios.bin"})
                if (biosFile(name).delete()) removed++;
            prefs.set("biosPropio", false);
            Toast.makeText(this, removed > 0
                            ? "BIOS importados borrados; se usa el del núcleo"
                            : "No había BIOS importados",
                    Toast.LENGTH_LONG).show();
        });
        addToggle(box, "Botones macro A+B y L+R", prefs.macros(), v -> prefs.set("macros", v));
        addChoiceSetting(box, "⚡ Rendimiento", Prefs.RENDIMIENTO, prefs.rendimiento(),
                i -> prefs.set("rendimiento", i));
        addToggle(box, "💾 Guardado automático de estado (guarda al salir/cerrar y carga al abrir)",
                prefs.estadoAutomatico(), v -> prefs.set("estadoAutomatico", v));
        addChoiceSetting(box, "🎮 Consola para juegos GB/GBC", Prefs.MODELOS_GB, prefs.modeloGb(),
                i -> prefs.set("modeloGb", i));
        addChoiceSetting(box, "☀ Sensor solar Boktai", Prefs.SOLAR_ETIQUETA, prefs.solar(),
                i -> prefs.set("solar", i));
        addToggle(box, "🧭 Sensores inclinación/giroscopio/luz", prefs.sensores(),
                v -> prefs.set("sensores", v));
        addToggle(box, "📳 Vibración del cartucho (rumble)", prefs.rumble(),
                v -> prefs.set("rumble", v));

        addSection(box, "🧩 Tercera ronda");
        addSettingButton(box, "🧩 Duplicados, etiquetas, sync, skins y accesibilidad",
                v -> startActivity(new Intent(this, ExtrasActivity.class)));
        addSection(box, "💾 Respaldo");
        addSettingButton(box, "💾 Exportar respaldo (partidas/estados/carátulas)", v -> {
            Intent out = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            out.setType("application/zip");
            out.putExtra(Intent.EXTRA_TITLE, "orange-gba-respaldo.zip");
            startActivityForResult(out, REQ_BACKUP_OUT);
        });
        addSettingButton(box, "📂 Importar respaldo", v -> {
            Intent in = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            in.setType("application/zip");
            startActivityForResult(in, REQ_BACKUP_IN);
        });

        addSection(box, "📱 Compatibilidad");
        addSettingButton(box, "⬆ Buscar actualización Orange GBA",
                v -> checkForUpdate());
        addSettingButton(box, "📱 Este equipo: arquitectura, Android, RAM y controles",
                v -> showDeviceInfo());

        TextView about = new TextView(this);
        about.setText("\nOrange GBA " + appVersion() + " · Creado por Brandon Alberto Mendoza Morales (zakponeck)\n" +
                "Contacto: vargvikernes05@gmail.com\n" +
                "Núcleo de emulación mGBA de Jeffrey Pfau (endrift) y colaboradores, licencia MPL-2.0.\n" +
                "Código fuente del núcleo: github.com/libretro/mgba · Crédito completo a su creador.\n" +
                "Interfaz y puente propios. Sin juegos ni BIOS incluidos.");
        about.setTextColor(0xFFDDDDDD);
        about.setTextSize(14);
        about.setLineSpacing(0, 1.15f);
        box.addView(about);

        styleOrangeDialog(new AlertDialog.Builder(this)
                .setTitle("⚙ Ajustes y personalizar").setView(scroll)
                .setPositiveButton("Listo", null).create()).show();
    }

    /** Turbo para cualquier botón, con velocidad de alternancia. */
    private void showTurboSettings() {
        String[] labels = {"A", "B", "L", "R", "SELECT", "START",
                "▲ Arriba", "▼ Abajo", "◀ Izquierda", "▶ Derecha"};
        int[] ids = {8, 0, 10, 11, 2, 3, 4, 5, 6, 7}; // IDs libretro
        boolean[] checked = new boolean[labels.length];
        int mask = prefs.turboMascara();
        for (int i = 0; i < ids.length; i++) checked[i] = (mask & (1 << ids[i])) != 0;
        // Casillas propias con tema Orange (52 dp, texto en 2 líneas).
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(16));
        scroll.addView(box);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            android.widget.CheckBox check = new android.widget.CheckBox(this);
            check.setText(labels[i]); check.setChecked(checked[i]);
            check.setTextColor(Color.WHITE); check.setTextSize(15);
            check.setMaxLines(2); check.setLineSpacing(0, 1.05f);
            check.setMinHeight(dp(52));
            check.setButtonTintList(
                    android.content.res.ColorStateList.valueOf(acento()));
            check.setOnCheckedChangeListener((v, c) -> checked[idx] = c);
            box.addView(check);
        }
        styleOrangeDialog(new AlertDialog.Builder(this)
                .setTitle("⚡ Turbo: elige botones").setView(scroll)
                .setPositiveButton("Guardar", (d, w) -> {
                    int newMask = 0;
                    for (int i = 0; i < ids.length; i++)
                        if (checked[i]) newMask |= 1 << ids[i];
                    prefs.set("turboMascara", newMask);
                    prefs.set("turboA", (newMask & (1 << 8)) != 0);
                    prefs.set("turboB", (newMask & (1 << 0)) != 0);
                    String[] speeds = {"Rapidísimo · alterna cada frame",
                            "Rápido · pulso corto", "Medio · pulso de 2 frames",
                            "Suave · pulso de 3 frames"};
                    int[] periods = {2, 3, 4, 6};
                    int current = prefs.turboPeriodo();
                    int selected = current <= 2 ? 0 : current == 3 ? 1 : current == 4 ? 2 : 3;
                    choose("⚡ Velocidad del turbo", speeds, selected, ww -> {
                        prefs.set("turboPeriodo", periods[ww]);
                        Toast.makeText(this, "Turbo guardado", Toast.LENGTH_SHORT).show();
                    });
                })
                .setNegativeButton("Cancelar", null).create()).show();
    }

    /** Actualización manual: consulta el último Release de GitHub solo
     *  al tocar; abre la descarga oficial, no instala nada solo. */
    private void checkForUpdate() {
        Toast.makeText(this, "Buscando actualización de Orange GBA…",
                Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String latest = "", apk = null, error = null;
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                        new java.net.URL("https://api.github.com/repos/"
                                + "zakponeck/orange-gba/releases/latest")
                                .openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "OrangeGBA/" + appVersion());
                try {
                    if (c.getResponseCode() != 200)
                        throw new java.io.IOException("GitHub respondió "
                                + c.getResponseCode());
                    StringBuilder body = new StringBuilder();
                    try (InputStream in = c.getInputStream()) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            if (body.length() + n > 1024 * 1024)
                                throw new java.io.IOException(
                                        "respuesta demasiado grande");
                            body.append(new String(buf, 0, n, "UTF-8"));
                        }
                    }
                    org.json.JSONObject root =
                            new org.json.JSONObject(body.toString());
                    latest = root.optString("tag_name", "")
                            .replaceFirst("^v", "");
                    org.json.JSONArray assets = root.optJSONArray("assets");
                    if (assets != null)
                        for (int i = 0; i < assets.length(); i++) {
                            org.json.JSONObject a = assets.optJSONObject(i);
                            if (a == null) continue;
                            String name = a.optString("name", "");
                            if (name.startsWith("Orange-GBA-v")
                                    && name.endsWith(".apk"))
                                apk = a.optString("browser_download_url", null);
                        }
                    if (latest.isEmpty())
                        throw new java.io.IOException(
                                "GitHub no devolvió versión");
                } finally { c.disconnect(); }
            } catch (Exception e) { error = e.getMessage(); }
            final String fLatest = latest, fApk = apk, fError = error;
            postUi(() -> {
                if (fError != null) {
                    Toast.makeText(this, "Actualización: " + fError,
                            Toast.LENGTH_LONG).show();
                    return;
                }
                String current = appVersion();
                if (compareVersions(fLatest, current) <= 0) {
                    Toast.makeText(this, "Ya tienes la última versión (v"
                            + current + ") ✓", Toast.LENGTH_LONG).show();
                    return;
                }
                AlertDialog.Builder b = new AlertDialog.Builder(this)
                        .setTitle("⬆ Orange GBA v" + fLatest)
                        .setMessage("Tienes v" + current + ". La v" + fLatest
                                + " se instala encima con la misma firma y "
                                + "conserva biblioteca, partidas y estados.")
                        .setNegativeButton("Ahora no", null);
                if (fApk != null && fApk.startsWith("https://github.com/"))
                    b.setPositiveButton("Descargar APK", (d, w) -> {
                        try {
                            startActivity(new Intent(Intent.ACTION_VIEW,
                                    Uri.parse(fApk)));
                        } catch (Exception e) {
                            Toast.makeText(this,
                                    "No se pudo abrir la descarga",
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                else b.setPositiveButton("Entendido", null);
                styleOrangeDialog(b.create()).show();
            });
        }, "update-check").start();
    }

    private static int compareVersions(String a, String b) {
        String[] pa = a.split("\\."), pb = b.split("\\.");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int x = i < pa.length ? parseVersionPart(pa[i]) : 0;
            int y = i < pb.length ? parseVersionPart(pb[i]) : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    private static int parseVersionPart(String s) {
        int n = 0;
        for (int i = 0; i < s.length() && Character.isDigit(s.charAt(i)); i++)
            n = n * 10 + (s.charAt(i) - '0');
        return n;
    }

    /** Ficha visible del equipo: qué arquitectura usa y qué se detectó. */
    private void showDeviceInfo() {
        StringBuilder msg = new StringBuilder();
        msg.append("Equipo: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append("\nAndroid ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(')');
        msg.append("\nArquitecturas del equipo: ")
                .append(Compat.join(", ", Arrays.asList(Build.SUPPORTED_ABIS)));
        msg.append("\nAPK universal: arm64-v8a, armeabi-v7a, x86_64 y x86");
        try {
            android.app.ActivityManager am = (android.app.ActivityManager)
                    getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                android.app.ActivityManager.MemoryInfo mi =
                        new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                msg.append("\nRAM total: ").append(mi.totalMem / (1024 * 1024))
                        .append(" MB · libre: ").append(mi.availMem / (1024 * 1024))
                        .append(" MB");
                msg.append("\nGama baja (low RAM): ")
                        .append(am.isLowRamDevice() ? "sí, caché/hilos reducidos" : "no");
            }
        } catch (Exception ignored) {}
        msg.append("\nNúcleos CPU: ").append(Runtime.getRuntime().availableProcessors());
        msg.append("\nProceso: ").append(android.os.Process.is64Bit() ? "64 bits" : "32 bits");
        try {
            long page = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE);
            if (page > 0) msg.append(" · página de memoria: ").append(page / 1024).append(" KB");
        } catch (Exception ignored) {}
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        msg.append("\nPantalla: ").append(dm.widthPixels).append('×').append(dm.heightPixels)
                .append(" · ").append(dm.densityDpi).append(" dpi");
        try {
            java.util.LinkedHashSet<String> inputs = new java.util.LinkedHashSet<>();
            for (int id : android.view.InputDevice.getDeviceIds()) {
                android.view.InputDevice d = android.view.InputDevice.getDevice(id);
                if (d == null) continue;
                int src = d.getSources();
                if ((src & android.view.InputDevice.SOURCE_GAMEPAD) != 0
                        || (src & android.view.InputDevice.SOURCE_JOYSTICK) != 0)
                    inputs.add("mando");
                if ((src & android.view.InputDevice.SOURCE_KEYBOARD) != 0
                        && d.getKeyboardType() == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC)
                    inputs.add("teclado");
                if ((src & android.view.InputDevice.SOURCE_MOUSE) != 0) inputs.add("ratón");
                if ((src & android.view.InputDevice.SOURCE_STYLUS) != 0) inputs.add("stylus");
            }
            msg.append("\nEntradas detectadas: ")
                    .append(inputs.isEmpty() ? "táctil" : Compat.join(", ", inputs));
        } catch (Exception ignored) {}
        msg.append("\nTeclado en juego: flechas, Z=A, X=B, A=L, S=R, ")
                .append("Enter=Start, Shift=Select.");
        msg.append("\nRender por software RGB565: no depende de GPU ")
                .append("Mali/Adreno/PowerVR ni de drivers OpenGL/Vulkan.");
        styleOrangeDialog(new AlertDialog.Builder(this)
                .setTitle("📱 Compatibilidad de este equipo")
                .setMessage(msg.toString())
                .setPositiveButton("Listo", null).create()).show();
    }

    private void addSection(LinearLayout box, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(acento());
        t.setTextSize(16);
        t.setMaxLines(2); t.setLineSpacing(0, 1.05f);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setPadding(0, dp(16), 0, dp(4));
        box.addView(t);
    }

    /** Opción con lista: la etiqueta se actualiza al elegir, sin cerrar Personalizar. */
    private void addChoiceSetting(LinearLayout box, String label, String[] opts,
                                  int current, Chooser cb) {
        Button b = addSettingButton(box, label + ": " + opts[current], null);
        final int[] selected = {current};
        b.setOnClickListener(v -> choose(label, opts, selected[0], i -> {
            selected[0] = i;
            b.setText(label + ": " + opts[i]);
            cb.onChoose(i);
        }));
    }

    private Button addSettingButton(LinearLayout box, String text, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text); b.setAllCaps(false); b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setMaxLines(2); b.setLineSpacing(0, 1.05f);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setMinHeight(dp(52));
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x22FFFFFF); bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), acento());
        b.setBackground(bg);
        if (click != null) b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4); lp.bottomMargin = dp(4);
        box.addView(b, lp);
        return b;
    }

    private interface IntCb { void onValue(int v); }
    private interface BoolCb { void onValue(boolean v); }

    private void addSlider(LinearLayout box, String label, int value, int min, int max, IntCb cb) {
        TextView t = new TextView(this);
        t.setText(label + ": " + value + "%");
        t.setTextColor(Color.WHITE); t.setTextSize(15);
        t.setMaxLines(2); t.setLineSpacing(0, 1.05f);
        t.setPadding(0, dp(8), 0, 0);
        box.addView(t);
        SeekBar bar = new SeekBar(this);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(acento()));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(acento()));
        bar.setContentDescription(label);
        bar.setMinHeight(dp(48));
        bar.setMax(max - min); bar.setProgress(value - min);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                t.setText(label + ": " + (p + min) + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {
                cb.onValue(s.getProgress() + min);
            }
        });
        box.addView(bar);
    }

    private void addToggle(LinearLayout box, String label, boolean value, BoolCb cb) {
        android.widget.CheckBox check = new android.widget.CheckBox(this);
        check.setText(label); check.setChecked(value);
        check.setTextColor(Color.WHITE);
        check.setButtonTintList(android.content.res.ColorStateList.valueOf(acento()));
        check.setTextSize(15);
        check.setMaxLines(2); check.setLineSpacing(0, 1.05f);
        check.setMinHeight(dp(52));
        check.setOnCheckedChangeListener((v, checked) -> cb.onValue(checked));
        box.addView(check);
    }
}
