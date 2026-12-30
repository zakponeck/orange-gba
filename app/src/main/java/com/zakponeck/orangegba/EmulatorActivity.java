package com.zakponeck.orangegba;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.LinearGradient;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.widget.TextView;
import android.view.KeyEvent;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.provider.MediaStore;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.CheckBox;
import android.app.Presentation;
import android.hardware.display.DisplayManager;
import android.view.Display;
import java.io.OutputStream;
import java.util.ArrayDeque;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.content.Intent;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class EmulatorActivity extends Activity {
    private Prefs prefs;
    private File romFile, saveFile;
    private ImageView screen;
    private Bitmap bitmap;
    // v1.41: cuadro de presentación reescalado (bilineal) reutilizado;
    // null en modo Original. El núcleo siempre dibuja en bitmap nativo.
    private Bitmap presentBitmap;
    private Canvas presentCanvas;
    private final Paint presentPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF presentDst = new RectF();
    private volatile int cachedResolucion = 0;
    private ByteBuffer frameBuffer;
    private volatile boolean running = false, paused = false;
    /** Pausa por ciclo de vida: en segundo plano el juego y el audio se detienen. */
    private volatile boolean lifecyclePaused = false;
    private int cachedRendimiento = 0;
    private static final float[] SPEEDS = {0.25f, 0.5f, 1f, 2f, 4f, 8f};
    private volatile int speedIndex = 2;
    private float speed() { return SPEEDS[speedIndex]; }
    private String speedLabel() { float v = speed(); return v < 1 ? "x" + v : "x" + (int) v; }
    private SensorManager sensorManager;
    private SensorEventListener sensorListener;
    private long lastRumbleMs = 0;
    private String remapAction = null;
    private static final int REQ_CAMERA_IMAGE = 77;
    private Thread emuThread;
    private AudioTrack audio;
    private int frameW = 240, frameH = 160;
    private final Object coreLock = new Object();
    private final Object bitmapLock = new Object();
    private final ArrayDeque<byte[]> rewindStates = new ArrayDeque<>();
    private int framesSinceRewind = 0;
    private long frameCounter = 0;
    private ControlsView controls;
    private FrameLayout rootView;
    private View filterOverlay;
    private View fillBackground;
    private int uiFrameCount = 0;
    private volatile boolean uiPending = false;
    private long sessionStartMs = System.currentTimeMillis();
    private volatile boolean coreReady = false;
    private volatile boolean recording = false;
    private volatile boolean recordingMp4 = false;
    private final java.util.List<Bitmap> recordFrames = new java.util.ArrayList<>();
    private long lastRecordMs = 0;
    private TextView fpsView;
    private LinearLayout topBar;
    private Button pauseBtn, speedBtn, captureBtn;
    private String topPauseLabel = "", topSpeedLabel = "";
    private int lastLayoutW = 0, lastLayoutH = 0;
    private boolean lastVertical = true, relayouting = false;
    private long fpsWindowStart = System.nanoTime(), fpsFrames = 0;
    private double frametimeMs = 16.7;
    private final java.io.ByteArrayOutputStream recordGamePcm = new java.io.ByteArrayOutputStream();
    private final java.io.ByteArrayOutputStream recordMicPcm = new java.io.ByteArrayOutputStream();
    private volatile boolean micRecording = false;
    private android.hardware.input.InputManager inputManager;
    private final android.hardware.input.InputManager.InputDeviceListener padListener =
            new android.hardware.input.InputManager.InputDeviceListener() {
                public void onInputDeviceAdded(int id) {}
                public void onInputDeviceChanged(int id) {}
                public void onInputDeviceRemoved(int id) {
                    // Mando desconectado con botón apretado: soltar todo.
                    if (controls != null) controls.releaseAll();
                    for (int i = 0; i < 16; i++) Native.setButton(i, false);
                }
            };
    private Presentation tvPresentation;
    // v1.42: un solo menú ☰ a la vez (doble toque no apila dos) y
    // pausa previa a Editar controles para restaurarla al terminar.
    private AlertDialog menuDialog;
    private boolean pausedBeforeEdit = false;
    // v1.42: insets seguros para limitar los controles táctiles.
    private volatile int safeLeft, safeTop, safeRight, safeBottom;
    private ImageView tvScreen;
    private long lastTvMs = 0;
    private android.media.AudioRecord micRecord;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = new Prefs(this);
        cachedResolucion = prefs.resolucionPresentacion();
        applyOrientation();
        String path = getIntent().getStringExtra("rom");
        if (path == null || !new File(path).exists()) {
            Toast.makeText(this, "No se encontró la ROM", Toast.LENGTH_LONG).show();
            finish(); return;
        }
        romFile = new File(path);
        File saveDir = new File(getFilesDir(), "saves"); saveDir.mkdirs();
        saveFile = new File(saveDir, romFile.getName() + ".sav");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(isTv() ? Color.BLACK : Prefs.TEMA_FONDO[prefs.tema()]);

        fillBackground = new View(this) {
            private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                if (isTv()) { canvas.drawColor(Color.BLACK); return; }
                drawFill(canvas, fillPaint, getWidth(), getHeight());
                if (getHeight() >= getWidth()) drawSpShell(canvas, fillPaint, getWidth(), getHeight());
                else drawHorizontalShell(canvas, fillPaint, getWidth(), getHeight());
            }
        };
        fillBackground.setClickable(false);
        root.addView(fillBackground, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        String romName = romFile.getName().toLowerCase(java.util.Locale.ROOT);
        if (romName.endsWith(".gb") || romName.endsWith(".gbc") || romName.endsWith(".sgb")) {
            frameW = 160; frameH = 144;
        }
        screen = new ImageView(this);
        applyScaleType();
        bitmap = Bitmap.createBitmap(frameW, frameH, Bitmap.Config.RGB_565);
        // 256x224 cubre también Super Game Boy; 240x160 recortaba ese modo.
        frameBuffer = ByteBuffer.allocateDirect(256 * 224 * 2).order(ByteOrder.nativeOrder());
        root.addView(screen, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        filterOverlay = new View(this) {
            private final Paint linePaint = new Paint();
            @Override protected void onDraw(Canvas canvas) {
                int filter = prefs.filtroPantalla();
                if (filter >= 6) {
                    // Shaders tercera ronda: CRT suave / LCD rejilla / scanlines
                    int step = Math.max(3, dp(filter == 7 ? 2 : 3));
                    linePaint.setColor(filter == 8 ? 0x44000000 : 0x2A000000);
                    for (int y = 0; y < getHeight(); y += step) canvas.drawRect(0, y, getWidth(), y + 1, linePaint);
                    if (filter == 7) {
                        linePaint.setColor(0x1E000000);
                        for (int x = 0; x < getWidth(); x += step) canvas.drawRect(x, 0, x + 1, getHeight(), linePaint);
                    }
                    if (filter == 6) {
                        linePaint.setColor(0x14000000);
                        for (int x = 0; x < getWidth(); x += step * 2) canvas.drawRect(x, 0, x + 1, getHeight(), linePaint);
                    }
                }
                if (filter == 2 || filter == 3) {
                    linePaint.setColor(filter == 2 ? 0x22000000 : 0x33000000);
                    int step = Math.max(3, dp(filter == 2 ? 2 : 3));
                    for (int y = 0; y < getHeight(); y += step) canvas.drawRect(0, y, getWidth(), y + 1, linePaint);
                    if (filter == 3) {
                        linePaint.setColor(0x16000000);
                        for (int x = 0; x < getWidth(); x += step * 2) canvas.drawRect(x, 0, x + 1, getHeight(), linePaint);
                    }
                }
                drawFrame(canvas, linePaint, getWidth(), getHeight());
            }
        };
        filterOverlay.setClickable(false);
        root.addView(filterOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        applyScreenFilter();
        controls = new ControlsView(this);
        if (isTv()) controls.setVisibility(View.GONE); // TV: gamepad/remoto, sin táctil
        controls.setContentDescription("Controles táctiles del juego");
        root.addView(controls, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(this);
        topBar = top;
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.END);
        top.setPadding(dp(8), dp(8), dp(8), 0);
        // Pausa y velocidad visibles en juego, sin abrir el menú completo.
        speedBtn = smallButton(speedLabel(), "Velocidad del juego");
        speedBtn.setTextSize(13);
        speedBtn.getLayoutParams().width = dp(56);
        speedBtn.setOnClickListener(v -> cycleSpeed());
        top.addView(speedBtn);
        captureBtn = smallButton("📸", "Captura de pantalla (mantén para compartir)");
        captureBtn.setOnClickListener(v -> screenshot(paused));
        captureBtn.setOnLongClickListener(v -> { screenshot(paused, true); return true; });
        applyCaptureVisibility();
        top.addView(captureBtn);
        pauseBtn = smallButton("⏸", "Pausar juego");
        pauseBtn.setOnClickListener(v -> togglePause());
        top.addView(pauseBtn);
        Button rewind = smallButton("↶", "Rebobinar 5 segundos");
        rewind.setOnClickListener(v -> rewindSeconds(5));
        top.addView(rewind);
        Button menu = smallButton("☰", "Menú del juego");
        menu.setOnClickListener(v -> showMenu());
        top.addView(menu);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.TOP;
        root.addView(top, tlp);
        if (isTv()) top.setVisibility(View.GONE); // TV: sin barras, menú con ☰/Mode del control

        fpsView = new TextView(this);
        fpsView.setTextColor(Color.WHITE); fpsView.setTextSize(13);
        fpsView.setMaxLines(2); fpsView.setLineSpacing(0, 1.05f);
        fpsView.setBackgroundColor(0x66000000); fpsView.setPadding(dp(8), dp(4), dp(8), dp(4));
        fpsView.setVisibility(!isTv() && prefs.opcion("showFps", false)
                ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.gravity = Gravity.TOP | Gravity.LEFT; flp.leftMargin = dp(8); flp.topMargin = dp(8);
        root.addView(fpsView, flp);
        rootView = root;
        applySafeInsets(root, top, flp);
        // Al girar (sensor/giroscopio) Android cambia el tamaño sin recrear la
        // actividad: recalcular con el tamaño REAL nuevo en cada layout, no
        // con el anterior (eso dejaba el juego diminuto en una esquina).
        root.addOnLayoutChangeListener((v, vl, vt, vr, vb, ol, ot, orr, ob) -> {
            int w = vr - vl, h = vb - vt;
            if (w > 0 && h > 0 && (w != lastLayoutW || h != lastLayoutH)) relayoutScreen(w, h);
        });
        setContentView(root);
        root.post(this::relayoutScreen);
        hideSystemUi();
        startEmulation();
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private boolean isVertical() {
        // La carcasa sigue el tamaño real de la ventana: durante el giro la
        // configuración cambia antes que el layout y mezclar ambas dejaba la
        // pantalla del juego desplazada fuera de su marco.
        if (rootView != null && rootView.getWidth() > 0 && rootView.getHeight() > 0)
            return rootView.getHeight() >= rootView.getWidth();
        return prefs.orientacion() == 1
                || (prefs.orientacion() == 2
                && getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT);
    }

    private void applyOrientation() {
        // Automática = sensor completo: al voltear el celular cambia solo,
        // sin recrear la actividad (el juego no se reinicia).
        setRequestedOrientation(isTv() ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : prefs.orientacion() == 1 ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : prefs.orientacion() == 2 ? ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        hideSystemUi();
        if (rootView != null) {
            rootView.requestLayout();
            rootView.post(this::relayoutScreen);
            // Respaldo por si el layout nuevo tarda un frame más en llegar.
            rootView.postDelayed(this::relayoutScreen, 150);
            rootView.postDelayed(this::relayoutScreen, 400);
        }
    }

    /** Reacomoda pantalla/carcasa/controles al tamaño actual sin tocar el núcleo. */
    private void relayoutScreen() {
        if (rootView == null) return;
        relayoutScreen(rootView.getWidth(), rootView.getHeight());
    }

    private void relayoutScreen(int w, int h) {
        if (screen == null || rootView == null || relayouting) return;
        if (w <= 0 || h <= 0) return; // aún sin layout: el listener avisará
        relayouting = true;
        try {
            boolean vertical = h >= w;
            boolean sizeChanged = w != lastLayoutW || h != lastLayoutH;
            boolean orientationChanged = vertical != lastVertical;
            lastLayoutW = w; lastLayoutH = h; lastVertical = vertical;
            RectF game = gameRect(w, h);
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                    Math.max(1, Math.round(game.width())), Math.max(1, Math.round(game.height())));
            slp.leftMargin = Math.max(0, Math.round(game.left));
            slp.topMargin = Math.max(0, Math.round(game.top));
            slp.gravity = Gravity.TOP | Gravity.LEFT;
            screen.setLayoutParams(slp);
            screen.requestLayout();
            screen.invalidate();
            if (fillBackground != null) fillBackground.invalidate();
            if (filterOverlay != null) filterOverlay.invalidate();
            if (controls != null) {
                if (sizeChanged || orientationChanged) controls.loadPositions();
                controls.invalidate();
            }
            if (topBar != null) topBar.bringToFront();
        } finally {
            relayouting = false;
        }
    }

    /** Menú/FPS fuera de notch y barras, también al girar o en plegables. */
    private void applySafeInsets(FrameLayout root, LinearLayout top,
                                 FrameLayout.LayoutParams fpsLp) {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                l = bars.left; t = bars.top; r = bars.right; b = bars.bottom;
            } else {
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                b = insets.getSystemWindowInsetBottom();
            }
            safeLeft = l; safeTop = t; safeRight = r; safeBottom = b;
            top.setPadding(dp(8) + l, dp(8) + t, dp(8) + r, 0);
            // v1.42: SELECT/START y demás controles quedan fuera de la
            // barra de navegación y del notch, también los movidos a mano.
            if (controls != null) { controls.clampAll(); controls.invalidate(); }
            fpsLp.leftMargin = dp(8) + l;
            fpsLp.topMargin = dp(8) + t;
            if (fpsView != null) fpsView.setLayoutParams(fpsLp);
            return insets;
        });
        root.requestApplyInsets();
    }

    private Button smallButton(String text, String descripcion) {
        Button b = new Button(this);
        b.setText(text); b.setTextColor(Color.WHITE); b.setTextSize(18);
        b.setContentDescription(descripcion);
        b.setMinWidth(dp(48)); b.setMinHeight(dp(48));
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(0x66000000); bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), 0x55FFFFFF);
        android.graphics.drawable.StateListDrawable states =
                new android.graphics.drawable.StateListDrawable();
        android.graphics.drawable.GradientDrawable focused =
                new android.graphics.drawable.GradientDrawable();
        focused.setColor(0x88FF8C1A); focused.setCornerRadius(dp(14));
        focused.setStroke(dp(3), 0xFFFF8C1A);
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, bg);
        b.setBackground(states);
        b.setFocusable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
        lp.leftMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    /** ⏸/▶ visible: pausa sin menú y suelta botones para que no queden pegados. */
    private void togglePause() {
        paused = !paused;
        if (paused && controls != null) controls.releaseAll();
        updateTopButtons();
        toast(paused ? "⏸ Pausado" : "▶ Continuando");
    }

    /** Velocidad visible: x0.25 → x0.5 → x1 → x2 → x4 → x8. */
    private void cycleSpeed() {
        speedIndex = (speedIndex + 1) % SPEEDS.length;
        updateTopButtons();
        toast("Velocidad " + speedLabel());
    }

    /** Etiquetas de pausa/velocidad siempre al día, también tras el menú ☰. */
    private void updateTopButtons() {
        String pauseLabel = paused ? "▶" : "⏸";
        if (pauseBtn != null && !pauseLabel.equals(topPauseLabel)) {
            topPauseLabel = pauseLabel;
            pauseBtn.setText(pauseLabel);
            pauseBtn.setContentDescription(paused ? "Continuar juego" : "Pausar juego");
        }
        String speed = speedLabel();
        if (speedBtn != null && !speed.equals(topSpeedLabel)) {
            topSpeedLabel = speed;
            speedBtn.setText(speed);
            speedBtn.setContentDescription("Velocidad del juego " + speed);
        }
    }

    /** 📸 puede ocultarse botón por botón (v1.40); ☰ nunca, es la vía para mostrarla. */
    private void applyCaptureVisibility() {
        if (captureBtn != null)
            captureBtn.setVisibility(prefs.oculto("captura") ? View.GONE : View.VISIBLE);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
        else if (controls != null) controls.releaseAll(); // ningún botón pegado al perder foco
    }

    private void hideSystemUi() {
        if (Build.VERSION.SDK_INT >= 30) {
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
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
    }

    private void startEmulation() {
        String corePath = getApplicationInfo().nativeLibraryDir + "/libmgba.so";
        File sysDir = new File(getFilesDir(), "system"); sysDir.mkdirs();
        File saveDir = new File(getFilesDir(), "saves"); saveDir.mkdirs();
        // Consola elegida para juegos GB/GBC (GB, GBC, GBA o Super Game Boy).
        Native.setGbModel(Prefs.MODELOS_GB_VALOR[prefs.modeloGb()]);
        applyCoreOptions();
        if (!Native.loadCore(corePath, sysDir.getAbsolutePath(), saveDir.getAbsolutePath())) {
            toast("No se pudo cargar el núcleo mGBA");
            finish(); return;
        }
        boolean romLoaded;
        if (RomRef.isRef(romFile)) {
            // ZIP/ROM original -> memoria, sin descomprimir ni duplicar en datos.
            try {
                byte[] romData = RomLoader.load(this, romFile);
                romLoaded = Native.loadGameBytes(romData, romFile.getName());
            } catch (Exception e) {
                toast("No se pudo leer el juego desde su archivo original: "
                        + e.getMessage() + ". Revisa que el ZIP/ROM siga en su carpeta.");
                Native.unload(); finish(); return;
            }
        } else {
            romLoaded = Native.loadGame(romFile.getAbsolutePath());
        }
        if (!romLoaded) {
            toast("No se pudo abrir la ROM");
            Native.unload(); finish(); return;
        }
        // Restaurar partida guardada (.sav)
        if (saveFile.exists()) {
            byte[] data = readFully(saveFile);
            if (data != null && data.length > 0) Native.setSaveRam(data);
        }
        cachedRendimiento = rendimientoActual();
        applyCheats();
        coreReady = true;
        // Carga automática: continuar justo donde se quedó al salir/cerrar.
        if (prefs.estadoAutomatico() && loadAutoState()) {
            toast("Estado automático cargado: sigues donde ibas");
        }
        if (prefs.sonido()) startAudio();
        running = true;
        inputManager = (android.hardware.input.InputManager)
                getSystemService(INPUT_SERVICE);
        if (inputManager != null)
            inputManager.registerInputDeviceListener(padListener, null);
        emuThread = new Thread(this::emuLoop, "orange-emu");
        emuThread.start();
    }

    private int rendimientoActual() {
        try { int pg = Integer.parseInt(prefs.texto("perf:" + romFile.getName(), "-1")); if (pg >= 0) return Math.max(0, Math.min(2, pg)); } catch (Exception ignored) {}
        return prefs.rendimiento();
    }
    private void applyCoreOptions() {
        Native.setCoreOption("mgba_gb_colors", Prefs.PALETAS_GB[prefs.paletaGb()]);
        Native.setCoreOption("mgba_color_correction", Prefs.CORRECCION_COLOR[prefs.correccionColor()]);
        Native.setCoreOption("mgba_solar_sensor_level", Prefs.SOLAR[prefs.solar()]);
        Native.setCoreOption("mgba_audio_low_pass_filter", Prefs.AUDIO_FILTRO[prefs.audioFiltro()]);
        Native.setCoreOption("mgba_idle_optimization", Prefs.IDLE[prefs.idleOpt()]);
        Native.setCoreOption("mgba_sgb_borders", prefs.bordesSgb() ? "ON" : "OFF");
        Native.setCoreOption("mgba_allow_opposing_directions", prefs.direccionesOpuestas() ? "yes" : "no");
        Native.setCoreOption("mgba_interframe_blending", prefs.filtroPantalla() == 2 ? "lcd_ghosting_fast" : "OFF");
        Native.setSensorsEnabled(prefs.sensores());
        // BIOS propio opcional importado por el usuario (nunca incluido):
        // mGBA lo busca en system/ como gba_bios.bin / gbc_bios.bin / sgb_bios.bin.
        Native.setCoreOption("mgba_use_bios", prefs.biosPropio() ? "ON" : "OFF");
        Native.setCoreOption("mgba_skip_bios", prefs.biosSaltarIntro() ? "ON" : "OFF");
    }

    private void startSensors() {
        if (!prefs.sensores()) return;
        if (sensorManager == null)
            sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager == null) return;
        if (sensorListener == null) sensorListener = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent e) {
                int t = e.sensor.getType();
                if (t == Sensor.TYPE_LINEAR_ACCELERATION || t == Sensor.TYPE_ACCELEROMETER) {
                    Native.setSensorValue(0, e.values[0]);
                    Native.setSensorValue(1, e.values[1]);
                    Native.setSensorValue(2, e.values[2]);
                } else if (t == Sensor.TYPE_GYROSCOPE) {
                    Native.setSensorValue(3, e.values[0]);
                    Native.setSensorValue(4, e.values[1]);
                    Native.setSensorValue(5, e.values[2]);
                } else if (t == Sensor.TYPE_LIGHT) {
                    Native.setSensorValue(6, e.values[0]);
                }
            }
            @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
        };
        Sensor accel = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        if (accel == null) accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accel != null) sensorManager.registerListener(sensorListener, accel, SensorManager.SENSOR_DELAY_GAME);
        Sensor gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        if (gyro != null) sensorManager.registerListener(sensorListener, gyro, SensorManager.SENSOR_DELAY_GAME);
        Sensor light = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
        if (light != null) sensorManager.registerListener(sensorListener, light, SensorManager.SENSOR_DELAY_NORMAL);
    }

    private void stopSensors() {
        if (sensorManager != null && sensorListener != null)
            sensorManager.unregisterListener(sensorListener);
    }

    private void pollRumble() {
        if (!prefs.rumble()) return;
        float level = Native.rumbleLevel();
        long now = System.currentTimeMillis();
        if (level > 0.05f && now - lastRumbleMs >= 120) {
            lastRumbleMs = now;
            try {
                Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (v != null && v.hasVibrator()) {
                    int amp = Math.max(1, Math.min(255, Math.round(level * 255)));
                    Compat.vibrate(v, 45, amp);
                }
            } catch (Exception ignored) {}
        }
    }

    private void startAudio() {
        if (audio != null) return;
        try {
            int rate = 65536;
            int minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT);
            boolean lowLatency = prefs.opcion("audioLowLatency", false);
            AudioTrack track = Compat.audioTrack(rate,
                    lowLatency ? Math.max(minBuf, rate / 20) : Math.max(minBuf, rate / 5),
                    lowLatency);
            if (track == null || track.getState() != AudioTrack.STATE_INITIALIZED) {
                if (track != null) try { track.release(); } catch (Exception ignored) {}
                return; // sin sonido antes que cerrar el juego
            }
            audio = track;
            applyVolume();
            // Si el menú/pausa está abierto no suena hasta continuar (emuLoop reanuda).
            if (!paused && !lifecyclePaused) audio.play();
        } catch (Exception ignored) { audio = null; }
    }

    /** Volumen propio de este juego; no cambia el volumen del teléfono. */
    private void applyVolume() {
        if (audio == null || romFile == null) return;
        float gain = prefs.silencioJuego(romFile.getName())
                ? 0f : prefs.volumenJuego(romFile.getName()) / 100f;
        try { audio.setVolume(gain); } catch (Exception ignored) {}
    }

    private void showVolumeDialog(boolean wasPaused) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(10));
        TextView label = new TextView(this);
        label.setTextSize(16);
        int current = prefs.volumenJuego(romFile.getName());
        label.setText("Volumen de este juego: " + current + "%");
        box.addView(label);
        SeekBar bar = new SeekBar(this);
        bar.setContentDescription("Volumen de este juego");
        bar.setMinHeight(dp(52));
        bar.setMax(100);
        bar.setProgress(current);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seek, int progress, boolean fromUser) {
                label.setText("Volumen de este juego: " + progress + "%");
                prefs.set("vol:" + romFile.getName(), progress);
                if (progress > 0) prefs.set("mute:" + romFile.getName(), false);
                if (audio == null && prefs.sonido()) startAudio(); else applyVolume();
            }
            @Override public void onStartTrackingTouch(SeekBar seek) {}
            @Override public void onStopTrackingTouch(SeekBar seek) {}
        });
        box.addView(bar);
        CheckBox mute = new CheckBox(this);
        mute.setText("🔇 Silenciar este juego");
        mute.setTextSize(16);
        mute.setMinHeight(dp(52));
        mute.setChecked(prefs.silencioJuego(romFile.getName()));
        mute.setOnCheckedChangeListener((v, checked) -> {
            prefs.set("mute:" + romFile.getName(), checked);
            if (!checked && audio == null && prefs.sonido()) startAudio(); else applyVolume();
        });
        box.addView(mute);
        TextView note = new TextView(this);
        note.setText("Se guarda solo para «" + romFile.getName()
                + "». Los botones físicos siguen controlando el teléfono.");
        note.setTextSize(14);
        box.addView(note);
        new AlertDialog.Builder(this)
                .setTitle("🔊 Volumen del juego")
                .setView(box)
                .setPositiveButton("Listo", (d, w) -> paused = wasPaused)
                .setOnCancelListener(d -> paused = wasPaused)
                .show();
    }

    /** Pantalla externa/TV por HDMI o pantalla inalámbrica del sistema. */
    private void toggleTvPresentation(boolean wasPaused) {
        if (tvPresentation != null) {
            try { tvPresentation.dismiss(); } catch (Exception ignored) {}
            tvPresentation = null; tvScreen = null;
            toast("Pantalla externa apagada");
            paused = wasPaused;
            return;
        }
        DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        Display[] displays = dm == null ? new Display[0]
                : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        if (displays.length == 0) {
            new AlertDialog.Builder(this)
                    .setTitle("📺 Pantalla externa / TV")
                    .setMessage("Android no detecta una pantalla externa todavía.\n\n"
                            + "Conecta HDMI/USB-C o activa primero «Transmitir pantalla» / "
                            + "Smart View / Chromecast desde los ajustes rápidos del teléfono "
                            + "y vuelve a tocar esta opción: el juego saldrá en la tele y "
                            + "el teléfono queda como control.\n\n"
                            + "Orange GBA no incluye el SDK propietario de Chromecast; "
                            + "usa la pantalla externa oficial de Android.")
                    .setPositiveButton("Entendido", (d, w) -> paused = wasPaused)
                    .setOnCancelListener(d -> paused = wasPaused)
                    .show();
            return;
        }
        try {
            tvPresentation = new Presentation(this, displays[0]);
            FrameLayout frame = new FrameLayout(this);
            frame.setBackgroundColor(Color.BLACK);
            tvScreen = new ImageView(this);
            tvScreen.setScaleType(ImageView.ScaleType.FIT_CENTER);
            tvScreen.setContentDescription("Juego en pantalla externa");
            frame.addView(tvScreen, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            tvPresentation.setContentView(frame);
            tvPresentation.setOnDismissListener(d -> { tvPresentation = null; tvScreen = null; });
            tvPresentation.show();
            toast("📺 Juego en pantalla externa; teléfono como control");
        } catch (Exception e) {
            tvPresentation = null; tvScreen = null;
            toast("No se pudo abrir la pantalla externa");
        }
        paused = wasPaused;
    }

    private void updateTvPresentation() {
        if (tvPresentation == null || tvScreen == null) return;
        long now = System.currentTimeMillis();
        if (now - lastTvMs < 100) return;
        lastTvMs = now;
        Bitmap copy;
        synchronized (bitmapLock) {
            copy = bitmap == null ? null : bitmap.copy(Bitmap.Config.RGB_565, false);
        }
        if (copy != null) runOnUiThread(() -> {
            if (tvScreen != null) tvScreen.setImageBitmap(copy); else copy.recycle();
        });
    }

    private void emuLoop() {
        short[] audioBuf = new short[4096];
        long frameNs = 1_000_000_000L / 60;
        long next = System.nanoTime();
        boolean audioHeld = false;
        while (running) {
            if (paused || lifecyclePaused) {
                // Pausa de menú/doble toque también calla el búfer ya encolado:
                // antes seguía sonando ~1 s y al continuar se oía audio viejo.
                if (!audioHeld) {
                    audioHeld = true;
                    if (audio != null) try { audio.pause(); audio.flush(); } catch (Exception ignored) {}
                }
                try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                next = System.nanoTime();
                continue;
            }
            if (audioHeld) {
                audioHeld = false;
                if (audio != null) try { audio.play(); } catch (Exception ignored) {}
            }
            int wh;
            int audioCount = 0;
            synchronized (coreLock) {
                // Perfil de rendimiento: revisar cada 10 s basta; leer prefs
                // cada segundo en el hilo del núcleo solo gastaba batería.
                if (frameCounter % 600 == 0) cachedRendimiento = rendimientoActual();
                int framesThisTick = speed() >= 1 ? (int) speed() : 1;
                for (int i = 0; i < framesThisTick; i++) {
                    frameCounter++;
                    if (controls != null) controls.applyTurbo(frameCounter);
                    Native.runFrame();
                    if (++framesSinceRewind >= rewindIntervalFrames()) {
                        framesSinceRewind = 0;
                        byte[] state = Native.serialize();
                        if (state != null) {
                            rewindStates.addLast(state);
                            while (rewindStates.size() > (cachedRendimiento == 0 ? 20 : 10)) rewindStates.removeFirst();
                        }
                    }
                }
                // Copiar cuadro y audio bajo el candado: guardar/cargar estado,
                // reiniciar o trucos desde la UI no compiten con el núcleo.
                wh = Native.copyFrame(frameBuffer);
                if (audio != null && speed() == 1) {
                    audioCount = Native.drainAudio(audioBuf);
                } else {
                    // Avance rápido / sin sonido: vaciar para no acumular
                    int guard = 0;
                    while (Native.drainAudio(audioBuf) == audioBuf.length && ++guard < 8) { }
                }
            }
            int w = wh & 0xFFFF, h = (wh >> 16) & 0xFFFF;
            if (w > 0 && h > 0) {
                if (w != frameW || h != frameH) {
                    frameW = w; frameH = h;
                    runOnUiThread(() -> { lastLayoutW = 0; relayoutScreen(); });
                    bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
                }
                frameBuffer.rewind();
                frameBuffer.limit(w * h * 2);
                synchronized (bitmapLock) { bitmap.copyPixelsFromBuffer(frameBuffer); }
                if (recording && System.currentTimeMillis() - lastRecordMs >= 100) {
                    boolean full = false;
                    synchronized (recordFrames) {
                        if (recordFrames.size() < 100) {
                            lastRecordMs = System.currentTimeMillis();
                            synchronized (bitmapLock) {
                                recordFrames.add(bitmap.copy(Bitmap.Config.ARGB_8888, false));
                            }
                            full = recordFrames.size() >= 100;
                        }
                    }
                    if (full) finishRecording();
                }
                if (!uiPending) {
                    uiPending = true;
                    Bitmap scaled = presentationBitmap();
                    Bitmap toShow = scaled != null ? scaled : bitmap;
                    runOnUiThread(() -> {
                        uiPending = false;
                        updateTopButtons();
                        screen.setImageBitmap(toShow);
                        // Fondo ambiental: actualizar 1 vez/s basta y ahorra batería.
                        if (prefs.marco() == 1 && fillBackground != null && (++uiFrameCount % 60 == 0)) {
                            fillBackground.invalidate();
                        }
                    });
                }
            }
            updateTvPresentation();
            if (audio != null && audioCount > 0) audio.write(audioBuf, 0, audioCount);
            if (recording && recordingMp4 && audioCount > 0) appendGamePcm(audioBuf, audioCount);
            fpsFrames++;
            long fpsNow = System.nanoTime();
            if (fpsNow - fpsWindowStart >= 500_000_000L) {
                double fps = fpsFrames * 1_000_000_000.0 / Math.max(1, fpsNow - fpsWindowStart);
                frametimeMs = fps > 0 ? 1000.0 / fps : 0;
                fpsFrames = 0; fpsWindowStart = fpsNow;
                if (fpsView != null && prefs.opcion("showFps", false)) {
                    String label = String.format(java.util.Locale.ROOT, "%.1f FPS · %.1f ms", fps, frametimeMs);
                    runOnUiThread(() -> { if (!isTv()) fpsView.setVisibility(View.VISIBLE); fpsView.setText(label); });
                }
            }
            // Rumble: revisar cada 4 frames basta (mínimo 120 ms entre
            // vibraciones); menos JNI/prefs por frame = menos batería.
            if ((frameCounter & 3) == 0) pollRumble();
            next += (long) (frameNs / Math.min(1f, speed()));
            long sleep = next - System.nanoTime();
            if (sleep > 0) {
                try { Thread.sleep(sleep / 1_000_000, (int) (sleep % 1_000_000)); }
                catch (InterruptedException ignored) {}
            } else {
                next = System.nanoTime();
            }
        }
    }


    /**
     * v1.41: reescala el cuadro nativo ya dibujado a la resolución de
     * presentación elegida (480p/720p/1080p, bilineal) en un bitmap
     * reutilizado, sin asignar memoria por frame. En Original devuelve
     * null y se muestra el cuadro nativo tal cual (nearest / píxel
     * perfecto). Esto NO cambia el render interno del núcleo.
     */
    private Bitmap presentationBitmap() {
        int idx = cachedResolucion;
        if (idx <= 0 || bitmap == null || bitmap.isRecycled()) return null;
        int[] size = SafeLogic.presentationSize(frameW, frameH, Prefs.RESOLUCION_ALTO[idx]);
        if (size[0] <= 0 || size[1] <= 0) return null;
        synchronized (bitmapLock) {
            if (bitmap == null || bitmap.isRecycled()) return null;
            if (presentBitmap == null || presentBitmap.isRecycled()
                    || presentBitmap.getWidth() != size[0]
                    || presentBitmap.getHeight() != size[1]) {
                // No se recicla el anterior: la UI puede estar dibujándolo.
                presentBitmap = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.RGB_565);
                presentCanvas = new Canvas(presentBitmap);
            }
            presentDst.set(0, 0, size[0], size[1]);
            presentCanvas.drawBitmap(bitmap, null, presentDst, presentPaint);
            return presentBitmap;
        }
    }

    private void applyScaleType() {
        if (screen == null) return;
        int e = prefs.escalaPantalla();
        screen.setScaleType(e == 1 ? ImageView.ScaleType.FIT_XY :
                e == 2 ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
    }

    /**
     * Relleno estilo consola (como Pizza Boy): el espacio que sobra alrededor
     * del juego se llena con un fondo completo, no con dibujos flotantes.
     * El estilo ambiental usa la propia imagen del juego ampliada y oscurecida.
     */
    private void drawFill(Canvas canvas, Paint paint, int w, int h) {
        int marco = prefs.marco();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        if (marco == 0) {
            canvas.drawColor(Prefs.TEMA_FONDO[prefs.tema()]);
            return;
        }
        if (marco == 1 && bitmap != null && !bitmap.isRecycled()) {
            // Ambiental: misma escena del juego, recortada a pantalla completa,
            // suavizada por la ampliación y oscurecida para que el juego resalte.
            float scale = Math.max(w / (float) frameW, h / (float) frameH) * 1.12f;
            float dw = frameW * scale, dh = frameH * scale;
            RectF dst = new RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f);
            paint.setAlpha(255);
            synchronized (bitmapLock) {
                if (!bitmap.isRecycled()) canvas.drawBitmap(bitmap, null, dst, paint);
            }
            canvas.drawColor(0xA6000000);
            paint.setShader(new RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.72f,
                    0x00000000, 0xCC000000, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            return;
        }
        int top, bottom, accent;
        switch (marco) {
            case 2: top = 0xFF3A3F4A; bottom = 0xFF14171D; accent = 0xFFFF7A00; break; // Consola clásica
            case 3: top = 0xFF06121F; bottom = 0xFF02060C; accent = 0xFF00E5FF; break; // Neón oscuro
            case 4: top = 0xFF8A8D91; bottom = 0xFF55585C; accent = 0xFF2E2E2E; break; // Retro gris
            case 5: top = 0xFF7A2E00; bottom = 0xFF1A0D04; accent = 0xFFFFA726; break; // Degradado naranja
            case 6: top = 0xFF0D2B52; bottom = 0xFF04101F; accent = 0xFF42A5F5; break; // Degradado azul
            case 7: top = 0xFF2A1745; bottom = 0xFF0B1026; accent = 0xFFCE93D8; break; // Arcoíris suave
            case 8: top = 0xFFFF9E3D; bottom = 0xFF7A2E00; accent = 0xFFFFE0B2; break; // 3D cristal
            default: top = 0xFF241407; bottom = 0xFF0D0703; accent = 0xFFFF7A00; break;
        }
        paint.setShader(new LinearGradient(0, 0, 0, h, top, bottom, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        if (marco == 7) {
            int[] cols = {0x33FF3B30, 0x33FF9500, 0x33FFCC00, 0x3334C759, 0x330A84FF, 0x33BF5AF2};
            float band = h / (float) cols.length;
            for (int i = 0; i < cols.length; i++) {
                paint.setColor(cols[i]);
                canvas.drawRect(0, i * band, w, (i + 1) * band, paint);
            }
        }
        // Textura sutil de puntos, como carcasa de consola; nada flotante.
        paint.setColor(0x14FFFFFF);
        int step = Math.max(dp(18), 12);
        float r = Math.max(1.2f, dp(1));
        for (int y = step / 2; y < h; y += step) {
            for (int x = step / 2; x < w; x += step) canvas.drawCircle(x, y, r, paint);
        }
        // Viñeta para dar profundidad al relleno.
        paint.setShader(new RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.75f,
                0x00000000, 0x99000000, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        // Línea de acento superior/inferior, integrada al fondo.
        paint.setColor(accent);
        paint.setAlpha(170);
        canvas.drawRect(0, 0, w, Math.max(2, dp(2)), paint);
        canvas.drawRect(0, h - Math.max(2, dp(2)), w, h, paint);
        paint.setAlpha(255);
    }

    /** Carcasa tipo GBA SP para el modo vertical: tapa, bisagra y cuerpo. */
    private void drawSpShell(Canvas canvas, Paint paint, int w, int h) {
        RectF game = gameRect(w, h);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        // Tapa superior alrededor de la pantalla
        paint.setColor(0xE61B1B20);
        canvas.drawRoundRect(dp(10), dp(52), w - dp(10), game.bottom + dp(22), dp(24), dp(24), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2, dp(2)));
        paint.setColor(0xCCFF7A00);
        canvas.drawRoundRect(dp(10), dp(52), w - dp(10), game.bottom + dp(22), dp(24), dp(24), paint);
        // Bisagra
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF2C2C34);
        float hingeY = game.bottom + dp(30);
        canvas.drawRoundRect(dp(28), hingeY, w - dp(28), hingeY + dp(18), dp(9), dp(9), paint);
        paint.setColor(0xFFFF7A00);
        canvas.drawCircle(w / 2f, hingeY + dp(9), Math.max(3, dp(4)), paint);
        // Cuerpo inferior donde viven los controles
        paint.setShader(new LinearGradient(0, hingeY, 0, h, 0xE62A2A32, 0xE6121218, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(dp(10), hingeY + dp(24), w - dp(10), h - dp(12), dp(28), dp(28), paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0x66FF7A00);
        canvas.drawRoundRect(dp(10), hingeY + dp(24), w - dp(10), h - dp(12), dp(28), dp(28), paint);
        // Bocina: puntitos en esquina inferior, como la SP
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x55FFFFFF);
        for (int row = 0; row < 4; row++)
            for (int col = 0; col < 4; col++)
                canvas.drawCircle(w - dp(58) + col * dp(10), h - dp(58) + row * dp(10), Math.max(1.5f, dp(2)), paint);
        // Nombre propio, sin marca de Nintendo
        paint.setColor(0xCCFFFFFF);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        paint.setTextSize(dp(15));
        canvas.drawText("ORANGE SP", w / 2f, hingeY + dp(52), paint);
        paint.setTextAlign(Paint.Align.LEFT);
    }

    /**
     * Carcasa horizontal estilo consola clásica (como el relleno de Pizza Boy):
     * cuerpo completo, paneles laterales para los controles, bisel de pantalla,
     * bocina, LED y marca propia. Se dibuja sobre el relleno elegido, así el
     * fondo ambiental sigue viéndose a través de los paneles translúcidos.
     */
    private void drawHorizontalShell(Canvas canvas, Paint paint, int w, int h) {
        int style = prefs.carcasaHorizontal();
        if (style >= Prefs.CARCASAS_HORIZONTAL.length - 1) return;
        RectF game = horizontalGameRect(w, h);
        int bodyTop, bodyBottom, panel, accent, label;
        switch (style) {
            case 1: bodyTop = 0xE64B2E83; bodyBottom = 0xE61D1038; panel = 0xCC3A2166; accent = 0xFFFFC400; label = 0xFFFFFFFF; break;
            case 2: bodyTop = 0xE60A1626; bodyBottom = 0xE602060C; panel = 0xCC0D2238; accent = 0xFF00E5FF; label = 0xFFB3E5FC; break;
            case 3: bodyTop = 0xE6B8BABD; bodyBottom = 0xE66E7074; panel = 0xCC9A9CA0; accent = 0xFF263238; label = 0xFF263238; break;
            case 4: bodyTop = 0xBFE3F2FD; bodyBottom = 0xBF7FB2D9; panel = 0xA6BBDEFB; accent = 0xFF0277BD; label = 0xFF01466B; break;
            case 5: bodyTop = 0xF2FF9E3D; bodyBottom = 0xF2B34700; panel = 0xE6E65100; accent = 0xFFFFE0B2; label = 0xFFFFFFFF; break; // 3D Orange cristal
            case 6: bodyTop = 0xF21C2733; bodyBottom = 0xF2050A10; panel = 0xE6111B26; accent = 0xFF00E5FF; label = 0xFFB3E5FC; break; // 3D Neón carbono
            case 7: bodyTop = 0xF2F3E5C3; bodyBottom = 0xF2C9B083; panel = 0xE6E7D3A8; accent = 0xFF8D6E63; label = 0xFF4E342E; break; // 3D Retro crema
            default: bodyTop = 0xE63A2412; bodyBottom = 0xE6140B05; panel = 0xCC2A1A0D; accent = 0xFFFF7A00; label = 0xFFFFCC80; break;
        }
        boolean skin3d = style >= 5 && style <= 7;
        if (skin3d) {
            // Sombra proyectada del cuerpo: capas desplazadas hacia abajo.
            paint.setStyle(Paint.Style.FILL);
            for (int i = 5; i >= 1; i--) {
                paint.setColor(0x18000000);
                canvas.drawRoundRect(dp(6), dp(6) + i * dp(2), w - dp(6), h - dp(6) + i * dp(2),
                        dp(30), dp(30), paint);
            }
        }
        paint.setShader(new LinearGradient(0, 0, 0, h, bodyTop, bodyBottom, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(dp(6), dp(6), w - dp(6), h - dp(6), dp(30), dp(30), paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2, dp(2)));
        paint.setColor(accent); paint.setAlpha(190);
        canvas.drawRoundRect(dp(6), dp(6), w - dp(6), h - dp(6), dp(30), dp(30), paint);
        paint.setAlpha(255);

        float side = horizontalSideWidth(w);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(panel);
        canvas.drawRoundRect(dp(14), dp(16), side - dp(8), h - dp(16), dp(24), dp(24), paint);
        canvas.drawRoundRect(w - side + dp(8), dp(16), w - dp(14), h - dp(16), dp(24), dp(24), paint);
        // Agarre: líneas diagonales sutiles en los paneles, integradas a la carcasa.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1, dp(2)));
        paint.setColor(accent); paint.setAlpha(55);
        for (int i = 0; i < 7; i++) {
            float y = h * 0.34f + i * dp(13);
            canvas.drawLine(dp(24), y, side - dp(28), y - dp(18), paint);
            canvas.drawLine(w - side + dp(28), y - dp(18), w - dp(24), y, paint);
        }
        paint.setAlpha(255);

        // Bisel de pantalla alrededor del área real del juego.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(style == 3 ? 0xFF20242A : 0xE6050508);
        float bezel = dp(13);
        canvas.drawRoundRect(game.left - bezel, game.top - bezel, game.right + bezel, game.bottom + bezel,
                dp(18), dp(18), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2, dp(2)));
        paint.setColor(accent); paint.setAlpha(220);
        canvas.drawRoundRect(game.left - bezel, game.top - bezel, game.right + bezel, game.bottom + bezel,
                dp(18), dp(18), paint);
        paint.setAlpha(255);

        if (skin3d) {
            // Biselado 3D: luz arriba/izquierda, sombra abajo/derecha,
            // brillo diagonal de cristal y paneles con relieve.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2, dp(3)));
            paint.setColor(0x66FFFFFF);
            canvas.drawArc(dp(8), dp(8), w - dp(8), h - dp(8), 150, 150, false, paint);
            paint.setColor(0x55000000);
            canvas.drawArc(dp(8), dp(8), w - dp(8), h - dp(8), -30, 150, false, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, 0, w, h,
                    new int[]{0x38FFFFFF, 0x00FFFFFF, 0x14FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.38f, 0.55f, 0.8f}, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(dp(6), dp(6), w - dp(6), h - dp(6), dp(30), dp(30), paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1, dp(2)));
            paint.setColor(0x44FFFFFF);
            canvas.drawRoundRect(dp(16), dp(18), side - dp(10), h - dp(18), dp(22), dp(22), paint);
            canvas.drawRoundRect(w - side + dp(10), dp(18), w - dp(16), h - dp(18), dp(22), dp(22), paint);
            paint.setColor(0x44000000);
            canvas.drawRoundRect(dp(13), dp(15), side - dp(7), h - dp(15), dp(24), dp(24), paint);
            canvas.drawRoundRect(w - side + dp(7), dp(15), w - dp(13), h - dp(15), dp(24), dp(24), paint);
            // Bisel de pantalla elevado: marco exterior claro + interior oscuro.
            paint.setColor(0x55FFFFFF);
            canvas.drawRoundRect(game.left - bezel - dp(3), game.top - bezel - dp(3),
                    game.right + bezel + dp(3), game.bottom + bezel + dp(3), dp(20), dp(20), paint);
            paint.setColor(0x66000000);
            canvas.drawRoundRect(game.left - dp(3), game.top - dp(3),
                    game.right + dp(3), game.bottom + dp(3), dp(12), dp(12), paint);
            // Rejilla de bocina con agujeros (panel derecho abajo).
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x55000000);
            for (int row = 0; row < 4; row++)
                for (int col = 0; col < 6; col++)
                    canvas.drawCircle(w - side + dp(34) + col * dp(11),
                            h - dp(96) + row * dp(11), Math.max(1.5f, dp(2)), paint);
            paint.setColor(0x33FFFFFF);
            for (int row = 0; row < 4; row++)
                for (int col = 0; col < 6; col++)
                    canvas.drawCircle(w - side + dp(33) + col * dp(11),
                            h - dp(97) + row * dp(11), Math.max(1f, dp(1)), paint);
        }

        // LED de encendido y tornillos de carcasa.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF00E676);
        canvas.drawCircle(side - dp(28), dp(34), Math.max(3, dp(4)), paint);
        paint.setColor(0x66FFFFFF);
        float[][] screws = {{dp(24), dp(28)}, {w - dp(24), dp(28)}, {dp(24), h - dp(28)}, {w - dp(24), h - dp(28)}};
        for (float[] screw : screws) canvas.drawCircle(screw[0], screw[1], Math.max(2, dp(3)), paint);
        if (skin3d) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1, dp(1)));
            paint.setColor(0x88000000);
            for (float[] screw : screws) {
                canvas.drawLine(screw[0] - dp(3), screw[1], screw[0] + dp(3), screw[1], paint);
                canvas.drawLine(screw[0], screw[1] - dp(3), screw[0], screw[1] + dp(3), paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }

        // Bocina: ranuras en la parte baja de ambos paneles.
        paint.setColor(label); paint.setAlpha(120);
        for (int i = 0; i < 4; i++) {
            float y = h - dp(58) + i * dp(9);
            canvas.drawRoundRect(dp(34), y, dp(34) + dp(42), y + dp(3), dp(2), dp(2), paint);
            canvas.drawRoundRect(w - dp(76), y, w - dp(34), y + dp(3), dp(2), dp(2), paint);
        }
        paint.setAlpha(255);

        // Marca propia arriba y abajo del bisel, sin marcas de Nintendo.
        paint.setColor(label);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        paint.setTextSize(dp(13));
        canvas.drawText("ORANGE", w / 2f, Math.max(dp(20), game.top - dp(20)), paint);
        paint.setTextSize(dp(11));
        canvas.drawText("PORTABLE COLOR", w / 2f, Math.min(h - dp(10), game.bottom + dp(28)), paint);
        paint.setTextAlign(Paint.Align.LEFT);
    }

    private float integerScale(float scale) {
        if (!prefs.opcion("escaladoEntero", false)) return scale;
        return Math.max(1f, (float) Math.floor(scale));
    }

    private float horizontalSideWidth(int w) {
        return Math.max(dp(92), Math.min(dp(210), w * 0.20f));
    }

    private RectF horizontalGameRect(int w, int h) {
        float side = horizontalSideWidth(w);
        float availW = Math.max(dp(120), w - side * 2);
        float availH = Math.max(dp(100), h - dp(58));
        float dw, dh;
        if (prefs.escalaPantalla() != 0 || frameW <= 0 || frameH <= 0) {
            dw = availW; dh = availH;
        } else {
            float scale = integerScale(Math.min(availW / frameW, availH / frameH));
            dw = frameW * scale; dh = frameH * scale;
        }
        float left = (w - dw) / 2f;
        float top = Math.max(dp(26), (h - dh) / 2f);
        return new RectF(left, top, left + dw, top + dh);
    }

    /** Borde fino alrededor del área real del juego, sin adornos flotantes. */
    private void drawFrame(Canvas canvas, Paint paint, int w, int h) {
        int marco = prefs.marco();
        if (marco <= 0) return;
        RectF game = gameRect(w, h);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2, dp(2)));
        paint.setColor(marco == 3 ? 0xCC00E5FF : marco == 4 ? 0xCC212121 : 0xCCFF7A00);
        canvas.drawRoundRect(game.left, game.top, game.right, game.bottom, dp(10), dp(10), paint);
        paint.setStrokeWidth(Math.max(1, dp(1)));
        paint.setColor(0x66000000);
        float inset = dp(3);
        canvas.drawRoundRect(game.left - inset, game.top - inset, game.right + inset, game.bottom + inset,
                dp(13), dp(13), paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private RectF gameRect(int w, int h) {
        if (isTv()) {
            // TV automático: pantalla completa, proporción real, fondo negro.
            // Sin carcasa, skins, colores de marco ni paneles laterales.
            if (frameW <= 0 || frameH <= 0) return new RectF(0, 0, w, h);
            float scale = Math.min(w / (float) frameW, h / (float) frameH);
            float dw = frameW * scale, dh = frameH * scale;
            return new RectF((w - dw) / 2f, (h - dh) / 2f,
                    (w + dw) / 2f, (h + dh) / 2f);
        }
        if (h >= w) {
            // Bajo los botones ↶/☰ (48dp + margen): el marco ya no queda tapado.
            float top = dp(68);
            float maxW = w - dp(36);
            float maxH = Math.max(dp(120), h * 0.42f - top);
            float scale = integerScale(Math.min(maxW / Math.max(1, frameW), maxH / Math.max(1, frameH)));
            float gameW = frameW * scale, gameH = frameH * scale;
            return new RectF((w - gameW) / 2f, top, (w + gameW) / 2f, top + gameH);
        }
        if (prefs.carcasaHorizontal() < Prefs.CARCASAS_HORIZONTAL.length - 1) return horizontalGameRect(w, h);
        if (prefs.escalaPantalla() != 0 || frameW <= 0 || frameH <= 0) return new RectF(0, 0, w, h);
        float scale = integerScale(Math.min(w / (float) frameW, h / (float) frameH));
        float dw = frameW * scale, dh = frameH * scale;
        return new RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f);
    }

    private void applyScreenFilter() {
        if (screen == null) return;
        int filter = prefs.filtroPantalla();
        applyScaleType();
        if (filter == 4 || filter == 9) {
            ColorMatrix matrix = new ColorMatrix();
            matrix.setSaturation(filter == 9 ? 1.55f : 1.35f);
            screen.setColorFilter(new ColorMatrixColorFilter(matrix));
        } else screen.setColorFilter(null);
        // Píxel perfecto: sin suavizado al escalar. Suave o resolución de
        // presentación 480p/720p/1080p: con suavizado bilineal también en
        // el último paso a pantalla, para que no reaparezca el dentado.
        cachedResolucion = prefs.resolucionPresentacion();
        Paint layerPaint = new Paint();
        if (filter == 1 || cachedResolucion > 0) layerPaint.setFlags(Paint.FILTER_BITMAP_FLAG);
        screen.setLayerType(View.LAYER_TYPE_HARDWARE, layerPaint);
        if (filterOverlay != null) filterOverlay.invalidate();
    }

    private int rewindIntervalFrames() {
        return cachedRendimiento == 1 ? 60 : cachedRendimiento == 2 ? 120 : 30;
    }

    private void rewindSeconds(int seconds) {
        synchronized (coreLock) {
            int steps = Math.min(Math.max(1, seconds * 60 / rewindIntervalFrames()),
                    rewindStates.size());
            byte[] target = null;
            for (int i = 0; i < steps; i++) target = rewindStates.pollLast();
            if (target != null && Native.unserialize(target)) toast("Rebobinado " + seconds + " s");
            else toast("Aún no hay rebobinado disponible");
        }
    }

    private String cheatKey() { return "cheats:" + romFile.getName(); }

    private void applyCheats() {
        synchronized (coreLock) {
            Native.resetCheats();
            String text = prefs.texto(cheatKey(), "");
            int index = 0;
            for (String line : text.split("\n")) {
                String code = line.trim();
                if (code.isEmpty() || code.startsWith("!off ")) continue;
                int sep = code.indexOf("::");
                if (sep >= 0) code = code.substring(sep + 2).trim();
                if (!code.isEmpty()) Native.setCheat(index++, true, code);
            }
        }
    }

    private void showCheats(boolean wasPaused) {
        String text = prefs.texto(cheatKey(), "");
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String line : text.split("\n")) if (!line.trim().isEmpty()) lines.add(line.trim());
        if (lines.isEmpty()) { editCheats(wasPaused); return; }
        String[] labels = new String[lines.size()];
        boolean[] checked = new boolean[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            checked[i] = !lines.get(i).startsWith("!off ");
            String raw = checked[i] ? lines.get(i) : lines.get(i).substring(5);
            int sep = raw.indexOf("::");
            labels[i] = sep >= 0 ? raw.substring(0, sep).trim() : raw;
        }
        new AlertDialog.Builder(this).setTitle("Trucos (toca para activar/desactivar)")
                .setMultiChoiceItems(labels, checked, (d, w, isChecked) -> checked[w] = isChecked)
                .setPositiveButton("Aplicar", (d, w) -> {
                    StringBuilder out = new StringBuilder();
                    for (int i = 0; i < lines.size(); i++) {
                        String raw = lines.get(i).startsWith("!off ")
                                ? lines.get(i).substring(5) : lines.get(i);
                        out.append(checked[i] ? raw : "!off " + raw).append("\n");
                    }
                    prefs.set(cheatKey(), out.toString());
                    applyCheats(); toast("Trucos aplicados"); paused = wasPaused;
                })
                .setNeutralButton("Editar códigos", (d, w) -> editCheats(wasPaused))
                .setNegativeButton("Cancelar", (d, w) -> paused = wasPaused)
                .setOnCancelListener(d -> paused = wasPaused).show();
    }

    private void editCheats(boolean wasPaused) {
        EditText input = new EditText(this);
        input.setHint("Nombre :: código por línea · !off al inicio = desactivado");
        input.setMinLines(5);
        input.setPadding(dp(20), dp(12), dp(20), dp(12));
        // Sin quitar "!off ": antes editar reactivaba todos los trucos
        // desactivados al guardar.
        input.setText(prefs.texto(cheatKey(), ""));
        new AlertDialog.Builder(this).setTitle("Editar trucos").setView(input)
                .setPositiveButton("Guardar", (d, w) -> {
                    prefs.set(cheatKey(), input.getText().toString());
                    applyCheats(); toast("Trucos guardados"); paused = wasPaused;
                })
                .setNeutralButton("Quitar todos", (d, w) -> {
                    prefs.set(cheatKey(), ""); applyCheats(); paused = wasPaused;
                })
                .setNegativeButton("Cancelar", (d, w) -> paused = wasPaused)
                .setOnCancelListener(d -> paused = wasPaused).show();
    }

    private void toggleRecording(boolean wasPaused) {
        if (recording) { finishRecording(); paused = wasPaused; return; }
        synchronized (recordFrames) { recordFrames.clear(); }
        recording = true; recordingMp4 = false; lastRecordMs = 0;
        toast("Grabando GIF (máx. 10 s); abre ☰ para detener");
        paused = false;
    }

    private void toggleRecordingMp4(boolean wasPaused) {
        if (recording) { finishRecording(); paused = wasPaused; return; }
        synchronized (recordFrames) { recordFrames.clear(); }
        synchronized (recordGamePcm) { recordGamePcm.reset(); }
        synchronized (recordMicPcm) { recordMicPcm.reset(); }
        recording = true; recordingMp4 = true; lastRecordMs = 0;
        if (prefs.opcion("mp4Mic", false)) startMicRecording();
        toast(prefs.opcion("mp4Mic", false) ? "Grabando MP4 con micrófono + juego (máx. 10 s)" : "Grabando MP4 con audio del juego (máx. 10 s)");
        paused = false;
    }
    private void appendGamePcm(short[] buf, int count) {
        // 65536 Hz estéreo -> 44100 Hz estéreo por vecino más cercano.
        int frames = count / 2; int outFrames = (int) (frames * 44100L / 65536L);
        synchronized (recordGamePcm) {
            for (int i = 0; i < outFrames; i++) {
                int src = Math.min(frames - 1, (int) (i * 65536L / 44100L));
                short l = buf[src * 2], r = buf[src * 2 + 1];
                recordGamePcm.write(l & 0xFF); recordGamePcm.write((l >> 8) & 0xFF);
                recordGamePcm.write(r & 0xFF); recordGamePcm.write((r >> 8) & 0xFF);
            }
        }
    }
    private void startMicRecording() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 88);
            toast("Permite micrófono para grabar tu voz; esta vez va solo audio del juego");
            return;
        }
        try {
            int min = android.media.AudioRecord.getMinBufferSize(44100, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            micRecord = new android.media.AudioRecord(android.media.MediaRecorder.AudioSource.MIC, 44100,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 8192));
            if (micRecord.getState() != android.media.AudioRecord.STATE_INITIALIZED) { micRecord.release(); micRecord = null; return; }
            micRecording = true; micRecord.startRecording();
            new Thread(() -> {
                byte[] buf = new byte[4096];
                while (micRecording && micRecord != null) {
                    int n = micRecord.read(buf, 0, buf.length);
                    if (n > 0) synchronized (recordMicPcm) { recordMicPcm.write(buf, 0, n); }
                }
            }, "orange-mic").start();
        } catch (Exception ignored) { micRecording = false; }
    }
    private void stopMicRecording() {
        micRecording = false;
        if (micRecord != null) { try { micRecord.stop(); } catch (Exception ignored) {} try { micRecord.release(); } catch (Exception ignored) {} micRecord = null; }
    }
    private byte[] mixedRecordPcm() {
        byte[] game, mic;
        synchronized (recordGamePcm) { game = recordGamePcm.toByteArray(); }
        synchronized (recordMicPcm) { mic = recordMicPcm.toByteArray(); }
        int frames = Math.max(game.length / 4, mic.length / 2);
        byte[] out = new byte[frames * 4];
        for (int i = 0; i < frames; i++) {
            int gl = 0, gr = 0, m = 0;
            if (i * 4 + 3 < game.length) { gl = (short) ((game[i*4] & 0xFF) | (game[i*4+1] << 8)); gr = (short) ((game[i*4+2] & 0xFF) | (game[i*4+3] << 8)); }
            if (i * 2 + 1 < mic.length) m = (short) ((mic[i*2] & 0xFF) | (mic[i*2+1] << 8));
            int l = Math.max(-32768, Math.min(32767, gl + m));
            int r = Math.max(-32768, Math.min(32767, gr + m));
            out[i*4] = (byte) l; out[i*4+1] = (byte) (l >> 8); out[i*4+2] = (byte) r; out[i*4+3] = (byte) (r >> 8);
        }
        return out;
    }

    private void finishRecording() {
        java.util.List<Bitmap> frames;
        synchronized (recordFrames) {
            if (!recording && recordFrames.isEmpty()) return;
            recording = false;
            frames = new java.util.ArrayList<>(recordFrames);
            recordFrames.clear();
        }
        if (frames.size() < 2) {
            for (Bitmap f : frames) f.recycle();
            toast("Grabación muy corta"); return;
        }
        boolean mp4 = recordingMp4; recordingMp4 = false; stopMicRecording();
        byte[] recordPcm = mp4 ? mixedRecordPcm() : new byte[0];
        new Thread(() -> {
            boolean ok = false;
            try {
                if (mp4) {
                    File tmp = new File(getCacheDir(), "OrangeGBA-" + System.currentTimeMillis() + ".mp4");
                    ok = Mp4Encoder.encodeWithAudio(frames, 10, recordPcm, 44100, tmp);
                    if (ok && Build.VERSION.SDK_INT >= 29) {
                        ContentValues values = new ContentValues();
                        values.put(MediaStore.Video.Media.DISPLAY_NAME, tmp.getName());
                        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                        values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/OrangeGBA");
                        Uri uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
                        ok = false;
                        if (uri != null) try (OutputStream out = getContentResolver().openOutputStream(uri);
                                FileInputStream in = new FileInputStream(tmp)) {
                            byte[] buf = new byte[65536]; int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                            ok = true;
                        }
                    }
                    if (ok && Build.VERSION.SDK_INT < 29) {
                        // Android 7-9: carpeta propia en Películas, sin permiso extra.
                        File dir = new File(getExternalFilesDir(
                                Environment.DIRECTORY_MOVIES), "OrangeGBA");
                        dir.mkdirs();
                        ok = false;
                        try (FileOutputStream out = new FileOutputStream(
                                new File(dir, tmp.getName()));
                             FileInputStream in = new FileInputStream(tmp)) {
                            byte[] buf = new byte[65536]; int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                            ok = true;
                        }
                    }
                    tmp.delete();
                    for (Bitmap f : frames) f.recycle();
                    boolean doneMp4 = ok;
                    runOnUiThread(() -> toast(doneMp4 ? "MP4 guardado en Películas/OrangeGBA" : "No se pudo guardar el MP4"));
                    return;
                }
                java.io.ByteArrayOutputStream gif = new java.io.ByteArrayOutputStream();
                GifEncoder.encode(frames, 100, gif);
                String name = "OrangeGBA-" + System.currentTimeMillis() + ".gif";
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/gif");
                    values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/OrangeGBA");
                    Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (uri != null) try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        out.write(gif.toByteArray()); ok = true;
                    }
                } else {
                    File dir = new File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), "OrangeGBA");
                    dir.mkdirs();
                    try (FileOutputStream out = new FileOutputStream(new File(dir, name))) {
                        out.write(gif.toByteArray()); ok = true;
                    }
                }
            } catch (Exception ignored) {}
            for (Bitmap f : frames) f.recycle();
            boolean done = ok;
            runOnUiThread(() -> toast(done ? "GIF guardado en Imágenes/OrangeGBA" : "No se pudo guardar el GIF"));
        }).start();
    }

    private void screenshot(boolean wasPaused) { screenshot(wasPaused, false); }
    private void screenshot(boolean wasPaused, boolean share) {
        Bitmap shot;
        synchronized (bitmapLock) { shot = bitmap == null ? null : bitmap.copy(Bitmap.Config.ARGB_8888, false); }
        if (shot == null) { toast("Sin imagen todavía"); paused = wasPaused; return; }
        new Thread(() -> {
            boolean ok = false;
            Uri savedUri = null;
            String name = "OrangeGBA-" + System.currentTimeMillis() + ".png";
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/OrangeGBA");
                    Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (uri != null) try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        ok = shot.compress(Bitmap.CompressFormat.PNG, 100, out);
                        if (ok) savedUri = uri;
                    }
                } else {
                    File dir = new File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), "OrangeGBA");
                    dir.mkdirs();
                    File outFile = new File(dir, name);
                    try (FileOutputStream out = new FileOutputStream(outFile)) {
                        ok = shot.compress(Bitmap.CompressFormat.PNG, 100, out);
                    }
                }
            } catch (Exception ignored) {}
            shot.recycle();
            boolean done = ok;
            Uri uriFinal = savedUri;
            runOnUiThread(() -> {
                toast(done ? "Captura guardada en Imágenes/OrangeGBA" : "No se pudo guardar captura");
                paused = wasPaused;
                if (done && share && uriFinal != null) {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("image/png");
                    send.putExtra(Intent.EXTRA_STREAM, uriFinal);
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { startActivity(Intent.createChooser(send, "Compartir captura")); }
                    catch (Exception ignored) {}
                }
            });
        }).start();
    }

    /** Lee un archivo completo; read() suelto puede devolver menos bytes. */
    private static byte[] readFully(File f) {
        if (f == null || !f.exists() || f.length() <= 0 || f.length() > 64L * 1024 * 1024)
            return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] data = new byte[(int) f.length()];
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n < 0) break;
                off += n;
            }
            return off == data.length ? data : null;
        } catch (Exception e) { return null; }
    }

    /** Escribe vía archivo temporal + renombrado: un cierre a mitad no corrompe el anterior. */
    private static boolean writeAtomic(File dst, byte[] data) {
        File tmp = new File(dst.getAbsolutePath() + ".tmp");
        try {
            if (dst.getParentFile() != null) dst.getParentFile().mkdirs();
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(data);
                out.getFD().sync();
            }
            if (tmp.renameTo(dst)) return true;
            // Sin copiar encima (eso destruía el anterior si fallaba a mitad):
            // apartar el viejo, mover el nuevo y restaurar si algo sale mal.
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

    private boolean persistSave() {
        try {
            byte[] data;
            synchronized (coreLock) { data = Native.getSaveRam(); }
            return data != null && data.length > 0 && writeAtomic(saveFile, data);
        } catch (Exception ignored) { return false; }
    }

    private File stateFile(int slot) {
        File dir = new File(getFilesDir(), "states"); dir.mkdirs();
        return new File(dir, romFile.getName() + ".state" + slot);
    }

    private boolean isGbGame() {
        String n = romFile.getName().toLowerCase(java.util.Locale.ROOT);
        return n.endsWith(".gb") || n.endsWith(".gbc") || n.endsWith(".sgb");
    }

    private File autoStateFile() {
        File dir = new File(getFilesDir(), "states"); dir.mkdirs();
        return new File(dir, romFile.getName() + ".autostate");
    }

    /** Guarda el estado automático (al salir, cerrar o pasar a segundo plano). */
    private boolean saveAutoState() {
        if (!coreReady || !prefs.estadoAutomatico()) return false;
        try {
            byte[] data;
            synchronized (coreLock) { data = Native.serialize(); }
            return data != null && data.length > 0 && writeAtomic(autoStateFile(), data);
        } catch (Exception ignored) { return false; }
    }

    /** Carga el estado automático al abrir; si no es compatible, arranca normal con la partida .sav. */
    private boolean loadAutoState() {
        byte[] data = readFully(autoStateFile());
        if (data == null) return false;
        synchronized (coreLock) { return Native.unserialize(data); }
    }

    /** Editor de controles: mover/redimensionar sin recortes, opacidad, perfiles y restablecer. */
    private void showControlsDialog(boolean wasPaused) {
        paused = true;
        int ocultos = controls != null ? controls.hiddenCount() : 0;
        if (prefs.oculto("captura")) ocultos++;
        String[] opts = {
                "✋ Mover y redimensionar botones",
                "👁 Ocultar / mostrar botón por botón"
                        + (ocultos > 0 ? " (" + ocultos + (ocultos == 1 ? " oculto)" : " ocultos)") : ""),
                "🔘 Tamaño de todos: " + Prefs.TAMANOS_BOTONES[prefs.tamanoPreset()],
                "🌫 Opacidad: " + prefs.opacidad() + "%",
                "🎨 Estilo: " + Prefs.ESTILOS_BOTON[prefs.estiloBoton()],
                "🌈 Color: " + Prefs.COLORES_BOTON[prefs.colorBoton()],
                "⬢ Forma: " + Prefs.FORMAS_BOTON[prefs.formaBoton()],
                "🕹 Palanca analógica: " + Prefs.PALANCA[prefs.palanca()],
                "👤 Perfil por juego: " + (prefs.perfilPorJuego() ? "Activado" : "Desactivado")
                        + " · orientación: " + (isVertical() ? "vertical" : "horizontal"),
                "↺ Restablecer controles de esta orientación",
                "🗑 Restablecer todos los controles"};
        new AlertDialog.Builder(this)
                .setTitle("Controles táctiles")
                .setItems(opts, (d, w) -> {
                    switch (w) {
                        case 0:
                            pausedBeforeEdit = wasPaused;
                            if (controls != null) controls.setEditMode(true);
                            toast("Toca un botón para ocultarlo/mostrarlo · arrastra para mover · pellizca para su tamaño · ☰ para terminar");
                            paused = true;
                            break;
                        case 1:
                            showHideButtonsDialog(wasPaused);
                            break;
                        case 2:
                            new AlertDialog.Builder(this).setTitle("Tamaño de todos los botones")
                                    .setSingleChoiceItems(Prefs.TAMANOS_BOTONES, prefs.tamanoPreset(),
                                            (dd, ww) -> {
                                                prefs.set("tamano", Prefs.TAMANO_BOTONES_VALOR[ww]);
                                                if (controls != null) { controls.clampAll(); controls.invalidate(); }
                                                dd.dismiss(); showControlsDialog(wasPaused);
                                            })
                                    .setOnCancelListener(dd -> showControlsDialog(wasPaused)).show();
                            break;
                        case 3: {
                            String[] vals = {"20%", "35%", "50%", "70%", "85%", "100%"};
                            int[] nums = {20, 35, 50, 70, 85, 100};
                            int sel = 4;
                            for (int i = 0; i < nums.length; i++)
                                if (Math.abs(nums[i] - prefs.opacidad()) < Math.abs(nums[sel] - prefs.opacidad())) sel = i;
                            new AlertDialog.Builder(this).setTitle("Opacidad de botones")
                                    .setSingleChoiceItems(vals, sel,
                                            (dd, ww) -> {
                                                prefs.set("opacidad", nums[ww]);
                                                if (controls != null) controls.invalidate();
                                                dd.dismiss(); showControlsDialog(wasPaused);
                                            })
                                    .setOnCancelListener(dd -> showControlsDialog(wasPaused)).show();
                            break;
                        }
                        case 4:
                            new AlertDialog.Builder(this).setTitle("Estilo de botones")
                                    .setSingleChoiceItems(Prefs.ESTILOS_BOTON, prefs.estiloBoton(),
                                            (dd, ww) -> { prefs.set("estiloBoton", ww); if (controls != null) controls.invalidate(); dd.dismiss(); showControlsDialog(wasPaused); })
                                    .setOnCancelListener(dd -> showControlsDialog(wasPaused)).show();
                            break;
                        case 5:
                            new AlertDialog.Builder(this).setTitle("Color de botones")
                                    .setSingleChoiceItems(Prefs.COLORES_BOTON, prefs.colorBoton(),
                                            (dd, ww) -> { prefs.set("colorBoton", ww); if (controls != null) controls.invalidate(); dd.dismiss(); showControlsDialog(wasPaused); })
                                    .setOnCancelListener(dd -> showControlsDialog(wasPaused)).show();
                            break;
                        case 6:
                            new AlertDialog.Builder(this).setTitle("Forma de botones")
                                    .setSingleChoiceItems(Prefs.FORMAS_BOTON, prefs.formaBoton(),
                                            (dd, ww) -> { prefs.set("formaBoton", ww); if (controls != null) controls.invalidate(); dd.dismiss(); showControlsDialog(wasPaused); })
                                    .setOnCancelListener(dd -> showControlsDialog(wasPaused)).show();
                            break;
                        case 7:
                            new AlertDialog.Builder(this).setTitle("Palanca analógica (8 direcciones)")
                                    .setSingleChoiceItems(Prefs.PALANCA, prefs.palanca(),
                                            (dd, ww) -> { prefs.set("palanca", ww); if (controls != null) { controls.releaseAll(); controls.loadPositions(); controls.invalidate(); } dd.dismiss(); showControlsDialog(wasPaused); })
                                    .setOnCancelListener(dd -> showControlsDialog(wasPaused)).show();
                            break;
                        case 8:
                            if (controls != null) controls.saveAllPositions();
                            prefs.set("perfilPorJuego", !prefs.perfilPorJuego());
                            if (controls != null) { controls.loadPositions(); controls.clampAll(); controls.invalidate(); }
                            toast(prefs.perfilPorJuego()
                                    ? "Perfil de controles solo para este juego"
                                    : "Perfil de controles general");
                            showControlsDialog(wasPaused);
                            break;
                        case 9:
                            new AlertDialog.Builder(this)
                                    .setTitle("Restablecer esta orientación")
                                    .setMessage("Los botones vuelven a su posición y tamaño normales y se muestran los ocultos, solo en "
                                            + (isVertical() ? "vertical" : "horizontal") + ".")
                                    .setPositiveButton("Restablecer", (dd, ww) -> {
                                        if (controls != null) controls.resetCurrentOrientation();
                                        toast("Controles restablecidos");
                                        showControlsDialog(wasPaused);
                                    })
                                    .setNegativeButton("Cancelar", (dd, ww) -> showControlsDialog(wasPaused))
                                    .setOnCancelListener(dd -> showControlsDialog(wasPaused)).show();
                            break;
                        default:
                            new AlertDialog.Builder(this)
                                    .setTitle("Restablecer todos los controles")
                                    .setMessage("Se borran posiciones, tamaños y botones ocultos guardados en vertical, horizontal y perfiles por juego. La 📸 de arriba vuelve a mostrarse.")
                                    .setPositiveButton("Restablecer todo", (dd, ww) -> {
                                        prefs.set("bhide:captura", false);
                                        applyCaptureVisibility();
                                        if (controls != null) controls.resetAllControls();
                                        toast("Todos los controles restablecidos");
                                        showControlsDialog(wasPaused);
                                    })
                                    .setNegativeButton("Cancelar", (dd, ww) -> showControlsDialog(wasPaused))
                                    .setOnCancelListener(dd -> showControlsDialog(wasPaused)).show();
                            break;
                    }
                })
                .setOnCancelListener(d -> paused = wasPaused)
                .show();
    }

    /**
     * Ocultar/mostrar botón por botón (v1.40): lista con palomita = visible.
     * Solo salen los controles que aplican ahora (palanca/macros según ajuste)
     * más la 📸 superior; ☰ nunca se oculta porque es la vía para volver.
     * Ocultar no borra: posición y tamaño se conservan para al mostrarlo.
     */
    private void showHideButtonsDialog(boolean wasPaused) {
        paused = true;
        if (controls == null) { showControlsDialog(wasPaused); return; }
        java.util.List<Integer> idx = controls.applicableIndices();
        String[] labels = new String[idx.size() + 1];
        boolean[] checked = new boolean[idx.size() + 1];
        for (int k = 0; k < idx.size(); k++) {
            labels[k] = controls.buttonName(idx.get(k));
            checked[k] = !controls.isHidden(idx.get(k));
        }
        labels[idx.size()] = "📸 Captura (barra de arriba)";
        checked[idx.size()] = !prefs.oculto("captura");
        String alcance = (isVertical() ? "vertical" : "horizontal")
                + (prefs.perfilPorJuego() ? ", solo en este juego" : ", en todos los juegos");
        new AlertDialog.Builder(this)
                .setTitle("👁 Ocultar / mostrar botones")
                .setMessage("Palomita = visible. Desmarca para ocultar ese botón ("
                        + alcance + "). No se borra: conserva su posición y tamaño, "
                        + "y en ✋ Mover botones se ve como fantasma para tocarlo y mostrarlo. "
                        + "La 📸 se oculta en general. ☰ no se puede ocultar.")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> {
                    if (which < idx.size()) {
                        controls.setHidden(idx.get(which), !isChecked);
                        toast((isChecked ? "👁 Visible: " : "🙈 Oculto: ")
                                + controls.buttonName(idx.get(which)));
                    } else {
                        prefs.set("bhide:captura", !isChecked);
                        applyCaptureVisibility();
                        toast(isChecked ? "👁 Visible: 📸 Captura" : "🙈 Oculto: 📸 Captura");
                    }
                })
                .setPositiveButton("Listo", (d, w) -> showControlsDialog(wasPaused))
                .setOnCancelListener(d -> showControlsDialog(wasPaused))
                .show();
    }

    /** Toque corto sobre un botón (o su fantasma) en Editar controles. */
    private void showEditButtonDialog(int i) {
        if (controls == null) return;
        paused = true;
        boolean hidden = controls.isHidden(i);
        String aviso = "";
        if (!hidden && i == ControlsView.STICK && prefs.palanca() == 1)
            aviso = "\n\nOjo: la palanca reemplaza la cruceta; si la ocultas te quedas "
                    + "sin direcciones hasta volver a mostrarla.";
        String alcance = (isVertical() ? "vertical" : "horizontal")
                + (prefs.perfilPorJuego() ? ", solo en este juego" : ", en todos los juegos");
        new AlertDialog.Builder(this)
                .setTitle(controls.buttonName(i))
                .setMessage((hidden
                        ? "Este botón está oculto (" + alcance + "). Al mostrarlo vuelve "
                                + "exacto donde estaba, con su mismo tamaño."
                        : "Ocultarlo no lo borra (" + alcance + "): conserva posición y "
                                + "tamaño, deja de recibir toques en el juego y aquí se "
                                + "verá como fantasma para tocarlo y mostrarlo. También "
                                + "puedes mostrarlo en ☰ → Controles → 👁 Ocultar / mostrar.") + aviso)
                .setItems(new String[]{
                        hidden ? "👁 Mostrar este botón" : "🙈 Ocultar este botón",
                        "✋ Seguir editando sin cambiar"}, (d, w) -> {
                    if (w == 0) {
                        controls.setHidden(i, !hidden);
                        toast((hidden ? "👁 Visible: " : "🙈 Oculto: ") + controls.buttonName(i));
                    }
                })
                .show();
    }

    private void showMenu() {
        if (menuDialog != null && menuDialog.isShowing()) return;
        boolean wasPaused = paused;
        paused = true;
        if (controls != null) controls.releaseAll(); // abrir menú con un dedo en un botón no lo deja pegado
        String[] opts = {
                wasPaused ? "▶ Continuar" : "⏸ Pausar",
                "⏩ Velocidad: " + speedLabel() + " (cámara lenta x0.25/x0.5 y avance x2/x4/x8)",
                "↶ Rebobinar 5 segundos",
                "💾 Guardar estado", "📂 Cargar estado",
                "↺ Reiniciar juego",
                "📸 Captura de pantalla",
                recording ? "⏹ Detener grabación GIF" : "🎞 Grabar GIF corto",
                "✨ Trucos",
                "📺 Filtro: " + Prefs.FILTROS[prefs.filtroPantalla()],
                controls != null && controls.editMode ? "✔ Terminar de mover botones" : "🎛 Controles: mover, tamaño y opacidad",
                "🕹 Estilo de botones: " + Prefs.ESTILOS_BOTON[prefs.estiloBoton()] + " · palanca: " + Prefs.PALANCA[prefs.palanca()],
                "🔘 Tamaño de botones: " + Prefs.TAMANOS_BOTONES[prefs.tamanoPreset()],
                "📐 Pantalla: " + Prefs.ESCALA_PANTALLA[prefs.escalaPantalla()],
                "🖥 Resolución: " + Prefs.RESOLUCIONES[prefs.resolucionPresentacion()],
                "🖼 Relleno: " + Prefs.MARCOS[prefs.marco()],
                "🎮 Carcasa horizontal: " + Prefs.CARCASAS_HORIZONTAL[prefs.carcasaHorizontal()],
                "🔄 Orientación: " + Prefs.ORIENTACIONES[prefs.orientacion()],
                "💾 Guardado automático: " + (prefs.estadoAutomatico() ? "Activado (guarda al salir y carga al abrir)" : "Desactivado"),
                "🎮 Consola GB/GBC: " + Prefs.MODELOS_GB[prefs.modeloGb()] + (isGbGame() ? "" : " (para juegos .gb/.gbc)"),
                "🗑 Borrar estado automático de este juego",
                "🎨 Paleta Game Boy: " + Prefs.PALETAS_GB[prefs.paletaGb()],
                "🌈 Corrección de color: " + Prefs.CORRECCION_COLOR_ETIQUETA[prefs.correccionColor()],
                "☀ Sensor solar Boktai: " + Prefs.SOLAR_ETIQUETA[prefs.solar()],
                "🧭 Sensores inclinación/giroscopio/luz: " + (prefs.sensores() ? "Activados" : "Desactivados"),
                "📷 Imagen para Game Boy Camera",
                "🎮 Remapear mando Bluetooth/USB",
                recording ? "⏹ Detener grabación MP4" : "🎬 Grabar MP4 corto",
                "🧩 Tercera ronda (netplay/checklist/Pokémon/sync)",
                "🔊 Volumen de este juego: " + (prefs.silencioJuego(romFile.getName())
                        ? "silenciado" : prefs.volumenJuego(romFile.getName()) + "%"),
                tvPresentation != null ? "📺 Apagar pantalla externa/TV"
                        : "📺 Pantalla externa / TV (HDMI o transmitir)",
                "🌙 Ejecutar script Lua de este juego",
                "🔎 OCR interno de pantalla (ML Kit)",
                "🏆 RetroAchievements de este juego",
                "🚪 Salir (guarda partida y estado)"};
        menuDialog = new AlertDialog.Builder(this)
                .setTitle(RomPresentation.displayName(romFile))
                .setItems(opts, (d, w) -> {
                    switch (w) {
                        case 0: paused = !wasPaused; updateTopButtons(); break;
                        case 1:
                            speedIndex = (speedIndex + 1) % SPEEDS.length;
                            updateTopButtons();
                            toast("Velocidad " + speedLabel());
                            paused = wasPaused; break;
                        case 2: rewindSeconds(5); paused = wasPaused; break;
                        case 3: chooseSlot(true, wasPaused); break;
                        case 4: chooseSlot(false, wasPaused); break;
                        case 6: screenshot(wasPaused); break;
                        case 7: toggleRecording(wasPaused); break;
                        case 8: showCheats(wasPaused); break;
                        case 9:
                            new AlertDialog.Builder(this).setTitle("Filtro de pantalla")
                                    .setSingleChoiceItems(Prefs.FILTROS, prefs.filtroPantalla(),
                                            (dd, ww) -> {
                                                prefs.set("filtroPantalla", ww);
                                                prefs.set("filtro", ww == 1);
                                                applyScreenFilter(); applyCoreOptions();
                                                dd.dismiss(); paused = wasPaused;
                                            })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 10:
                            if (controls != null && controls.editMode) {
                                controls.setEditMode(false);
                                toast("Botones guardados");
                                // v1.42: volver a como estaba antes de
                                // editar (antes quedaba pausado siempre).
                                paused = pausedBeforeEdit;
                                updateTopButtons();
                            } else {
                                showControlsDialog(wasPaused);
                            }
                            break;
                        case 5:
                            new AlertDialog.Builder(this)
                                    .setTitle("Reiniciar juego")
                                    .setMessage("El juego vuelve a empezar desde cero sin cerrar la app. "
                                            + "Tu partida guardada (.sav) y tus estados guardados se conservan, "
                                            + "pero el progreso no guardado se pierde.")
                                    .setPositiveButton("Reiniciar", (dd, ww) -> {
                                        synchronized (coreLock) {
                                            if (controls != null) controls.releaseAll();
                                            Native.reset(); rewindStates.clear();
                                        }
                                        paused = wasPaused;
                                    })
                                    .setNegativeButton("Cancelar", (dd, ww) -> paused = wasPaused)
                                    .setOnCancelListener(dd -> paused = wasPaused)
                                    .show();
                            break;
                        case 11:
                            new AlertDialog.Builder(this).setTitle("Estilo de botones")
                                    .setSingleChoiceItems(Prefs.ESTILOS_BOTON, prefs.estiloBoton(),
                                            (dd, ww) -> {
                                                prefs.set("estiloBoton", ww);
                                                dd.dismiss(); controls.invalidate(); paused = wasPaused;
                                            })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 12:
                            new AlertDialog.Builder(this).setTitle("Tamaño de botones")
                                    .setSingleChoiceItems(Prefs.TAMANOS_BOTONES, prefs.tamanoPreset(),
                                            (dd, ww) -> { prefs.set("tamano", Prefs.TAMANO_BOTONES_VALOR[ww]); controls.clampAll(); controls.invalidate(); dd.dismiss(); paused = wasPaused; })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 13:
                            new AlertDialog.Builder(this).setTitle("Pantalla del juego")
                                    .setSingleChoiceItems(Prefs.ESCALA_PANTALLA, prefs.escalaPantalla(),
                                            (dd, ww) -> { prefs.set("escalaPantalla", ww); applyScaleType(); dd.dismiss(); paused = wasPaused; })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 14:
                            new AlertDialog.Builder(this).setTitle("Resolución de presentación")
                                    .setMessage("El núcleo sigue en 240×160 (GBA) / 160×144 (GB/GBC). "
                                            + "480p/720p/1080p solo escalan la imagen ya dibujada con "
                                            + "suavizado bilineal: no es render interno HD.")
                                    .setSingleChoiceItems(Prefs.RESOLUCIONES, prefs.resolucionPresentacion(),
                                            (dd, ww) -> { prefs.set("resolucionPresentacion", ww); applyScreenFilter();
                                                Bitmap scaled = presentationBitmap();
                                                if (bitmap != null) screen.setImageBitmap(scaled != null ? scaled : bitmap);
                                                dd.dismiss(); paused = wasPaused; })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 15:
                            new AlertDialog.Builder(this).setTitle("Relleno de pantalla (estilo consola)")
                                    .setSingleChoiceItems(Prefs.MARCOS, prefs.marco(),
                                            (dd, ww) -> { prefs.set("marco", ww); if (fillBackground != null) fillBackground.invalidate(); filterOverlay.invalidate(); dd.dismiss(); paused = wasPaused; })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 16:
                            new AlertDialog.Builder(this).setTitle("Carcasa horizontal")
                                    .setSingleChoiceItems(Prefs.CARCASAS_HORIZONTAL, prefs.carcasaHorizontal(),
                                            (dd, ww) -> { prefs.set("carcasaHorizontal", ww); dd.dismiss(); relayoutScreen(); paused = wasPaused; })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 17:
                            new AlertDialog.Builder(this).setTitle("Orientación del juego")
                                    .setSingleChoiceItems(Prefs.ORIENTACIONES, prefs.orientacion(),
                                            (dd, ww) -> { prefs.set("orientacion", ww); dd.dismiss(); applyOrientation(); if (rootView != null) rootView.post(this::relayoutScreen); paused = wasPaused; })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 18:
                            prefs.set("estadoAutomatico", !prefs.estadoAutomatico());
                            if (prefs.estadoAutomatico()) toast(saveAutoState()
                                    ? "Guardado automático activado"
                                    : "Guardado automático activado, pero no se pudo guardar ahora");
                            else toast("Guardado automático desactivado");
                            paused = wasPaused; break;
                        case 19:
                            new AlertDialog.Builder(this).setTitle("Consola para juegos GB/GBC")
                                    .setSingleChoiceItems(Prefs.MODELOS_GB, prefs.modeloGb(),
                                            (dd, ww) -> {
                                                boolean cambio = ww != prefs.modeloGb();
                                                prefs.set("modeloGb", ww);
                                                dd.dismiss();
                                                if (isGbGame()) {
                                                    // El estado automático de la otra consola no aplica:
                                                    // se borra y el juego arranca con su partida .sav.
                                                    if (cambio) {
                                                        autoStateFile().delete();
                                                        coreReady = false; // no re-guardar al recrear
                                                    }
                                                    toast("Consola: " + Prefs.MODELOS_GB[ww] + " (reiniciando juego)");
                                                    recreate();
                                                } else {
                                                    toast("Se aplicará al abrir un juego .gb/.gbc");
                                                    paused = wasPaused;
                                                }
                                            })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 20:
                            if (autoStateFile().delete()) toast("Estado automático borrado (se guardará de nuevo al salir si sigue activado)");
                            else toast("Este juego no tiene estado automático");
                            paused = wasPaused; break;
                        case 21:
                            new AlertDialog.Builder(this).setTitle("Paleta Game Boy")
                                    .setSingleChoiceItems(Prefs.PALETAS_GB, prefs.paletaGb(),
                                            (dd, ww) -> { prefs.set("paletaGb", ww); applyCoreOptions(); dd.dismiss(); paused = wasPaused; })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 22:
                            new AlertDialog.Builder(this).setTitle("Corrección de color (pantalla real)")
                                    .setSingleChoiceItems(Prefs.CORRECCION_COLOR_ETIQUETA, prefs.correccionColor(),
                                            (dd, ww) -> { prefs.set("correccionColor", ww); applyCoreOptions(); dd.dismiss(); paused = wasPaused; })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 23:
                            new AlertDialog.Builder(this).setTitle("Sensor solar (Boktai)")
                                    .setSingleChoiceItems(Prefs.SOLAR_ETIQUETA, prefs.solar(),
                                            (dd, ww) -> { prefs.set("solar", ww); applyCoreOptions(); dd.dismiss(); paused = wasPaused; })
                                    .setOnCancelListener(dd -> paused = wasPaused).show();
                            break;
                        case 24:
                            prefs.set("sensores", !prefs.sensores());
                            applyCoreOptions();
                            if (prefs.sensores()) startSensors(); else stopSensors();
                            toast(prefs.sensores() ? "Sensores activados" : "Sensores desactivados");
                            paused = wasPaused; break;
                        case 25: {
                            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            pick.setType("image/*");
                            pick.addCategory(Intent.CATEGORY_OPENABLE);
                            startActivityForResult(pick, REQ_CAMERA_IMAGE);
                            paused = wasPaused; break;
                        }
                        case 26: showGamepadRemap(wasPaused); break;
                        case 27: toggleRecordingMp4(wasPaused); break;
                        case 28: {
                            persistSave(); saveAutoState();
                            Intent ex = new Intent(this, ExtrasActivity.class);
                            ex.putExtra("rom", romFile.getAbsolutePath());
                            startActivity(ex);
                            paused = wasPaused; break;
                        }
                        case 29: showVolumeDialog(wasPaused); break;
                        case 30: toggleTvPresentation(wasPaused); break;
                        case 31: runLuaScript(wasPaused); break;
                        case 32: ocrScreen(wasPaused); break;
                        case 33: raPanel(wasPaused); break;
                        case 34: finish(); break;
                    }
                })
                .setOnCancelListener(d -> paused = wasPaused)
                .create();
        menuDialog.setOnDismissListener(d -> menuDialog = null);
        menuDialog.show();
    }

    private volatile boolean luaStop = false;
    private void runLuaScript(boolean wasPaused) {
        File f = new File(new File(getFilesDir(), "lua"), romFile.getName() + ".lua");
        if (!f.exists()) {
            toast("Sin script Lua: créalo en 🧩 Tercera ronda → Scripts Lua");
            paused = wasPaused; return;
        }
        String script;
        try { script = new String(readFully(f), java.nio.charset.StandardCharsets.UTF_8); }
        catch (Exception e) { toast("No se pudo leer el script Lua"); paused = wasPaused; return; }
        paused = false;
        luaStop = false;
        toast("🌙 Lua ejecutando…");
        new Thread(() -> {
            String out = LuaRunner.run(script, new LuaRunner.Host() {
                public void press(String button, boolean down) {
                    int id = luaButton(button);
                    if (id >= 0) Native.setButton(id, down);
                }
                public int peek(int offset) { return Native.peekRam(offset); }
                public void log(String line) { runOnUiThread(() -> toast("🌙 " + line)); }
                public boolean stopped() { return luaStop || isFinishing(); }
            });
            runOnUiThread(() -> toast(out.length() > 300 ? out.substring(0, 300) : out));
        }, "orange-lua").start();
    }
    private int luaButton(String b) {
        switch (b.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "A": return Native.A;
            case "B": return Native.B;
            case "L": return Native.L;
            case "R": return Native.R;
            case "SELECT": return Native.SELECT;
            case "START": return Native.START;
            case "UP": case "ARRIBA": return Native.UP;
            case "DOWN": case "ABAJO": return Native.DOWN;
            case "LEFT": case "IZQUIERDA": return Native.LEFT;
            case "RIGHT": case "DERECHA": return Native.RIGHT;
            default: return -1;
        }
    }
    private void ocrScreen(boolean wasPaused) {
        Bitmap shot;
        synchronized (bitmapLock) { shot = bitmap == null ? null : bitmap.copy(Bitmap.Config.ARGB_8888, false); }
        if (shot == null) { toast("Sin imagen todavía"); paused = wasPaused; return; }
        Bitmap big = Bitmap.createScaledBitmap(shot, shot.getWidth() * 4, shot.getHeight() * 4, false);
        toast("🔎 OCR interno leyendo pantalla…");
        try {
            com.google.mlkit.vision.text.TextRecognizer recognizer =
                    com.google.mlkit.vision.text.TextRecognition.getClient(
                            com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS);
            com.google.mlkit.vision.common.InputImage image =
                    com.google.mlkit.vision.common.InputImage.fromBitmap(big, 0);
            recognizer.process(image)
                    .addOnSuccessListener(text -> {
                        String result = text.getText() == null ? "" : text.getText().trim();
                        if (result.isEmpty()) {
                            ocrFallback(big, wasPaused,
                                    "ML Kit no encontró texto legible en esta pantalla.");
                            return;
                        }
                        new AlertDialog.Builder(this)
                                .setTitle("🔎 OCR interno (ML Kit)")
                                .setMessage(result)
                                .setPositiveButton("Copiar texto", (d, w) -> {
                                    android.content.ClipboardManager cm =
                                            (android.content.ClipboardManager)
                                                    getSystemService(Context.CLIPBOARD_SERVICE);
                                    if (cm != null) cm.setPrimaryClip(
                                            android.content.ClipData.newPlainText("OCR Orange GBA", result));
                                    toast("Texto copiado; pégalo en el traductor offline");
                                    paused = wasPaused;
                                })
                                .setNeutralButton("Abrir con Lens", (d, w) ->
                                        ocrFallback(big, wasPaused, null))
                                .setNegativeButton("Cerrar", (d, w) -> paused = wasPaused)
                                .setOnCancelListener(d -> paused = wasPaused)
                                .show();
                    })
                    .addOnFailureListener(e -> ocrFallback(big, wasPaused,
                            "OCR interno no disponible todavía (el modelo se descarga una vez "
                                    + "por Google Play Services): " + e.getMessage()))
                    .addOnCompleteListener(task -> recognizer.close());
        } catch (Throwable t) {
            ocrFallback(big, wasPaused, "OCR interno no disponible: " + t.getMessage());
        }
    }

    /** Respaldo OCR: compartir la captura ampliada a Lens u otra app OCR. */
    private void ocrFallback(Bitmap big, boolean wasPaused, String reason) {
        if (reason != null) toast(reason);
        new Thread(() -> {
            try {
                File f = new File(getCacheDir(), "pantalla.png");
                try (FileOutputStream out = new FileOutputStream(f)) {
                    big.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
                Uri uri = Uri.parse("content://" + getPackageName() + ".fileprovider/" + f.getName());
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("image/png");
                i.putExtra(Intent.EXTRA_STREAM, uri);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                runOnUiThread(() -> {
                    try { startActivity(Intent.createChooser(i, "🔎 OCR con Lens u otra app")); }
                    catch (Exception e) { toast("Instala Google Lens u otra app OCR"); }
                    paused = wasPaused;
                });
            } catch (Exception e) {
                runOnUiThread(() -> { toast("No se pudo preparar OCR"); paused = wasPaused; });
            }
        }).start();
    }
    private void raPanel(boolean wasPaused) {
        String user = prefs.texto("raUser", ""), key = prefs.texto("raKey", "");
        if (user.isEmpty() || key.isEmpty()) {
            toast("Pon usuario/clave RA en 🧩 Tercera ronda → RetroAchievements");
            paused = wasPaused; return;
        }
        toast("🏆 Buscando juego en RetroAchievements…");
        new Thread(() -> {
            String msg;
            try {
                msg = RaClient.panel(this, romFile, user, key, isGbGame(),
                        title -> runOnUiThread(() -> toast("🏆 Condición cumplida (aviso local): " + title)));
            } catch (Exception e) {
                msg = "❌ RetroAchievements: " + e.getMessage();
            }
            String m = msg;
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("🏆 RetroAchievements")
                    .setMessage(m)
                    .setPositiveButton("Entendido", (d, w) -> paused = wasPaused)
                    .setOnCancelListener(d -> paused = wasPaused)
                    .show());
        }).start();
    }

    private File stateThumbFile(int slot) {
        File dir = new File(getFilesDir(), "states"); dir.mkdirs();
        return new File(dir, romFile.getName() + ".state" + slot + ".png");
    }

    private void chooseSlot(boolean save, boolean wasPaused) {
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));
        scroll.addView(box);
        AlertDialog[] dialogRef = new AlertDialog[1];
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                "dd/MM/yyyy HH:mm", java.util.Locale.ROOT);
        for (int slot = 1; slot <= 10; slot++) {
            final int chosen = slot;
            File f = stateFile(slot);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumb.setBackgroundColor(0xFF222222);
            File tf = stateThumbFile(slot);
            if (tf.exists()) {
                Bitmap b = BitmapFactory.decodeFile(tf.getAbsolutePath());
                if (b != null) thumb.setImageBitmap(b);
            }
            row.addView(thumb, new LinearLayout.LayoutParams(dp(72), dp(48)));
            Button b = new Button(this);
            b.setAllCaps(false);
            b.setMinHeight(dp(52));
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            b.setText("Ranura " + slot + (f.exists()
                    ? " · " + fmt.format(new java.util.Date(f.lastModified()))
                    : " · vacía"));
            b.setOnClickListener(v -> {
                if (dialogRef[0] != null) dialogRef[0].dismiss();
                if (save && stateFile(chosen).exists()) {
                    new AlertDialog.Builder(this)
                            .setTitle("Ranura " + chosen + " ocupada")
                            .setMessage("Ya hay un estado guardado ahí. ¿Reemplazarlo por el momento actual?")
                            .setPositiveButton("Reemplazar", (dd, ww) -> {
                                saveSlot(chosen); paused = wasPaused;
                            })
                            .setNegativeButton("Cancelar", (dd, ww) -> paused = wasPaused)
                            .setOnCancelListener(dd -> paused = wasPaused)
                            .show();
                    return;
                }
                if (save) {
                    saveSlot(chosen);
                } else {
                    byte[] data = readFully(stateFile(chosen));
                    if (data == null) { toast("Ranura vacía o no válida"); }
                    else {
                        boolean loaded;
                        synchronized (coreLock) {
                            loaded = Native.unserialize(data);
                            if (loaded) rewindStates.clear();
                        }
                        toast(loaded ? "Estado cargado" : "No se pudo cargar");
                    }
                }
                paused = wasPaused;
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            blp.leftMargin = dp(10);
            row.addView(b, blp);
            if (!save && f.exists()) {
                Button del = new Button(this);
                del.setText("🗑");
                del.setContentDescription("Borrar ranura " + slot);
                del.setMinWidth(dp(48)); del.setMinHeight(dp(48));
                del.setOnClickListener(v -> {
                    boolean deleted = stateFile(chosen).delete();
                    stateThumbFile(chosen).delete();
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    toast(deleted ? "Ranura " + chosen + " borrada" : "No se pudo borrar la ranura " + chosen);
                    paused = wasPaused;
                });
                row.addView(del);
            }
            box.addView(row);
        }
        dialogRef[0] = new AlertDialog.Builder(this)
                .setTitle(save ? "Guardar estado (10 ranuras)" : "Cargar estado (10 ranuras)")
                .setView(scroll)
                .setNegativeButton("Cancelar", (d, w) -> paused = wasPaused)
                .setOnCancelListener(d -> paused = wasPaused)
                .show();
    }

    private void saveSlot(int slot) {
        byte[] data;
        synchronized (coreLock) { data = Native.serialize(); }
        boolean ok = data != null && writeAtomic(stateFile(slot), data);
        if (ok) {
            // Foto de la ranura para reconocerla al cargar.
            Bitmap shot;
            synchronized (bitmapLock) {
                shot = bitmap == null ? null : bitmap.copy(Bitmap.Config.ARGB_8888, false);
            }
            if (shot != null) {
                try (FileOutputStream out = new FileOutputStream(stateThumbFile(slot))) {
                    shot.compress(Bitmap.CompressFormat.PNG, 100, out);
                } catch (Exception ignored) {}
                shot.recycle();
            }
            toast("Estado guardado en ranura " + slot);
        } else toast("No se pudo guardar el estado");
    }

    private static final String[] PAD_ACTIONS = {"A", "B", "L", "R", "SELECT", "START", "Arriba", "Abajo", "Izquierda", "Derecha"};
    private static final int[] PAD_DEFAULTS = {KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT};
    private static final int[] PAD_NATIVE = {Native.A, Native.B, Native.L, Native.R,
            Native.SELECT, Native.START, Native.UP, Native.DOWN, Native.LEFT, Native.RIGHT};

    private void showGamepadRemap(boolean wasPaused) {
        String[] labels = new String[PAD_ACTIONS.length + 1];
        for (int i = 0; i < PAD_ACTIONS.length; i++) {
            int key = prefs.gamepadKey(PAD_ACTIONS[i], PAD_DEFAULTS[i]);
            if (key < 0) key = PAD_DEFAULTS[i];
            labels[i] = PAD_ACTIONS[i] + "  ←  " + KeyEvent.keyCodeToString(key);
        }
        labels[PAD_ACTIONS.length] = "↺ Restablecer mando";
        new AlertDialog.Builder(this)
                .setTitle("Remapear mando: elige acción y pulsa el botón")
                .setItems(labels, (d, w) -> {
                    if (w == PAD_ACTIONS.length) {
                        for (String a : PAD_ACTIONS) prefs.set("pad:" + a, -1);
                        // -1 = usar el de fábrica (gamepadButton lo interpreta así)
                        toast("Mando restablecido");
                        paused = wasPaused;
                        return;
                    }
                    remapAction = PAD_ACTIONS[w];
                    toast("Pulsa ahora el botón del mando para " + remapAction);
                    paused = true;
                })
                .setNegativeButton("Cancelar", (d, w) -> paused = wasPaused)
                .setOnCancelListener(d -> paused = wasPaused)
                .show();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_CAMERA_IMAGE || res != RESULT_OK || data == null || data.getData() == null)
            return;
        Uri uri = data.getData();
        new Thread(() -> {
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                Bitmap bmp = BitmapFactory.decodeStream(in);
                if (bmp == null) { toast("No se pudo usar esa imagen"); return; }
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, 160, 144, true);
                int[] pixels = new int[160 * 144];
                scaled.getPixels(pixels, 0, 160, 0, 0, 160, 144);
                Native.setCameraFrame(pixels, 160, 144);
                if (scaled != bmp) scaled.recycle();
                bmp.recycle();
                toast("Imagen lista para Game Boy Camera");
            } catch (Exception e) {
                toast("No se pudo usar esa imagen");
            }
        }).start();
    }

    private void toast(String msg) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed())
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        });
    }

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

    private int gamepadButton(int keyCode) {
        for (int i = 0; i < PAD_ACTIONS.length; i++) {
            int mapped = prefs.gamepadKey(PAD_ACTIONS[i], PAD_DEFAULTS[i]);
            if (mapped == keyCode) return PAD_NATIVE[i];
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_DPAD_CENTER: return Native.A;
            case KeyEvent.KEYCODE_BUTTON_B: return Native.B;
            case KeyEvent.KEYCODE_BUTTON_X: return Native.B;
            case KeyEvent.KEYCODE_BUTTON_Y: return Native.A;
            case KeyEvent.KEYCODE_BUTTON_L1: return Native.L;
            case KeyEvent.KEYCODE_BUTTON_R1: return Native.R;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return Native.SELECT;
            case KeyEvent.KEYCODE_BUTTON_START: return Native.START;
            case KeyEvent.KEYCODE_DPAD_UP: return Native.UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return Native.DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return Native.LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return Native.RIGHT;
            // Teclado físico (Chromebook/TV/OTG): Z=A, X=B, A=L, S=R.
            case KeyEvent.KEYCODE_Z: case KeyEvent.KEYCODE_J: return Native.A;
            case KeyEvent.KEYCODE_X: case KeyEvent.KEYCODE_K: return Native.B;
            case KeyEvent.KEYCODE_A: case KeyEvent.KEYCODE_Q: return Native.L;
            case KeyEvent.KEYCODE_S: case KeyEvent.KEYCODE_W: return Native.R;
            case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
                return Native.START;
            case KeyEvent.KEYCODE_SHIFT_LEFT: case KeyEvent.KEYCODE_SHIFT_RIGHT:
                return Native.SELECT;
            default: return -1;
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (remapAction != null) {
            if (keyCode != KeyEvent.KEYCODE_BACK) {
                prefs.set("pad:" + remapAction, keyCode);
                toast(remapAction + " ← " + KeyEvent.keyCodeToString(keyCode));
            }
            remapAction = null;
            paused = false;
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MENU
                || keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
            showMenu(); return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && controls != null && controls.editMode) {
            controls.setEditMode(false);
            paused = pausedBeforeEdit;
            updateTopButtons();
            toast("Botones guardados");
            return true;
        }
        int id = gamepadButton(keyCode);
        if (id >= 0) { Native.setButton(id, true); return true; }
        return super.onKeyDown(keyCode, event);
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        int id = gamepadButton(keyCode);
        if (id >= 0) { Native.setButton(id, false); return true; }
        return super.onKeyUp(keyCode, event);
    }

    private static float axis(MotionEvent e, int stick, int hat) {
        float a = e.getAxisValue(stick), b = e.getAxisValue(hat);
        return Math.abs(b) > Math.abs(a) ? b : a;
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if ((event.getSource() & android.view.InputDevice.SOURCE_JOYSTICK) != 0) {
            float x = axis(event, MotionEvent.AXIS_X, MotionEvent.AXIS_HAT_X);
            float y = axis(event, MotionEvent.AXIS_Y, MotionEvent.AXIS_HAT_Y);
            Native.setButton(Native.LEFT, x < -0.45f);
            Native.setButton(Native.RIGHT, x > 0.45f);
            Native.setButton(Native.UP, y < -0.45f);
            Native.setButton(Native.DOWN, y > 0.45f);
            return true;
        }
        return super.onGenericMotionEvent(event);
    }

    private void accumulateSession() {
        if (sessionStartMs <= 0) return;
        long secs = Math.max(0, (System.currentTimeMillis() - sessionStartMs) / 1000);
        if (secs > 0 && romFile != null)
            prefs.set("secs:" + romFile.getName(), prefs.segundos(romFile.getName()) + secs);
        sessionStartMs = 0;
    }

    @Override protected void onResume() {
        super.onResume();
        lifecyclePaused = false;
        startSensors();
        if (sessionStartMs <= 0) sessionStartMs = System.currentTimeMillis();
        if (audio != null && !paused) try { audio.pause(); audio.flush(); audio.play(); } catch (Exception ignored) {}
        hideSystemUi();
    }

    @Override protected void onPause() {
        super.onPause();
        // En segundo plano el juego se pausa de verdad (antes seguía corriendo
        // y sonando, gastando batería) y se guarda partida + estado automático.
        lifecyclePaused = true;
        stopSensors();
        if (controls != null) controls.releaseAll();
        if (audio != null) try { audio.pause(); audio.flush(); } catch (Exception ignored) {}
        accumulateSession();
        saveAutoState();
        persistSave();
    }

    @Override protected void onDestroy() {
        RaClient.stopWatch();
        if (tvPresentation != null) {
            try { tvPresentation.dismiss(); } catch (Exception ignored) {}
            tvPresentation = null; tvScreen = null;
        }
        accumulateSession();
        running = false;
        if (inputManager != null) try {
            inputManager.unregisterInputDeviceListener(padListener);
        } catch (Exception ignored) {}
        // Detener el audio primero desbloquea una escritura pendiente del hilo.
        if (audio != null) {
            try { audio.stop(); audio.release(); } catch (Exception ignored) {}
            audio = null;
        }
        if (emuThread != null) {
            emuThread.interrupt();
            try { emuThread.join(2000); } catch (InterruptedException ignored) {}
        }
        saveAutoState();
        persistSave();
        coreReady = false;
        // Descargar solo si el hilo murió y bajo el candado del núcleo:
        // si sigue dentro de runFrame, unload cerraría la app.
        if (emuThread == null || !emuThread.isAlive()) {
            synchronized (coreLock) {
                try { Native.unload(); } catch (Throwable ignored) {}
            }
        }
        super.onDestroy();
    }

    // ---------- Controles táctiles con estilos ----------
    class ControlsView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        // botones: id, etiqueta, centroX(fracción), centroY, radio(dp base)
        private static class Btn {
            int mask; String label; float fx, fy; int r; boolean rect; float scale = 1f;
            boolean hidden = false; // oculto botón por botón (v1.40), conserva pos/tamaño
            Btn(int mask, String label, float fx, float fy, int r, boolean rect) {
                this.mask = mask; this.label = label; this.fx = fx; this.fy = fy; this.r = r; this.rect = rect;
            }
        }
        private static int mask(int... ids) {
            int m = 0;
            for (int id : ids) m |= 1 << id;
            return m;
        }
        private final Btn[] btns = {
                new Btn(mask(Native.UP), "▲", 0.16f, 0.66f, 30, false),
                new Btn(mask(Native.DOWN), "▼", 0.16f, 0.84f, 30, false),
                new Btn(mask(Native.LEFT), "◀", 0.07f, 0.75f, 30, false),
                new Btn(mask(Native.RIGHT), "▶", 0.25f, 0.75f, 30, false),
                new Btn(mask(Native.B), "B", 0.78f, 0.82f, 34, false),
                new Btn(mask(Native.A), "A", 0.91f, 0.72f, 38, false),
                new Btn(mask(Native.L), "L", 0.10f, 0.08f, 30, true),
                new Btn(mask(Native.R), "R", 0.90f, 0.08f, 30, true),
                new Btn(mask(Native.SELECT), "SELECT", 0.40f, 0.95f, 26, true),
                new Btn(mask(Native.START), "START", 0.60f, 0.95f, 26, true),
                new Btn(mask(Native.A, Native.B), "A+B", 0.84f, 0.94f, 26, true),
                new Btn(mask(Native.L, Native.R), "L+R", 0.50f, 0.08f, 26, true),
                new Btn(0, "🕹", 0.16f, 0.75f, 42, false),
        };
        private static final int STICK = 12;
        private static final String[] NAMES = {
                "Cruceta ▲ arriba", "Cruceta ▼ abajo", "Cruceta ◀ izquierda", "Cruceta ▶ derecha",
                "Botón B", "Botón A", "Botón L", "Botón R", "SELECT", "START",
                "Macro A+B", "Macro L+R", "🕹 Palanca analógica"};
        private int stickPointer = -1, stickMask = 0;
        private float stickKnobX = 0, stickKnobY = 0;
        private final boolean[] pressed = new boolean[btns.length];
        private final boolean[] nowPressed = new boolean[btns.length];
        private final RectF drawRect = new RectF();
        private final RectF editRect = new RectF();
        private static final int[] BUTTON_IDS = {Native.B, Native.SELECT, Native.START,
                Native.UP, Native.DOWN, Native.LEFT, Native.RIGHT, Native.A, Native.L, Native.R};
        private Vibrator vibrator;
        boolean editMode = false;
        private int dragIndex = -1; // -2 = mover/redimensionar todos
        private float pinchStartDist = 0, pinchStartScale = 1f;
        private float dragOffsetX = 0, dragOffsetY = 0, lastGroupX = 0, lastGroupY = 0;
        private final float[] groupStartScales = new float[btns.length];
        private long lastTapMs = 0; private float gestureDownY = 0; private long gestureDownMs = 0;
        private float editDownX = 0, editDownY = 0; private long editDownMs = 0;
        private boolean editPinched = false;

        ControlsView(Context c) {
            super(c);
            // v1.18: las posiciones horizontales guardadas de versiones
            // anteriores encimaban R con el menú y L+R/A+B con el marco;
            // se restablecen una vez (vertical y tamaños se conservan).
            // v1.44: el layout horizontal nuevo (radios según panel/alto y
            // centros repartidos) también se aplica una vez sobre lo
            // guardado; solo se borran posiciones horizontales (sin ":v"),
            // no vertical, tamaños (bscale) ni ocultos (bhide).
            if (!"3".equals(prefs.texto("layoutControles", ""))) {
                prefs.set("layoutControles", "3");
                android.content.SharedPreferences sp =
                        c.getSharedPreferences("orange", Context.MODE_PRIVATE);
                android.content.SharedPreferences.Editor e = sp.edit();
                for (String k : sp.getAll().keySet())
                    if ((k.startsWith("posx:") || k.startsWith("posy:")) && !k.endsWith(":v"))
                        e.remove(k);
                e.apply();
            }
            textPaint.setColor(Color.WHITE);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            vibrator = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (isVertical()) applyVerticalDefaults();
            for (Btn b : btns) {
                String key = controlKey(b);
                b.fx = prefs.posX(key, b.fx);
                b.fy = prefs.posY(key, b.fy);
                b.scale = prefs.escalaBoton(key);
                b.hidden = prefs.oculto(key);
            }
        }

        private String controlKey(Btn b) {
            String key = prefs.perfilPorJuego() ? romFile.getName() + ":" + b.label : b.label;
            return isVertical() ? key + ":v" : key;
        }

        /** Tamaño real de la ventana (la vista puede ir un frame atrás al girar). */
        private int viewW() {
            if (rootView != null && rootView.getWidth() > 0) return rootView.getWidth();
            return getWidth() > 0 ? getWidth()
                    : getResources().getDisplayMetrics().widthPixels;
        }
        private int viewH() {
            if (rootView != null && rootView.getHeight() > 0) return rootView.getHeight();
            return getHeight() > 0 ? getHeight()
                    : getResources().getDisplayMetrics().heightPixels;
        }

        /**
         * v1.44: escala horizontal según panel lateral (~20% del ancho) y
         * alto. Con radios fijos de 30-38dp la cruceta se encimaba, A/B y
         * L/R/A+B no cabían en el panel y SELECT/START quedaban al borde.
         * Panel de 175dp o alto de 390dp = tamaño completo; por debajo
         * todo encoge en proporción (p. ej. 122dp/274dp -> 0.70).
         */
        private float horizontalScale(int w, int h) {
            float byPanel = horizontalSideWidth(w) / (float) dp(175);
            float byHeight = h / (float) dp(390);
            return Math.max(0.35f, Math.min(1f, Math.min(byPanel, byHeight)));
        }

        void loadPositions() {
            // Horizontal v1.44: pilas repartidas entre la barra superior
            // (⏸/↶/☰, ~56dp) y el borde inferior, dentro de cada panel:
            // izquierda L, L+R, cruceta/palanca, SELECT; derecha R, A+B,
            // A, B, START. Los centros se calculan en píxeles con el radio
            // ya escalado, así SELECT/START quedan totalmente dentro con
            // margen y ninguna fila toca a la siguiente.
            int w = viewW(), h = viewH();
            float sidePx = horizontalSideWidth(w);
            float side = Math.min(0.45f, sidePx / w);
            float lc = side / 2f, rc = 1f - side / 2f, off = side * 0.30f;
            float scale = horizontalScale(w, h);
            float topY = safeTop + dp(60) + 0.75f * dp(30) * scale;
            float bottomY = h - safeBottom - dp(10) - 0.75f * dp(26) * scale;
            float span = Math.max(1f, bottomY - topY);
            float macroY = topY + span * 0.18f;
            float dpadY = topY + span * 0.60f;
            float dpadDy = 1.38f * dp(30) * scale;
            float aY = topY + span * 0.45f;
            float bY = topY + span * 0.70f;
            float[][] horiz = {
                    {lc,(dpadY - dpadDy) / h},{lc,(dpadY + dpadDy) / h},
                    {lc-off,dpadY / h},{lc+off,dpadY / h},
                    {rc-off*0.8f,bY / h},{rc+off*0.6f,aY / h},
                    {lc,topY / h},{rc,topY / h},
                    {lc,bottomY / h},{rc,bottomY / h},
                    {rc,macroY / h},{lc,macroY / h},{lc,dpadY / h}};
            for (int i = 0; i < btns.length; i++) { btns[i].fx = horiz[i][0]; btns[i].fy = horiz[i][1]; btns[i].scale = 1f; }
            if (isVertical()) applyVerticalDefaults();
            for (Btn b : btns) {
                String key = controlKey(b);
                b.fx = prefs.posX(key, b.fx);
                b.fy = prefs.posY(key, b.fy);
                b.scale = prefs.escalaBoton(key);
                b.hidden = prefs.oculto(key);
            }
            clampAll();
        }

        private void applyVerticalDefaults() {
            // Distribución tipo GBA SP: cruceta izquierda, A/B derecha, L/R arriba del cuerpo.
            float[][] pos = {
                    {0.22f, 0.66f}, {0.22f, 0.80f}, {0.11f, 0.73f}, {0.33f, 0.73f},
                    {0.68f, 0.76f}, {0.85f, 0.66f}, {0.14f, 0.47f}, {0.86f, 0.47f},
                    {0.38f, 0.93f}, {0.62f, 0.93f}, {0.84f, 0.88f}, {0.50f, 0.47f}, {0.22f, 0.73f}};
            for (int i = 0; i < btns.length && i < pos.length; i++) {
                btns[i].fx = pos[i][0];
                btns[i].fy = pos[i][1];
            }
        }

        void setEditMode(boolean enabled) {
            editMode = enabled;
            dragIndex = -1;
            pinchStartDist = 0;
            if (!enabled) saveAllPositions();
            invalidate();
        }

        void saveAllPositions() {
            clampAll();
            for (Btn b : btns) {
                String key = controlKey(b);
                prefs.set("posx:" + key, b.fx);
                prefs.set("posy:" + key, b.fy);
                prefs.set("bscale:" + key, b.scale);
                prefs.set("bhide:" + key, b.hidden);
            }
        }

        void resetCurrentOrientation() {
            android.content.SharedPreferences sp =
                    getContext().getSharedPreferences("orange", Context.MODE_PRIVATE);
            android.content.SharedPreferences.Editor e = sp.edit();
            for (Btn b : btns) {
                String key = controlKey(b);
                e.remove("posx:" + key); e.remove("posy:" + key); e.remove("bscale:" + key); e.remove("bhide:" + key);
            }
            e.apply();
            loadPositions(); clampAll(); invalidate();
        }

        void resetAllControls() {
            prefs.borrarPosiciones();
            loadPositions(); clampAll(); invalidate();
        }

        private float halfW(Btn b) { return radius(b) * (b.rect ? 1.5f : 1f); }
        private float halfH(Btn b) { return radius(b) * (b.rect ? 0.75f : 1f); }

        /** Centro limitado por el tamaño REAL del botón: nunca se recorta en un borde. */
        private float clampCenterX(Btn b, float cx) {
            int w = getWidth();
            if (w <= 0) return cx;
            float hw = halfW(b) + dp(3);
            float lo = safeLeft + hw, hi = w - safeRight - hw;
            if (hi <= lo) return w / 2f;
            return Math.max(lo, Math.min(hi, cx));
        }
        private float clampCenterY(Btn b, float cy) {
            int h = getHeight();
            if (h <= 0) return cy;
            float hh = halfH(b) + dp(3);
            float lo = safeTop + hh, hi = h - safeBottom - hh;
            if (hi <= lo) return h / 2f;
            return Math.max(lo, Math.min(hi, cy));
        }
        private void clampBtn(Btn b) {
            if (getWidth() > 0) b.fx = clampCenterX(b, b.fx * getWidth()) / getWidth();
            if (getHeight() > 0) b.fy = clampCenterY(b, b.fy * getHeight()) / getHeight();
        }
        void clampAll() { for (Btn b : btns) clampBtn(b); }

        /** El control aplica con los ajustes actuales (palanca/macros), oculto o no. */
        private boolean baseVisible(int i) {
            if (i == STICK) return prefs.palanca() > 0;
            if (i < 4 && prefs.palanca() == 1) return false;
            return prefs.macros() || i < 10;
        }

        /** En juego: oculto = no se dibuja, no recibe toques, no pulsa nada. */
        private boolean visible(int i) {
            return SafeLogic.controlShown(baseVisible(i), btns[i].hidden, false);
        }

        String buttonName(int i) { return NAMES[i]; }
        boolean isHidden(int i) { return btns[i].hidden; }

        int hiddenCount() {
            int n = 0;
            for (int i = 0; i < btns.length; i++) if (baseVisible(i) && btns[i].hidden) n++;
            return n;
        }

        /** Índices que aplican ahora, para la lista 👁 Ocultar / mostrar. */
        java.util.List<Integer> applicableIndices() {
            java.util.List<Integer> out = new java.util.ArrayList<>();
            for (int i = 0; i < btns.length; i++) if (baseVisible(i)) out.add(i);
            return out;
        }

        /** Oculta/muestra un botón sin tocar su posición ni su tamaño. */
        void setHidden(int i, boolean hide) {
            btns[i].hidden = hide;
            prefs.set("bhide:" + controlKey(btns[i]), hide);
            pressed[i] = false;
            if (hide && i == STICK) { stickPointer = -1; stickMask = 0; stickKnobX = 0; stickKnobY = 0; }
            publishButtons();
            invalidate();
        }

        /** Suelta todos los botones (al salir de la app ninguno debe quedar pegado). */
        void releaseAll() {
            java.util.Arrays.fill(pressed, false);
            stickPointer = -1; stickMask = 0; stickKnobX = 0; stickKnobY = 0;
            publishButtons();
            invalidate();
        }

        void applyTurbo(long frame) {
            int turboMask = prefs.turboMascara();
            if (turboMask == 0) return;
            int held = 0;
            for (int i = 0; i < btns.length; i++)
                if (pressed[i] && visible(i)) held |= btns[i].mask;
            boolean on = SafeLogic.turboOn(frame, prefs.turboPeriodo());
            for (int id : BUTTON_IDS)
                if ((turboMask & (1 << id)) != 0 && (held & (1 << id)) != 0)
                    Native.setButton(id, on);
        }

        private void publishButtons() {
            int all = stickMask;
            for (int i = 0; i < btns.length; i++) if (pressed[i] && visible(i)) all |= btns[i].mask;
            for (int id : BUTTON_IDS) Native.setButton(id, (all & (1 << id)) != 0);
        }

        private float radius(Btn b) {
            float mult = prefs.opcion("botonesGrandes", false) ? 1.35f : 1f;
            float r = dp(b.r) * prefs.tamanoBotones() / 100f * b.scale * mult;
            // Objetivo táctil mínimo de 48 dp de alto, aunque se pida chico:
            // círculo = diámetro 48; rectangular = 2 x 0.75r = 48.
            r = Math.max(r, dp(b.rect ? 32 : 24));
            // Tope por pantalla: aunque se pida enorme, el botón completo cabe
            // (antes el centro se limitaba a 3%-97% y al crecer se borraba un lado).
            if (getWidth() > 0 && getHeight() > 0) {
                float maxByW = (getWidth() / 2f - dp(3)) / (b.rect ? 1.5f : 1f);
                float maxByH = (getHeight() / 2f - dp(3)) / (b.rect ? 0.75f : 1f);
                r = Math.min(r, Math.max(dp(12), Math.min(maxByW, maxByH)));
            }
            // v1.44 horizontal: tope por panel/alto. Aunque el tamaño
            // guardado sea grande (tamanoBotones, botonesGrandes o escala
            // por botón), en horizontal ningún botón pasa de su radio base
            // escalado al panel: es lo que evita que se encimen o se corten.
            // El mínimo táctil de 48dp cede aquí porque en un panel de
            // ~20% no cabe; vertical conserva tamaño y mínimo como antes.
            if (!isVertical())
                r = Math.min(r, dp(b.r) * horizontalScale(viewW(), viewH()));
            return r;
        }

        private float drawX(Btn b) {
            float fx = b.fx;
            if (prefs.opcion("unaMano", false) && !editMode) fx = 0.5f + (fx - 0.5f) * 0.72f;
            return clampCenterX(b, fx * getWidth());
        }
        private float drawY(Btn b) {
            float fy = b.fy;
            if (prefs.opcion("unaMano", false) && !editMode && fy > 0.4f) fy = Math.min(0.96f, fy + 0.04f);
            return clampCenterY(b, fy * getHeight());
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int style = prefs.estiloBoton();
            int alpha = prefs.opcion("altoContraste", false) ? 255
                    : (int) (255 * prefs.opacidad() / 100f);
            int accent = prefs.colorBoton() > 0 ? Prefs.COLOR_BOTON_VALOR[prefs.colorBoton()]
                    : Prefs.TEMA_ACENTO[prefs.tema()];
            for (int i = 0; i < btns.length; i++) {
                // Oculto: en juego no existe; en Editar se ve fantasma tocable.
                if (!SafeLogic.controlShown(baseVisible(i), btns[i].hidden, editMode)) continue;
                Btn b = btns[i];
                float cx = drawX(b), cy = drawY(b), r = radius(b);
                RectF rect = drawRect;
                rect.set(cx - halfW(b), cy - halfH(b), cx + halfW(b), cy + halfH(b));
                if (b.hidden) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0xFF000000); paint.setAlpha(70);
                    drawShape(canvas, b, cx, cy, r, rect);
                    paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2));
                    paint.setColor(Color.WHITE); paint.setAlpha(200);
                    paint.setPathEffect(new android.graphics.DashPathEffect(
                            new float[]{dp(6), dp(5)}, 0));
                    drawShape(canvas, b, cx, cy, r, rect);
                    paint.setPathEffect(null);
                    canvas.drawLine(rect.left + dp(4), rect.bottom - dp(4),
                            rect.right - dp(4), rect.top + dp(4), paint);
                    textPaint.setColor(Color.WHITE); textPaint.setAlpha(200);
                    textPaint.setTextSize(b.label.length() > 1 ? r * 0.55f : r * 0.9f);
                    Paint.FontMetrics gfm = textPaint.getFontMetrics();
                    canvas.drawText(b.label, cx, cy - (gfm.ascent + gfm.descent) / 2, textPaint);
                    textPaint.setTextSize(Math.max(dp(9), r * 0.34f));
                    canvas.drawText("OCULTO", cx, rect.bottom + dp(13), textPaint);
                    continue;
                }
                paint.setStyle(Paint.Style.FILL);
                switch (style) {
                    case 0: // Clásico naranja
                        paint.setColor(pressed[i] ? Color.WHITE : accent);
                        paint.setAlpha(alpha);
                        drawShape(canvas, b, cx, cy, r, rect);
                        textPaint.setColor(pressed[i] ? accent : Color.WHITE);
                        break;
                    case 1: // Cristal
                        paint.setColor(Color.WHITE); paint.setAlpha(pressed[i] ? 160 : 60);
                        drawShape(canvas, b, cx, cy, r, rect);
                        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2));
                        paint.setColor(Color.WHITE); paint.setAlpha(alpha);
                        drawShape(canvas, b, cx, cy, r, rect);
                        textPaint.setColor(Color.WHITE);
                        break;
                    case 2: // Neón
                        paint.setColor(0xFF0A0A0A); paint.setAlpha(alpha);
                        drawShape(canvas, b, cx, cy, r, rect);
                        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(3));
                        paint.setColor(pressed[i] ? Color.WHITE : accent); paint.setAlpha(255);
                        drawShape(canvas, b, cx, cy, r, rect);
                        textPaint.setColor(pressed[i] ? Color.WHITE : accent);
                        break;
                    case 3: // Retro gris
                        paint.setColor(pressed[i] ? 0xFF9E9E9E : 0xFF616161);
                        paint.setAlpha(alpha);
                        drawShape(canvas, b, cx, cy, r, rect);
                        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2));
                        paint.setColor(0xFF212121); paint.setAlpha(alpha);
                        drawShape(canvas, b, cx, cy, r, rect);
                        textPaint.setColor(Color.WHITE);
                        break;
                    case 4: // Burbuja
                        paint.setColor(pressed[i] ? 0xFFFFB74D : accent);
                        paint.setAlpha((int) (alpha * 0.75f));
                        drawShape(canvas, b, cx, cy, r, rect);
                        paint.setColor(Color.WHITE); paint.setAlpha(120);
                        canvas.drawCircle(cx - r * 0.35f, cy - r * 0.35f, r * 0.28f, paint);
                        textPaint.setColor(Color.WHITE);
                        break;
                    case 6: // GBA original índigo
                        paint.setColor(pressed[i] ? 0xFF7986CB : 0xFF3949AB); paint.setAlpha(alpha);
                        drawShape(canvas, b, cx, cy, r, rect);
                        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2));
                        paint.setColor(0xFF1A237E); paint.setAlpha(alpha);
                        drawShape(canvas, b, cx, cy, r, rect);
                        textPaint.setColor(0xFFFF80AB);
                        break;
                    case 7: // DS plata
                        paint.setColor(pressed[i] ? Color.WHITE : 0xFFCFD8DC); paint.setAlpha(alpha);
                        drawShape(canvas, b, cx, cy, r, rect);
                        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2));
                        paint.setColor(0xFF607D8B); paint.setAlpha(alpha);
                        drawShape(canvas, b, cx, cy, r, rect);
                        textPaint.setColor(0xFF263238);
                        break;
                    case 8: // Redondos NES+SNES
                        paint.setColor(pressed[i] ? Color.WHITE : accent); paint.setAlpha(alpha);
                        canvas.drawCircle(cx, cy, Math.min(halfW(b), halfH(b)), paint);
                        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(3));
                        paint.setColor(0xFF212121); paint.setAlpha(alpha);
                        canvas.drawCircle(cx, cy, Math.min(halfW(b), halfH(b)), paint);
                        textPaint.setColor(pressed[i] ? accent : Color.WHITE);
                        break;
                    default: // Minimalista
                        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2));
                        paint.setColor(Color.WHITE);
                        paint.setAlpha(pressed[i] ? 255 : (int) (alpha * 0.7f));
                        drawShape(canvas, b, cx, cy, r, rect);
                        textPaint.setColor(Color.WHITE);
                        break;
                }
                textPaint.setAlpha(255);
                textPaint.setTextSize(b.label.length() > 1 ? r * 0.55f : r * 0.9f);
                Paint.FontMetrics fm = textPaint.getFontMetrics();
                canvas.drawText(b.label, cx, cy - (fm.ascent + fm.descent) / 2, textPaint);
                if (i == STICK) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(accent); paint.setAlpha(alpha);
                    canvas.drawCircle(cx + stickKnobX * r * 0.55f, cy + stickKnobY * r * 0.55f, r * 0.42f, paint);
                    paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2));
                    paint.setColor(Color.WHITE); paint.setAlpha(alpha);
                    canvas.drawCircle(cx, cy, r, paint);
                }
                if (editMode) {
                    paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2));
                    paint.setColor(i == dragIndex ? Color.YELLOW : 0xAAFFFFFF); paint.setAlpha(255);
                    RectF er = editRect;
                    er.set(Math.max(dp(1), cx - halfW(b) - dp(4)), Math.max(dp(1), cy - halfH(b) - dp(4)),
                            Math.min(getWidth() - dp(1), cx + halfW(b) + dp(4)),
                            Math.min(getHeight() - dp(1), cy + halfH(b) + dp(4)));
                    canvas.drawRoundRect(er, dp(10), dp(10), paint);
                }
            }
            if (editMode) {
                String hint = "Toca botón: ocultar/mostrar · arrastra: mover · pellizca: tamaño";
                textPaint.setColor(Color.WHITE); textPaint.setAlpha(255);
                float size = dp(15);
                textPaint.setTextSize(size);
                float maxWidth = Math.max(dp(80), getWidth() - dp(32));
                float measured = textPaint.measureText(hint);
                if (measured > maxWidth) {
                    size = Math.max(dp(11), size * maxWidth / measured);
                    textPaint.setTextSize(size);
                    measured = textPaint.measureText(hint);
                }
                float cx = getWidth() / 2f, cy = dp(28);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xB3000000); paint.setAlpha(179);
                editRect.set(cx - measured / 2f - dp(10), cy - size - dp(6),
                        cx + measured / 2f + dp(10), cy + dp(8));
                canvas.drawRoundRect(editRect, dp(12), dp(12), paint);
                canvas.drawText(hint, cx, cy, textPaint);
            }
        }

        private void drawShape(Canvas canvas, Btn b, float cx, float cy, float r, RectF rect) {
            switch (prefs.formaBoton()) {
                case 1: canvas.drawCircle(cx, cy, Math.min(halfW(b), halfH(b)), paint); break;
                case 2: canvas.drawRoundRect(rect, r * 0.35f, r * 0.35f, paint); break;
                case 3: canvas.drawRect(rect, paint); break;
                case 4: canvas.drawRoundRect(rect, halfH(b), halfH(b), paint); break;
                default:
                    if (b.rect) canvas.drawRoundRect(rect, r * 0.6f, r * 0.6f, paint);
                    else canvas.drawCircle(cx, cy, r, paint);
            }
        }

        private float pointerDistance(MotionEvent e) {
            float dx = e.getX(0) - e.getX(1), dy = e.getY(0) - e.getY(1);
            return (float) Math.sqrt(dx * dx + dy * dy);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            if (!editMode && prefs.opcion("gestos", true) && e.getPointerCount() == 1) {
                if (action == MotionEvent.ACTION_DOWN) {
                    gestureDownY = e.getY(); gestureDownMs = System.currentTimeMillis();
                    // Doble toque arriba al centro: pausa/continuar
                    if (e.getY() < getHeight() * 0.22f
                            && e.getX() > getWidth() * 0.35f && e.getX() < getWidth() * 0.65f) {
                        long now = System.currentTimeMillis();
                        if (now - lastTapMs < 350) {
                            paused = !paused;
                            toast(paused ? "⏸ Pausa (doble toque)" : "▶ Continuar");
                            lastTapMs = 0;
                            releaseAll();
                            return true;
                        }
                        lastTapMs = now;
                    }
                } else if (action == MotionEvent.ACTION_UP) {
                    // Deslizar hacia arriba desde abajo: guardado rápido automático
                    if (gestureDownY > getHeight() * 0.75f
                            && gestureDownY - e.getY() > dp(110)
                            && System.currentTimeMillis() - gestureDownMs < 600) {
                        boolean autoOk = prefs.estadoAutomatico() && saveAutoState();
                        boolean savOk = persistSave();
                        toast(savOk || autoOk ? "💾 Guardado rápido automático"
                                : "No se pudo guardar");
                        releaseAll();
                        return true;
                    }
                }
            }
            if (editMode) {
                float x = e.getX(), y = e.getY();
                if (action == MotionEvent.ACTION_DOWN) {
                    dragIndex = -2; // vacío: mover todos
                    lastGroupX = x; lastGroupY = y;
                    editDownX = x; editDownY = y;
                    editDownMs = System.currentTimeMillis(); editPinched = false;
                    float best = Float.MAX_VALUE;
                    for (int i = 0; i < btns.length; i++) {
                        // Fantasma oculto también se puede tocar/arrastrar aquí.
                        if (!baseVisible(i)) continue;
                        Btn b = btns[i];
                        float cx = drawX(b), cy = drawY(b);
                        float nx = (x - cx) / Math.max(1f, halfW(b) * 1.25f);
                        float ny = (y - cy) / Math.max(1f, halfH(b) * 1.25f);
                        float dist = nx * nx + ny * ny;
                        // Si un fantasma tapa un botón visible, gana el visible.
                        float eff = dist + (b.hidden ? 0.35f : 0f);
                        if (dist <= 1f && eff < best) {
                            best = eff; dragIndex = i;
                            dragOffsetX = cx - x; dragOffsetY = cy - y;
                        }
                    }
                    invalidate();
                } else if (action == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() >= 2 && dragIndex != -1) {
                    editPinched = true;
                    pinchStartDist = pointerDistance(e);
                    if (dragIndex >= 0) pinchStartScale = btns[dragIndex].scale;
                    else for (int i = 0; i < btns.length; i++) groupStartScales[i] = btns[i].scale;
                } else if (action == MotionEvent.ACTION_MOVE && dragIndex != -1) {
                    if (e.getPointerCount() >= 2 && pinchStartDist > 0) {
                        float ratio = pointerDistance(e) / pinchStartDist;
                        if (dragIndex >= 0) {
                            btns[dragIndex].scale = Math.max(0.5f, Math.min(2.5f, pinchStartScale * ratio));
                            clampBtn(btns[dragIndex]);
                        } else {
                            for (int i = 0; i < btns.length; i++) {
                                btns[i].scale = Math.max(0.5f, Math.min(2.5f, groupStartScales[i] * ratio));
                                clampBtn(btns[i]);
                            }
                        }
                    } else if (e.getPointerCount() == 1) {
                        if (dragIndex >= 0) {
                            Btn b = btns[dragIndex];
                            b.fx = clampCenterX(b, x + dragOffsetX) / Math.max(1, getWidth());
                            b.fy = clampCenterY(b, y + dragOffsetY) / Math.max(1, getHeight());
                        } else {
                            float dx = (x - lastGroupX) / Math.max(1, getWidth());
                            float dy = (y - lastGroupY) / Math.max(1, getHeight());
                            for (Btn b : btns) { b.fx += dx; b.fy += dy; clampBtn(b); }
                            lastGroupX = x; lastGroupY = y;
                        }
                    }
                    invalidate();
                } else if (action == MotionEvent.ACTION_POINTER_UP) {
                    pinchStartDist = 0;
                    // Evitar salto al quedar un dedo tras pellizcar.
                    int remain = e.getActionIndex() == 0 ? 1 : 0;
                    if (remain < e.getPointerCount()) {
                        lastGroupX = e.getX(remain); lastGroupY = e.getY(remain);
                        if (dragIndex >= 0) {
                            dragOffsetX = drawX(btns[dragIndex]) - lastGroupX;
                            dragOffsetY = drawY(btns[dragIndex]) - lastGroupY;
                        }
                    }
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    saveAllPositions();
                    int tapped = dragIndex;
                    boolean tap = action == MotionEvent.ACTION_UP && tapped >= 0 && !editPinched
                            && SafeLogic.isEditTap(x - editDownX, y - editDownY,
                                    System.currentTimeMillis() - editDownMs, dp(14));
                    dragIndex = -1; pinchStartDist = 0; invalidate();
                    // Toque corto (sin arrastrar): ocultar/mostrar ese botón.
                    if (tap) post(() -> showEditButtonDialog(tapped));
                }
                return true;
            }
            boolean[] now = nowPressed;
            java.util.Arrays.fill(now, false);
            int oldStickMask = stickMask;
            stickMask = 0; stickKnobX = 0; stickKnobY = 0;
            boolean stickSeen = false;
            if (action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
                    && action != MotionEvent.ACTION_OUTSIDE) {
                for (int p = 0; p < e.getPointerCount(); p++) {
                    // El dedo que se levanta sigue en el evento POINTER_UP: si se
                    // cuenta, su botón queda pegado hasta el próximo movimiento
                    // del otro dedo (que puede estar quieto, p. ej. en la cruceta).
                    if (action == MotionEvent.ACTION_POINTER_UP && p == e.getActionIndex())
                        continue;
                    float x = e.getX(p), y = e.getY(p);
                    if (visible(STICK)) {
                        Btn sb = btns[STICK];
                        float scx = drawX(sb), scy = drawY(sb), sr = radius(sb);
                        float sdx = x - scx, sdy = y - scy;
                        boolean wasStick = e.getPointerId(p) == stickPointer;
                        if (wasStick || sdx * sdx + sdy * sdy <= sr * sr * 1.44f) {
                            stickPointer = e.getPointerId(p); stickSeen = true;
                            float len = (float) Math.sqrt(sdx * sdx + sdy * sdy);
                            float cl = Math.min(1f, len / Math.max(1f, sr));
                            stickKnobX = len > 0 ? sdx / len * cl : 0;
                            stickKnobY = len > 0 ? sdy / len * cl : 0;
                            stickMask = SafeLogic.analogMask(stickKnobX, stickKnobY);
                            continue;
                        }
                    }
                    for (int i = 0; i < btns.length; i++) {
                        if (!visible(i)) continue;
                        Btn b = btns[i];
                        float cx = drawX(b), cy = drawY(b);
                        float nx = (x - cx) / Math.max(1f, halfW(b) * 1.18f);
                        float ny = (y - cy) / Math.max(1f, halfH(b) * 1.18f);
                        if (nx * nx + ny * ny <= 1f) now[i] = true;
                    }
                }
            }
            if (!stickSeen) stickPointer = -1;
            boolean changed = stickMask != oldStickMask || stickSeen;
            for (int i = 0; i < btns.length; i++) {
                if (now[i] != pressed[i]) {
                    pressed[i] = now[i];
                    changed = true;
                    if (now[i] && prefs.vibracion() && vibrator != null) {
Compat.vibrate(vibrator, 15, 128);
                    }
                }
            }
            if (changed) { publishButtons(); invalidate(); }
            return true;
        }
    }
}
