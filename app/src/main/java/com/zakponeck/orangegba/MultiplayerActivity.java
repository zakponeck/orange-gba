package com.zakponeck.orangegba;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;

/**
 * Multijugador local en el mismo teléfono: pantalla dividida, dos instancias
 * del núcleo mGBA unidas por cable link emulado (drivers lockstep de mGBA).
 * Jugador 1 usa su guardado normal; jugador 2, uno separado (.p2.sav).
 */
public class MultiplayerActivity extends Activity {
    private final TapGate tapGate = new TapGate(); // v1.42 anti doble-toque
    private final ImageView[] screens = new ImageView[4];
    private final Bitmap[] bitmaps = new Bitmap[4];
    private final ByteBuffer[] buffers = new ByteBuffer[4];
    private final int[] touchMask = new int[4];
    private final int[] padMask = new int[4];
    private final Map<Integer, Integer> padPlayer = new HashMap<>();
    private volatile boolean running = false;
    private volatile boolean paused = false;
    private volatile boolean lifecyclePaused = false;
    private volatile boolean destroyed = false;
    private Thread renderThread, audioThread;
    /** Pausa/descarga en orden, sin bloquear la UI ni competir entre sí. */
    private final java.util.concurrent.ExecutorService nativeExec =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private AudioTrack audio;
    private volatile boolean uiPending = false;
    private int count = 2;
    private int mode = 0; // 0 link, 1 Printer GB, 2 e-Reader GBA
    private int lastPrintSeq = 0;
    private static final int REQ_CARD = 41;

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        mode = getIntent().getIntExtra("mode", 0);
        String[] roms = getIntent().getStringArrayExtra("roms");
        if (roms == null) {
            String rom1 = getIntent().getStringExtra("rom1");
            String rom2 = getIntent().getStringExtra("rom2");
            if (rom1 == null) { finish(); return; }
            roms = rom2 == null ? new String[]{rom1} : new String[]{rom1, rom2};
        }
        count = Math.max(1, Math.min(4, roms.length));
        // Referencias ZIP: temporal único en caché para el núcleo nativo,
        // borrado al salir (la partida normal carga en memoria sin temporal).
        final String[] romPaths = new String[count];
        try {
            for (int i = 0; i < count; i++)
                romPaths[i] = RomLoader.materializeTemp(this, new File(roms[i]))
                        .getAbsolutePath();
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo leer el juego desde su ZIP/original: "
                    + e.getMessage(), Toast.LENGTH_LONG).show();
            finish(); return;
        }
        File saveDir = new File(getFilesDir(), "saves"); saveDir.mkdirs();
        final String[] saves = new String[count];
        for (int i = 0; i < count; i++)
            saves[i] = new File(saveDir, new File(roms[i]).getName()
                    + (i == 0 ? ".sav" : ".p" + (i + 1) + ".sav")).getAbsolutePath();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF120A04);
        // Notch/barras al girar: controles dentro del área segura.
        Compat.applyInsets(root, 0, 0, 0, 0);
        if (count <= 2) {
            LinearLayout halves = new LinearLayout(this);
            halves.setOrientation(LinearLayout.HORIZONTAL);
            for (int p = 0; p < count; p++) halves.addView(half(p, roms[p]),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            root.addView(halves);
        } else {
            LinearLayout rows = new LinearLayout(this);
            rows.setOrientation(LinearLayout.VERTICAL);
            for (int r = 0; r < 2; r++) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int c = 0; c < 2; c++) {
                    int p = r * 2 + c;
                    if (p < count) row.addView(half(p, roms[p]),
                            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
                    else row.addView(new View(this),
                            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
                }
                rows.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            }
            root.addView(rows);
        }
        Button menu = new Button(this);
        menu.setText("☰");
        menu.setTextColor(Color.WHITE);
        menu.setBackground(circle(0xCC3A2410));
        menu.setContentDescription("Menú multijugador");
        menu.setOnClickListener(v -> showMenu());
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        mlp.topMargin = dp(4);
        root.addView(menu, mlp);
        setContentView(root);
        hideBars();

        new Thread(() -> {
            int ret = MultiplayerNative.loadN(romPaths, saves, mode);
            if (destroyed) { if (ret >= 0) MultiplayerNative.unload(); return; }
            runOnUiThread(() -> {
                if (ret < 0) {
                    Toast.makeText(this, ret == -2
                            ? "No se puede mezclar GBA con GB/GBC en el cable link"
                            : mode == 1 ? "Printer solo funciona con juegos GB/GBC"
                            : mode == 2 ? "e-Reader solo funciona con juegos GBA"
                            : "No se pudo iniciar (GB máximo 2, GBA máximo 4)", Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                running = true;
                startAudio();
                startRender();
                Toast.makeText(this, mode == 1 ? "🖨 Game Boy Printer conectado: imprime desde el juego"
                        : mode == 2 ? "🃏 e-Reader listo: ☰ → Escanear carta"
                        : "🔗 Cable link conectado · " + count + " jugadores",
                        Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private GradientDrawable circle(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke(dp(2), 0xFFFF8C1A);
        return g;
    }

    private View half(int player, String romPath) {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(player == 0 ? 0xFF1A0F05 : 0xFF05101A);
        ImageView screen = new ImageView(this);
        screen.setScaleType(ImageView.ScaleType.FIT_CENTER);
        screen.setBackgroundColor(Color.BLACK);
        screens[player] = screen;
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        slp.bottomMargin = dp(86);
        frame.addView(screen, slp);

        TextView label = new TextView(this);
        label.setText("Jugador " + (player + 1) + " · " + new File(romPath).getName());
        label.setMaxLines(2);
        label.setLineSpacing(0, 1.05f);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setMaxWidth(dp(260));
        label.setTextColor(Color.WHITE);
        label.setTextSize(13);
        label.setPadding(dp(10), dp(4), dp(10), dp(4));
        label.setBackgroundColor(0x88000000);
        frame.addView(label, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START));

        // Cruceta abajo a la izquierda de cada mitad
        frame.addView(padButton(player, "▲", MultiplayerNative.UP, 52, 0),
                bottomLeft(dp(52), dp(52)));
        frame.addView(padButton(player, "▼", MultiplayerNative.DOWN, 52, 104),
                bottomLeft(dp(52), dp(0)));
        frame.addView(padButton(player, "◀", MultiplayerNative.LEFT, 0, 52),
                bottomLeft(dp(0), dp(26)));
        frame.addView(padButton(player, "▶", MultiplayerNative.RIGHT, 104, 52),
                bottomLeft(dp(104), dp(26)));
        // A/B abajo a la derecha de cada mitad
        frame.addView(padButton(player, "B", MultiplayerNative.B, 0, 0),
                bottomRight(dp(64), dp(6)));
        frame.addView(padButton(player, "A", MultiplayerNative.A, 0, 0),
                bottomRight(dp(6), dp(40)));
        frame.addView(padButton(player, "L", MultiplayerNative.L, 0, 0),
                bottomLeft(dp(6), dp(108)));
        frame.addView(padButton(player, "R", MultiplayerNative.R, 0, 0),
                bottomRight(dp(6), dp(108)));
        // Select/Start al centro inferior de cada mitad
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.HORIZONTAL);
        center.addView(smallButton(player, "SELECT", MultiplayerNative.SELECT));
        center.addView(smallButton(player, "START", MultiplayerNative.START));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        clp.bottomMargin = dp(2);
        frame.addView(center, clp);
        return frame;
    }

    private FrameLayout.LayoutParams bottomLeft(int left, int bottom) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(52), dp(52),
                Gravity.BOTTOM | Gravity.START);
        lp.leftMargin = left; lp.bottomMargin = bottom;
        return lp;
    }

    private FrameLayout.LayoutParams bottomRight(int right, int bottom) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(56), dp(56),
                Gravity.BOTTOM | Gravity.END);
        lp.rightMargin = right; lp.bottomMargin = bottom;
        return lp;
    }

    private Button padButton(int player, String text, int key, int x, int y) {
        Button b = new Button(this);
        b.setText(text);
        b.setContentDescription("Jugador " + (player + 1) + " botón " + text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(16);
        b.setAllCaps(false);
        b.setBackground(circle(0x663A2410));
        b.setPadding(0, 0, 0, 0);
        b.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                touchMask[player] |= key; applyKeys(player);
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP
                    || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                touchMask[player] &= ~key; applyKeys(player);
            }
            return true;
        });
        return b;
    }

    private Button smallButton(int player, String text, int key) {
        Button b = new Button(this);
        b.setText(text);
        b.setContentDescription("Jugador " + (player + 1) + " botón " + text);
        b.setMinHeight(dp(48)); b.setMinWidth(dp(76));
        b.setTextColor(Color.WHITE);
        b.setTextSize(11);
        b.setAllCaps(false);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x663A2410); g.setCornerRadius(dp(14));
        g.setStroke(dp(1), 0xFFFF8C1A);
        b.setBackground(g);
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                touchMask[player] |= key; applyKeys(player);
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP
                    || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                touchMask[player] &= ~key; applyKeys(player);
            }
            return true;
        });
        return b;
    }

    private void applyKeys(int player) {
        if (running) MultiplayerNative.setKeys(player, touchMask[player] | padMask[player]);
    }

    private void startRender() {
        for (int p = 0; p < count; p++)
            buffers[p] = ByteBuffer.allocateDirect(256 * 224 * 2).order(ByteOrder.nativeOrder());
        renderThread = new Thread(() -> {
            while (running) {
                if (paused || lifecyclePaused) {
                    try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                    continue;
                }
                boolean changed = false;
                for (int p = 0; p < count; p++) {
                    int wh = MultiplayerNative.copyFrame(p, buffers[p]);
                    int w = wh & 0xFFFF, h = wh >>> 16;
                    if (w <= 0 || h <= 0) continue;
                    if (bitmaps[p] == null || bitmaps[p].getWidth() != w || bitmaps[p].getHeight() != h)
                        bitmaps[p] = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
                    buffers[p].rewind();
                    buffers[p].limit(w * h * 2);
                    bitmaps[p].copyPixelsFromBuffer(buffers[p]);
                    changed = true;
                }
                // Un solo aviso a la UI por cuadro (antes dos, 120/s).
                if (changed && !uiPending) {
                    uiPending = true;
                    runOnUiThread(() -> {
                        uiPending = false;
                        for (int p = 0; p < count; p++)
                            if (screens[p] != null) screens[p].setImageBitmap(bitmaps[p]);
                    });
                }
                if (mode == 1) pollPrinter();
                try { Thread.sleep(16); } catch (InterruptedException ignored) {}
            }
        }, "orange-mp-render");
        renderThread.start();
    }

    private void startAudio() {
        int rate = MultiplayerNative.audioRate();
        if (rate <= 0) rate = 48000;
        int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
audio = Compat.audioTrack(rate, Math.max(min, rate / 5), false);
        audio.play();
        audioThread = new Thread(() -> {
            short[] buf = new short[4096];
            while (running) {
                int n = (paused || lifecyclePaused) ? 0 : MultiplayerNative.drainAudio(buf);
                if (n > 0) audio.write(buf, 0, n);
                else try { Thread.sleep(10); } catch (InterruptedException ignored) {}
            }
        }, "orange-mp-audio");
        audioThread.start();
    }

    private void pollPrinter() {
        int seq = MultiplayerNative.printSeq();
        if (seq == lastPrintSeq) return;
        lastPrintSeq = seq;
        byte[] data = new byte[160 * 1024];
        int h = MultiplayerNative.copyPrint(data);
        if (h <= 0) return;
        Bitmap img = Bitmap.createBitmap(160, h, Bitmap.Config.ARGB_8888);
        int[] colors = {0xFFF8F8F8, 0xFFA8A8A8, 0xFF505050, 0xFF000000};
        int[] px = new int[160 * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < 160; x += 4) {
                int b = data[(x + y * 160) / 4] & 0xFF;
                px[y * 160 + x] = colors[(b >> 6) & 3];
                px[y * 160 + x + 1] = colors[(b >> 4) & 3];
                px[y * 160 + x + 2] = colors[(b >> 2) & 3];
                px[y * 160 + x + 3] = colors[b & 3];
            }
        img.setPixels(px, 0, 160, 0, 0, 160, h);
        Bitmap big = Bitmap.createScaledBitmap(img, 640, h * 4, false);
        boolean ok = false;
        String name = "OrangeGBA-Printer-" + System.currentTimeMillis() + ".png";
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name);
                values.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
                values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_PICTURES + "/OrangeGBA");
                android.net.Uri uri = getContentResolver().insert(
                        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri != null) try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) {
                    ok = big.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
            } else {
                java.io.File dir = new java.io.File(
                        getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "OrangeGBA");
                dir.mkdirs();
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(new java.io.File(dir, name))) {
                    ok = big.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
            }
        } catch (Exception ignored) {}
        boolean done = ok;
        runOnUiThread(() -> Toast.makeText(this, done
                ? "🖨 Impresión guardada en Imágenes/OrangeGBA"
                : "🖨 Impresión recibida, no se pudo guardar", Toast.LENGTH_LONG).show());
        MultiplayerNative.endPrint();
    }

    private void pickCard() {
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
        i.setType("*/*");
        i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, REQ_CARD);
    }

    @Override protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_CARD || res != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        new Thread(() -> {
            String msg;
            try {
                byte[] raw = null;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) { bos.write(buf, 0, n); if (bos.size() > 8 * 1024 * 1024) break; }
                    raw = bos.toByteArray();
                }
                Bitmap bmp = null;
                try { bmp = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length); }
                catch (Exception ignored) {}
                byte[] card;
                if (bmp != null) {
                    int[] px = new int[bmp.getWidth() * bmp.getHeight()];
                    bmp.getPixels(px, 0, bmp.getWidth(), 0, 0, bmp.getWidth(), bmp.getHeight());
                    java.io.File out = new java.io.File(getCacheDir(), "ereader-carta.raw");
                    card = MultiplayerNative.scanEReaderImage(px, bmp.getWidth(), bmp.getHeight(),
                            out.getAbsolutePath());
                    if (card == null) msg = "🃏 No se reconoció la carta en la imagen";
                    else msg = MultiplayerNative.queueEReaderCard(card)
                            ? "🃏 Carta escaneada y encolada en el e-Reader"
                            : "🃏 Carta escaneada, pero el e-Reader no la aceptó";
                } else {
                    card = raw;
                    msg = MultiplayerNative.queueEReaderCard(card)
                            ? "🃏 Carta .raw encolada en el e-Reader"
                            : "🃏 Ese archivo no parece carta e-Reader válida";
                }
            } catch (Exception e) {
                msg = "🃏 Error leyendo carta: " + e.getMessage();
            }
            String m = msg;
            runOnUiThread(() -> Toast.makeText(this, m, Toast.LENGTH_LONG).show());
        }).start();
    }

    private void showMenu() {
        if (!tapGate.tryAcquire("menu", android.os.SystemClock.elapsedRealtime(), 700)) return;
        boolean wasPaused = paused;
        setPausedUi(true);
        String extra = mode == 1 ? "🖨 Printer: terminar impresión"
                : mode == 2 ? "🃏 Escanear carta e-Reader (.raw o imagen)"
                : "ℹ Cable link: " + count + " jugadores";
        new AlertDialog.Builder(this)
                .setTitle(mode == 1 ? "Game Boy Printer 🖨" : mode == 2 ? "e-Reader 🃏" : "Multijugador local 🔗")
                .setItems(new String[]{
                        wasPaused ? "▶ Continuar" : "⏸ Pausar",
                        extra,
                        "↺ Reiniciar juego(s)",
                        "ℹ Cómo se juega",
                        "🚪 Salir (guarda partida(s))"}, (d, w) -> {
                    switch (w) {
                        case 0: setPausedUi(!wasPaused); break;
                        case 1:
                            if (mode == 1) { MultiplayerNative.endPrint(); setPausedUi(wasPaused); }
                            else if (mode == 2) { setPausedUi(wasPaused); pickCard(); }
                            else setPausedUi(wasPaused);
                            break;
                        case 2:
                            new AlertDialog.Builder(this)
                                    .setTitle("Reiniciar")
                                    .setMessage("El/los juego(s) vuelven a empezar. Las partidas guardadas no se borran.")
                                    .setPositiveButton("Reiniciar", (dd, ww) -> new Thread(() -> {
                                        MultiplayerNative.reset();
                                        runOnUiThread(() -> setPausedUi(wasPaused));
                                    }).start())
                                    .setNegativeButton("Cancelar", (dd, ww) -> setPausedUi(wasPaused))
                                    .setOnCancelListener(dd -> setPausedUi(wasPaused))
                                    .show();
                            break;
                        case 3:
                            new AlertDialog.Builder(this)
                                    .setTitle("Cómo se juega")
                                    .setMessage(mode == 1
                                            ? "Game Boy Printer emulada con el driver oficial de mGBA. En el juego elige imprimir (ej. Game Boy Camera, Pokémon) y la imagen se guarda en Imágenes/OrangeGBA.\n\nNúcleo mGBA de Jeffrey Pfau (endrift), MPL-2.0."
                                            : mode == 2
                                            ? "e-Reader emulado por mGBA. Abre el juego e-Reader y en ☰ escanea una carta .raw/.bin o una imagen de carta; se encola en el cartucho. Sin cartas incluidas.\n\nNúcleo mGBA de Jeffrey Pfau (endrift), MPL-2.0."
                                            : "Pantalla dividida en el mismo teléfono, cable link emulado lockstep de mGBA. GBA admite 2-4 jugadores; GB/GBC máximo 2 (límite del hardware). Cada jugador extra usa guardado .p2/.p3/.p4.sav. Mandos: primero Jugador 1, segundo Jugador 2, etc. No mezclar GBA con GB/GBC.\n\nNúcleo mGBA de Jeffrey Pfau (endrift), MPL-2.0.")
                                    .setPositiveButton("Entendido", (dd, ww) -> setPausedUi(wasPaused))
                                    .setOnCancelListener(dd -> setPausedUi(wasPaused))
                                    .show();
                            break;
                        case 4: finish(); break;
                    }
                })
                .setOnCancelListener(d -> setPausedUi(wasPaused))
                .show();
    }

    private void setPausedUi(boolean p) {
        paused = p;
        if (running) nativeExec.execute(() -> MultiplayerNative.setPaused(p));
    }

    private void hideBars() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c =
                    getWindow().getDecorView().getWindowInsetsController();
            if (c != null) {
                c.setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(android.view.WindowInsets.Type.systemBars());
                return;
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    // Mandos: primero = Jugador 1, segundo = Jugador 2
    private int playerForPad(int deviceId) {
        Integer p = padPlayer.get(deviceId);
        if (p == null) {
            p = Math.min(padPlayer.size(), count - 1);
            padPlayer.put(deviceId, p);
            Toast.makeText(this, "🎮 Mando conectado: Jugador " + (p + 1), Toast.LENGTH_SHORT).show();
        }
        return p;
    }

    private int padKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_BUTTON_Y: return MultiplayerNative.A;
            case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_BUTTON_X:
                return MultiplayerNative.B;
            case KeyEvent.KEYCODE_BUTTON_L1: return MultiplayerNative.L;
            case KeyEvent.KEYCODE_BUTTON_R1: return MultiplayerNative.R;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return MultiplayerNative.SELECT;
            case KeyEvent.KEYCODE_BUTTON_START: return MultiplayerNative.START;
            case KeyEvent.KEYCODE_DPAD_UP: return MultiplayerNative.UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return MultiplayerNative.DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return MultiplayerNative.LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return MultiplayerNative.RIGHT;
            case KeyEvent.KEYCODE_Z: case KeyEvent.KEYCODE_J: return MultiplayerNative.A;
            case KeyEvent.KEYCODE_X: case KeyEvent.KEYCODE_K: return MultiplayerNative.B;
            case KeyEvent.KEYCODE_A: case KeyEvent.KEYCODE_Q: return MultiplayerNative.L;
            case KeyEvent.KEYCODE_S: case KeyEvent.KEYCODE_W: return MultiplayerNative.R;
            case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
                return MultiplayerNative.START;
            case KeyEvent.KEYCODE_SHIFT_LEFT: case KeyEvent.KEYCODE_SHIFT_RIGHT:
                return MultiplayerNative.SELECT;
            default: return 0;
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        int key = padKey(keyCode);
        if (key != 0) {
            int p = playerForPad(event.getDeviceId());
            padMask[p] |= key; applyKeys(p);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        int key = padKey(keyCode);
        if (key != 0) {
            Integer p = padPlayer.get(event.getDeviceId());
            if (p != null) { padMask[p] &= ~key; applyKeys(p); }
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    private static float axis(MotionEvent e, int stick, int hat) {
        float a = e.getAxisValue(stick), b = e.getAxisValue(hat);
        return Math.abs(b) > Math.abs(a) ? b : a;
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if ((event.getSource() & android.view.InputDevice.SOURCE_JOYSTICK) != 0) {
            int p = playerForPad(event.getDeviceId());
            float x = axis(event, MotionEvent.AXIS_X, MotionEvent.AXIS_HAT_X);
            float y = axis(event, MotionEvent.AXIS_Y, MotionEvent.AXIS_HAT_Y);
            int dirs = MultiplayerNative.LEFT | MultiplayerNative.RIGHT
                    | MultiplayerNative.UP | MultiplayerNative.DOWN;
            padMask[p] &= ~dirs;
            if (x < -0.45f) padMask[p] |= MultiplayerNative.LEFT;
            if (x > 0.45f) padMask[p] |= MultiplayerNative.RIGHT;
            if (y < -0.45f) padMask[p] |= MultiplayerNative.UP;
            if (y > 0.45f) padMask[p] |= MultiplayerNative.DOWN;
            applyKeys(p);
            return true;
        }
        return super.onGenericMotionEvent(event);
    }

    @Override protected void onPause() {
        super.onPause();
        lifecyclePaused = true;
        for (int p = 0; p < count; p++) {
            touchMask[p] = 0; padMask[p] = 0; applyKeys(p);
        }
        if (running && !paused)
            nativeExec.execute(() -> MultiplayerNative.setPaused(true));
    }

    @Override protected void onResume() {
        super.onResume();
        lifecyclePaused = false;
        hideBars();
        if (running && !paused)
            nativeExec.execute(() -> MultiplayerNative.setPaused(false));
    }

    @Override protected void onDestroy() {
        destroyed = true;
        boolean wasRunning = running;
        running = false;
        if (audio != null) { try { audio.stop(); audio.release(); } catch (Exception ignored) {} }
        // Esperar a render/audio antes de descargar el núcleo: antes podían
        // llamar a copyFrame/drainAudio con el núcleo ya liberado.
        joinQuietly(renderThread);
        joinQuietly(audioThread);
        if (wasRunning) nativeExec.execute(MultiplayerNative::unload);
        nativeExec.shutdown();
        RomLoader.releaseTemps(this);
        super.onDestroy();
    }

    private static void joinQuietly(Thread t) {
        if (t == null) return;
        try { t.join(700); } catch (InterruptedException ignored) {}
    }
}
