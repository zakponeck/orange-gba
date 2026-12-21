package com.zakponeck.orangegba;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.view.KeyEvent;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.provider.MediaStore;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.widget.EditText;
import java.io.OutputStream;
import java.util.ArrayDeque;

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
    private ByteBuffer frameBuffer;
    private volatile boolean running = false, paused = false;
    private volatile int speed = 1;
    private Thread emuThread;
    private AudioTrack audio;
    private int frameW = 240, frameH = 160;
    private final Object coreLock = new Object();
    private final ArrayDeque<byte[]> rewindStates = new ArrayDeque<>();
    private int framesSinceRewind = 0;
    private long frameCounter = 0;
    private ControlsView controls;
    private View filterOverlay;
    private volatile boolean uiPending = false;
    private long sessionStartMs = System.currentTimeMillis();
    private volatile boolean recording = false;
    private final java.util.List<Bitmap> recordFrames = new java.util.ArrayList<>();
    private long lastRecordMs = 0;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = new Prefs(this);
        String path = getIntent().getStringExtra("rom");
        romFile = new File(path);
        File saveDir = new File(getFilesDir(), "saves"); saveDir.mkdirs();
        saveFile = new File(saveDir, romFile.getName() + ".sav");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Prefs.TEMA_FONDO[prefs.tema()]);

        screen = new ImageView(this);
        applyScaleType();
        bitmap = Bitmap.createBitmap(240, 160, Bitmap.Config.RGB_565);
        frameBuffer = ByteBuffer.allocateDirect(240 * 160 * 2).order(ByteOrder.nativeOrder());
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        slp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        root.addView(screen, slp);

        filterOverlay = new View(this) {
            private final Paint linePaint = new Paint();
            @Override protected void onDraw(Canvas canvas) {
                int filter = prefs.filtroPantalla();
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
        root.addView(controls, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.END);
        top.setPadding(dp(8), dp(8), dp(8), 0);
        Button rewind = smallButton("↶");
        rewind.setOnClickListener(v -> rewindSeconds(5));
        top.addView(rewind);
        Button menu = smallButton("☰");
        menu.setOnClickListener(v -> showMenu());
        top.addView(menu);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.TOP;
        root.addView(top, tlp);

        setContentView(root);
        hideSystemUi();
        startEmulation();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private Button smallButton(String text) {
        Button b = new Button(this);
        b.setText(text); b.setTextColor(Color.WHITE); b.setTextSize(18);
        b.setBackgroundColor(0x66000000);
        return b;
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
    }

    private void startEmulation() {
        String corePath = getApplicationInfo().nativeLibraryDir + "/libmgba.so";
        File sysDir = new File(getFilesDir(), "system"); sysDir.mkdirs();
        File saveDir = new File(getFilesDir(), "saves"); saveDir.mkdirs();
        if (!Native.loadCore(corePath, sysDir.getAbsolutePath(), saveDir.getAbsolutePath())) {
            toast("No se pudo cargar el núcleo mGBA");
            finish(); return;
        }
        if (!Native.loadGame(romFile.getAbsolutePath())) {
            toast("No se pudo abrir la ROM");
            Native.unload(); finish(); return;
        }
        // Restaurar partida guardada (.sav)
        if (saveFile.exists()) {
            try (FileInputStream in = new FileInputStream(saveFile)) {
                byte[] data = new byte[(int) saveFile.length()];
                int read = in.read(data);
                if (read > 0) Native.setSaveRam(data);
            } catch (Exception ignored) {}
        }
        applyCheats();
        if (prefs.sonido()) startAudio();
        running = true;
        emuThread = new Thread(this::emuLoop, "orange-emu");
        emuThread.start();
    }

    private void startAudio() {
        int rate = 65536;
        int minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        audio = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(minBuf, rate))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        audio.play();
    }

    private void emuLoop() {
        short[] audioBuf = new short[4096];
        long frameNs = 1_000_000_000L / 60;
        long next = System.nanoTime();
        while (running) {
            if (paused) {
                try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                next = System.nanoTime();
                continue;
            }
            synchronized (coreLock) {
                for (int i = 0; i < speed; i++) {
                    frameCounter++;
                    if (controls != null) controls.applyTurbo(frameCounter);
                    Native.runFrame();
                    if (++framesSinceRewind >= (prefs.rendimiento() == 1 ? 60 : prefs.rendimiento() == 2 ? 120 : 30)) {
                        framesSinceRewind = 0;
                        byte[] state = Native.serialize();
                        if (state != null) {
                            rewindStates.addLast(state);
                            while (rewindStates.size() > (prefs.rendimiento() == 0 ? 20 : 10)) rewindStates.removeFirst();
                        }
                    }
                }
            }
            int wh = Native.copyFrame(frameBuffer);
            int w = wh & 0xFFFF, h = (wh >> 16) & 0xFFFF;
            if (w > 0 && h > 0) {
                if (w != frameW || h != frameH) {
                    frameW = w; frameH = h;
                    bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
                }
                frameBuffer.rewind();
                frameBuffer.limit(w * h * 2);
                bitmap.copyPixelsFromBuffer(frameBuffer);
                if (recording && System.currentTimeMillis() - lastRecordMs >= 100 && recordFrames.size() < 100) {
                    lastRecordMs = System.currentTimeMillis();
                    recordFrames.add(bitmap.copy(Bitmap.Config.ARGB_8888, false));
                    if (recordFrames.size() >= 100) finishRecording();
                }
                if (!uiPending) {
                    uiPending = true;
                    Bitmap toShow = bitmap;
                    runOnUiThread(() -> {
                        uiPending = false;
                        screen.setImageBitmap(toShow);
                    });
                }
            }
            if (audio != null && speed == 1) {
                int n;
                while ((n = Native.drainAudio(audioBuf)) > 0) {
                    audio.write(audioBuf, 0, n);
                    if (n < audioBuf.length) break;
                }
            } else {
                // Avance rápido / sin sonido: vaciar para no acumular
                while (Native.drainAudio(audioBuf) == audioBuf.length) { /* descartar */ }
            }
            next += frameNs;
            long sleep = next - System.nanoTime();
            if (sleep > 0) {
                try { Thread.sleep(sleep / 1_000_000, (int) (sleep % 1_000_000)); }
                catch (InterruptedException ignored) {}
            } else {
                next = System.nanoTime();
            }
        }
    }


    private void applyScaleType() {
        if (screen == null) return;
        int e = prefs.escalaPantalla();
        screen.setScaleType(e == 1 ? ImageView.ScaleType.FIT_XY :
                e == 2 ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
    }

    /** Marco personalizado dibujado alrededor de la pantalla (sin borde naranja simple). */
    private void drawFrame(Canvas canvas, Paint paint, int w, int h) {
        int marco = prefs.marco();
        if (marco <= 0) return;
        paint.setStyle(Paint.Style.STROKE);
        if (marco == 1) { // Naranjas alrededor: fruta con hoja en todo el perímetro
            paint.setStrokeWidth(dp(5)); paint.setColor(0xFF5D2E00);
            canvas.drawRoundRect(dp(3), dp(3), w - dp(3), h - dp(3), dp(18), dp(18), paint);
            paint.setStyle(Paint.Style.FILL);
            int step = dp(54), r = dp(13);
            for (int x = step / 2; x < w; x += step) { drawOrange(canvas, paint, x, r + dp(2), r); drawOrange(canvas, paint, x, h - r - dp(2), r); }
            for (int y = step; y < h - step / 2; y += step) { drawOrange(canvas, paint, r + dp(2), y, r); drawOrange(canvas, paint, w - r - dp(2), y, r); }
        } else if (marco == 5) { // Hojas verdes
            paint.setStrokeWidth(dp(6)); paint.setColor(0xFF1B5E20);
            canvas.drawRoundRect(dp(3), dp(3), w - dp(3), h - dp(3), dp(18), dp(18), paint);
            paint.setStyle(Paint.Style.FILL);
            int step = dp(48);
            for (int x = step / 2; x < w; x += step) { drawLeaf(canvas, paint, x, dp(14), dp(13), 0); drawLeaf(canvas, paint, x, h - dp(14), dp(13), 180); }
            for (int y = step; y < h - step / 2; y += step) { drawLeaf(canvas, paint, dp(14), y, dp(13), 90); drawLeaf(canvas, paint, w - dp(14), y, dp(13), 270); }
        } else if (marco == 6) { // Burbujas
            paint.setStyle(Paint.Style.FILL);
            int step = dp(46);
            for (int x = step / 2; x < w; x += step) { drawBubble(canvas, paint, x, dp(15)); drawBubble(canvas, paint, x, h - dp(15)); }
            for (int y = step; y < h - step / 2; y += step) { drawBubble(canvas, paint, dp(15), y); drawBubble(canvas, paint, w - dp(15), y); }
        } else if (marco == 7) { // Arcoíris
            int[] cols = {0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF0A84FF, 0xFFBF5AF2};
            for (int i = 0; i < cols.length; i++) {
                paint.setStrokeWidth(dp(3)); paint.setColor(cols[i]);
                float inset = dp(2 + i * 3);
                canvas.drawRoundRect(inset, inset, w - inset, h - inset, dp(16), dp(16), paint);
            }
        } else { // Consola / Neón / Retro
            int[] cols = {0, 0, 0xFF9E9E9E, 0xFF00E5FF, 0xFF795548};
            paint.setStrokeWidth(dp(marco == 2 ? 18 : 8));
            paint.setColor(cols[Math.min(marco, 4)]);
            float inset = paint.getStrokeWidth() / 2f;
            canvas.drawRoundRect(inset, inset, w - inset, h - inset, dp(14), dp(14), paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawOrange(Canvas canvas, Paint paint, float cx, float cy, float r) {
        paint.setColor(0xFFFF7A00); canvas.drawCircle(cx, cy, r, paint);
        paint.setColor(0xFFFFA726); canvas.drawCircle(cx - r * 0.3f, cy - r * 0.3f, r * 0.45f, paint);
        paint.setColor(0xFF2E7D32);
        android.graphics.Path leaf = new android.graphics.Path();
        leaf.moveTo(cx, cy - r); leaf.quadTo(cx + r * 0.9f, cy - r * 1.5f, cx + r * 1.15f, cy - r * 0.55f);
        leaf.quadTo(cx + r * 0.45f, cy - r * 0.75f, cx, cy - r); leaf.close();
        canvas.drawPath(leaf, paint);
        paint.setColor(0xFF5D2E00); canvas.drawCircle(cx, cy - r * 0.92f, Math.max(2, r * 0.12f), paint);
    }

    private void drawLeaf(Canvas canvas, Paint paint, float cx, float cy, float r, float angle) {
        canvas.save(); canvas.rotate(angle, cx, cy);
        paint.setColor(0xFF2E7D32);
        android.graphics.Path leaf = new android.graphics.Path();
        leaf.moveTo(cx - r, cy); leaf.quadTo(cx, cy - r, cx + r, cy); leaf.quadTo(cx, cy + r, cx - r, cy); leaf.close();
        canvas.drawPath(leaf, paint);
        paint.setColor(0xFFA5D6A7); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(1.5f, r * 0.12f));
        canvas.drawLine(cx - r * 0.8f, cy, cx + r * 0.8f, cy, paint);
        paint.setStyle(Paint.Style.FILL); canvas.restore();
    }

    private void drawBubble(Canvas canvas, Paint paint, float cx, float cy) {
        float r = dp(11);
        paint.setColor(0x5533B5E5); canvas.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2)); paint.setColor(0xCCB3E5FC);
        canvas.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.FILL); paint.setColor(0xDDFFFFFF);
        canvas.drawCircle(cx - r * 0.35f, cy - r * 0.35f, r * 0.22f, paint);
    }

    private void applyScreenFilter() {
        if (screen == null) return;
        int filter = prefs.filtroPantalla();
        applyScaleType();
        if (filter == 4) {
            ColorMatrix matrix = new ColorMatrix();
            matrix.setSaturation(1.35f);
            screen.setColorFilter(new ColorMatrixColorFilter(matrix));
        } else screen.setColorFilter(null);
        if (filterOverlay != null) filterOverlay.invalidate();
    }

    private void rewindSeconds(int seconds) {
        synchronized (coreLock) {
            int steps = Math.min(seconds * 2, rewindStates.size());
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
                if (!code.isEmpty() && !code.startsWith("!off ")) Native.setCheat(index++, true, code);
            }
        }
    }

    private void showCheats() {
        String text = prefs.texto(cheatKey(), "");
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String line : text.split("\n")) if (!line.trim().isEmpty()) lines.add(line.trim());
        if (lines.isEmpty()) { editCheats(); return; }
        String[] labels = new String[lines.size()];
        boolean[] checked = new boolean[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            checked[i] = !lines.get(i).startsWith("!off ");
            labels[i] = checked[i] ? lines.get(i) : lines.get(i).substring(5);
        }
        new AlertDialog.Builder(this).setTitle("Trucos (toca para activar/desactivar)")
                .setMultiChoiceItems(labels, checked, (d, w, isChecked) -> checked[w] = isChecked)
                .setPositiveButton("Aplicar", (d, w) -> {
                    StringBuilder out = new StringBuilder();
                    for (int i = 0; i < labels.length; i++)
                        out.append(checked[i] ? labels[i] : "!off " + labels[i]).append("\n");
                    prefs.set(cheatKey(), out.toString());
                    applyCheats(); toast("Trucos aplicados"); paused = false;
                })
                .setNeutralButton("Editar códigos", (d, w) -> editCheats())
                .setNegativeButton("Cancelar", (d, w) -> paused = false)
                .setOnCancelListener(d -> paused = false).show();
    }

    private void editCheats() {
        EditText input = new EditText(this);
        input.setHint("Un código por línea (GameShark/Action Replay/CodeBreaker)");
        input.setMinLines(5);
        input.setText(prefs.texto(cheatKey(), "").replace("!off ", ""));
        new AlertDialog.Builder(this).setTitle("Editar trucos").setView(input)
                .setPositiveButton("Guardar", (d, w) -> {
                    prefs.set(cheatKey(), input.getText().toString());
                    applyCheats(); toast("Trucos guardados"); paused = false;
                })
                .setNeutralButton("Quitar todos", (d, w) -> {
                    prefs.set(cheatKey(), ""); applyCheats(); paused = false;
                })
                .setNegativeButton("Cancelar", (d, w) -> paused = false)
                .setOnCancelListener(d -> paused = false).show();
    }

    private void toggleRecording() {
        if (recording) { finishRecording(); return; }
        recordFrames.clear(); recording = true; lastRecordMs = 0;
        toast("Grabando GIF (máx. 10 s); abre ☰ para detener");
        paused = false;
    }

    private void finishRecording() {
        if (!recording && recordFrames.isEmpty()) return;
        recording = false;
        java.util.List<Bitmap> frames = new java.util.ArrayList<>(recordFrames);
        recordFrames.clear();
        if (frames.size() < 2) { toast("Grabación muy corta"); return; }
        new Thread(() -> {
            boolean ok = false;
            try {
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
                }
            } catch (Exception ignored) {}
            boolean done = ok;
            runOnUiThread(() -> toast(done ? "GIF guardado en Imágenes/OrangeGBA" : "No se pudo guardar el GIF"));
        }).start();
    }

    private void screenshot() {
        Bitmap shot;
        synchronized (coreLock) { shot = bitmap == null ? null : bitmap.copy(Bitmap.Config.ARGB_8888, false); }
        if (shot == null) { toast("Sin imagen todavía"); paused = false; return; }
        new Thread(() -> {
            boolean ok = false;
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
                    }
                } else {
                    File dir = new File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), "OrangeGBA");
                    dir.mkdirs();
                    try (FileOutputStream out = new FileOutputStream(new File(dir, name))) {
                        ok = shot.compress(Bitmap.CompressFormat.PNG, 100, out);
                    }
                }
            } catch (Exception ignored) {}
            boolean done = ok;
            runOnUiThread(() -> { toast(done ? "Captura guardada en Imágenes/OrangeGBA" : "No se pudo guardar captura"); paused = false; });
        }).start();
    }

    private void persistSave() {
        try {
            byte[] data;
            synchronized (coreLock) { data = Native.getSaveRam(); }
            if (data != null && data.length > 0) {
                try (FileOutputStream out = new FileOutputStream(saveFile)) {
                    out.write(data);
                }
            }
        } catch (Exception ignored) {}
    }

    private File stateFile(int slot) {
        File dir = new File(getFilesDir(), "states"); dir.mkdirs();
        return new File(dir, romFile.getName() + ".state" + slot);
    }

    private void showMenu() {
        boolean wasPaused = paused;
        paused = true;
        String[] opts = {
                wasPaused ? "▶ Continuar" : "⏸ Pausar",
                "⏩ Velocidad: x" + speed + " (toca para cambiar)",
                "↶ Rebobinar 5 segundos",
                "💾 Guardar estado", "📂 Cargar estado",
                "📸 Captura de pantalla",
                recording ? "⏹ Detener grabación GIF" : "🎞 Grabar GIF corto",
                "✨ Trucos",
                "📺 Filtro: " + Prefs.FILTROS[prefs.filtroPantalla()],
                controls != null && controls.editMode ? "✔ Terminar de mover botones" : "✋ Mover botones",
                "↺ Reiniciar juego",
                "🕹 Estilo de botones: " + Prefs.ESTILOS_BOTON[prefs.estiloBoton()],
                "🔘 Tamaño de botones: " + Prefs.TAMANOS_BOTONES[prefs.tamanoPreset()],
                "📐 Pantalla: " + Prefs.ESCALA_PANTALLA[prefs.escalaPantalla()],
                "🍊 Marco: " + Prefs.MARCOS[prefs.marco()],
                "🚪 Salir (guarda partida)"};
        new AlertDialog.Builder(this)
                .setTitle(romFile.getName())
                .setItems(opts, (d, w) -> {
                    switch (w) {
                        case 0: paused = !wasPaused; break;
                        case 1:
                            speed = speed == 1 ? 2 : speed == 2 ? 4 : speed == 4 ? 8 : 1;
                            toast("Velocidad x" + speed);
                            paused = wasPaused; break;
                        case 2: rewindSeconds(5); paused = wasPaused; break;
                        case 3: chooseSlot(true); break;
                        case 4: chooseSlot(false); break;
                        case 5: screenshot(); break;
                        case 6: toggleRecording(); break;
                        case 7: showCheats(); break;
                        case 8:
                            new AlertDialog.Builder(this).setTitle("Filtro de pantalla")
                                    .setSingleChoiceItems(Prefs.FILTROS, prefs.filtroPantalla(),
                                            (dd, ww) -> {
                                                prefs.set("filtroPantalla", ww);
                                                prefs.set("filtro", ww == 1);
                                                applyScreenFilter();
                                                dd.dismiss(); paused = wasPaused;
                                            }).show();
                            break;
                        case 9:
                            if (controls != null) controls.setEditMode(!controls.editMode);
                            toast(controls != null && controls.editMode ?
                                    "Arrastra para mover · pellizca con 2 dedos para cambiar tamaño · ☰ para terminar" : "Botones guardados");
                            paused = false; break;
                        case 10:
                            synchronized (coreLock) { Native.reset(); }
                            rewindStates.clear(); paused = wasPaused; break;
                        case 11:
                            new AlertDialog.Builder(this).setTitle("Estilo de botones")
                                    .setSingleChoiceItems(Prefs.ESTILOS_BOTON, prefs.estiloBoton(),
                                            (dd, ww) -> {
                                                prefs.set("estiloBoton", ww);
                                                dd.dismiss(); recreate();
                                            }).show();
                            break;
                        case 12:
                            new AlertDialog.Builder(this).setTitle("Tamaño de botones")
                                    .setSingleChoiceItems(Prefs.TAMANOS_BOTONES, prefs.tamanoPreset(),
                                            (dd, ww) -> { prefs.set("tamano", Prefs.TAMANO_BOTONES_VALOR[ww]); controls.invalidate(); dd.dismiss(); paused = wasPaused; }).show();
                            break;
                        case 13:
                            new AlertDialog.Builder(this).setTitle("Pantalla del juego")
                                    .setSingleChoiceItems(Prefs.ESCALA_PANTALLA, prefs.escalaPantalla(),
                                            (dd, ww) -> { prefs.set("escalaPantalla", ww); applyScaleType(); dd.dismiss(); paused = wasPaused; }).show();
                            break;
                        case 14:
                            new AlertDialog.Builder(this).setTitle("Marco personalizado")
                                    .setSingleChoiceItems(Prefs.MARCOS, prefs.marco(),
                                            (dd, ww) -> { prefs.set("marco", ww); filterOverlay.invalidate(); dd.dismiss(); paused = wasPaused; }).show();
                            break;
                        case 15: finish(); break;
                    }
                })
                .setOnCancelListener(d -> paused = wasPaused)
                .show();
    }

    private void chooseSlot(boolean save) {
        String[] slots = new String[3];
        for (int i = 0; i < 3; i++)
            slots[i] = "Ranura " + (i + 1) + (stateFile(i + 1).exists() ? " ●" : " (vacía)");
        new AlertDialog.Builder(this)
                .setTitle(save ? "Guardar estado" : "Cargar estado")
                .setItems(slots, (d, w) -> {
                    if (save) {
                        byte[] data;
                        synchronized (coreLock) { data = Native.serialize(); }
                        if (data != null) {
                            try (FileOutputStream out = new FileOutputStream(stateFile(w + 1))) {
                                out.write(data);
                                toast("Estado guardado en ranura " + (w + 1));
                            } catch (Exception e) { toast("No se pudo guardar"); }
                        }
                    } else {
                        File f = stateFile(w + 1);
                        if (!f.exists()) { toast("Ranura vacía"); }
                        else {
                            try (FileInputStream in = new FileInputStream(f)) {
                                byte[] data = new byte[(int) f.length()];
                                int read = in.read(data);
                                boolean loaded;
                                synchronized (coreLock) { loaded = read > 0 && Native.unserialize(data); }
                                if (loaded)
                                    toast("Estado cargado");
                                else toast("No se pudo cargar");
                            } catch (Exception e) { toast("No se pudo cargar"); }
                        }
                    }
                    paused = false;
                })
                .setOnCancelListener(d -> paused = false)
                .show();
    }

    private void toast(String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show());
    }

    private int gamepadButton(int keyCode) {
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
            default: return -1;
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        int id = gamepadButton(keyCode);
        if (id >= 0) { Native.setButton(id, true); return true; }
        return super.onKeyDown(keyCode, event);
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        int id = gamepadButton(keyCode);
        if (id >= 0) { Native.setButton(id, false); return true; }
        return super.onKeyUp(keyCode, event);
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if ((event.getSource() & android.view.InputDevice.SOURCE_JOYSTICK) != 0) {
            float x = event.getAxisValue(MotionEvent.AXIS_X);
            float y = event.getAxisValue(MotionEvent.AXIS_Y);
            Native.setButton(Native.LEFT, x < -0.45f);
            Native.setButton(Native.RIGHT, x > 0.45f);
            Native.setButton(Native.UP, y < -0.45f);
            Native.setButton(Native.DOWN, y > 0.45f);
            return true;
        }
        return super.onGenericMotionEvent(event);
    }

    @Override protected void onPause() {
        super.onPause();
        persistSave();
    }

    @Override protected void onDestroy() {
        long secs = Math.max(0, (System.currentTimeMillis() - sessionStartMs) / 1000);
        prefs.set("secs:" + romFile.getName(), prefs.segundos(romFile.getName()) + secs);
        running = false;
        if (emuThread != null) {
            try { emuThread.join(500); } catch (InterruptedException ignored) {}
        }
        persistSave();
        if (audio != null) { audio.stop(); audio.release(); audio = null; }
        try { Native.unload(); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    // ---------- Controles táctiles con estilos ----------
    class ControlsView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        // botones: id, etiqueta, centroX(fracción), centroY, radio(dp base)
        private static class Btn {
            int mask; String label; float fx, fy; int r; boolean rect; float scale = 1f;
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
        };
        private final boolean[] pressed = new boolean[btns.length];
        private Vibrator vibrator;
        boolean editMode = false;
        private int dragIndex = -1;
        private float pinchStartDist = 0, pinchStartScale = 1f;

        ControlsView(Context c) {
            super(c);
            textPaint.setColor(Color.WHITE);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            vibrator = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            for (Btn b : btns) {
                String key = prefs.perfilPorJuego() ? romFile.getName() + ":" + b.label : b.label;
                b.fx = prefs.posX(key, b.fx);
                b.fy = prefs.posY(key, b.fy);
                b.scale = prefs.escalaBoton(key);
            }
        }

        void setEditMode(boolean enabled) {
            editMode = enabled;
            dragIndex = -1;
            if (!enabled) {
                for (Btn b : btns) {
                    String key = prefs.perfilPorJuego() ? romFile.getName() + ":" + b.label : b.label;
                    prefs.set("posx:" + key, b.fx);
                    prefs.set("posy:" + key, b.fy);
                    prefs.set("bscale:" + key, b.scale);
                }
            }
            invalidate();
        }

        private boolean visible(int i) {
            return prefs.macros() || i < 10;
        }

        void applyTurbo(long frame) {
            boolean touchA = false, touchB = false;
            for (int i = 0; i < btns.length; i++) {
                if (!pressed[i]) continue;
                if ((btns[i].mask & (1 << Native.A)) != 0) touchA = true;
                if ((btns[i].mask & (1 << Native.B)) != 0) touchB = true;
            }
            if (prefs.turboA() && touchA) Native.setButton(Native.A, frame % 2 == 0);
            if (prefs.turboB() && touchB) Native.setButton(Native.B, frame % 2 == 0);
        }

        private void publishButtons() {
            int all = 0;
            for (int i = 0; i < btns.length; i++) if (pressed[i] && visible(i)) all |= btns[i].mask;
            int[] ids = {Native.B, Native.SELECT, Native.START, Native.UP, Native.DOWN,
                    Native.LEFT, Native.RIGHT, Native.A, Native.L, Native.R};
            for (int id : ids) Native.setButton(id, (all & (1 << id)) != 0);
        }

        private float radius(Btn b) {
            return dp(b.r) * prefs.tamanoBotones() / 100f * b.scale;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int style = prefs.estiloBoton();
            int alpha = (int) (255 * prefs.opacidad() / 100f);
            int accent = Prefs.TEMA_ACENTO[prefs.tema()];
            for (int i = 0; i < btns.length; i++) {
                if (!visible(i)) continue;
                Btn b = btns[i];
                float cx = b.fx * getWidth(), cy = b.fy * getHeight(), r = radius(b);
                RectF rect = new RectF(cx - r * (b.rect ? 1.5f : 1), cy - r * 0.75f,
                        cx + r * (b.rect ? 1.5f : 1), cy + r * 0.75f);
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
                if (editMode) {
                    paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2));
                    paint.setColor(i == dragIndex ? Color.YELLOW : 0xAAFFFFFF); paint.setAlpha(255);
                    RectF er = new RectF(cx - r * (b.rect ? 1.5f : 1) - dp(4), cy - r * 0.75f - dp(4),
                            cx + r * (b.rect ? 1.5f : 1) + dp(4), cy + r * 0.75f + dp(4));
                    canvas.drawRoundRect(er, dp(10), dp(10), paint);
                }
            }
            if (editMode) {
                textPaint.setColor(Color.WHITE); textPaint.setAlpha(230); textPaint.setTextSize(dp(15));
                canvas.drawText("Arrastra para mover · pellizca para tamaño", getWidth() / 2f, dp(28), textPaint);
            }
        }

        private void drawShape(Canvas canvas, Btn b, float cx, float cy, float r, RectF rect) {
            if (b.rect) canvas.drawRoundRect(rect, r * 0.6f, r * 0.6f, paint);
            else canvas.drawCircle(cx, cy, r, paint);
        }

        private float pointerDistance(MotionEvent e) {
            float dx = e.getX(0) - e.getX(1), dy = e.getY(0) - e.getY(1);
            return (float) Math.sqrt(dx * dx + dy * dy);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            if (editMode) {
                float x = e.getX(), y = e.getY();
                if (action == MotionEvent.ACTION_DOWN) {
                    dragIndex = -1;
                    float best = Float.MAX_VALUE;
                    for (int i = 0; i < btns.length; i++) {
                        if (!visible(i)) continue;
                        float dx = x - btns[i].fx * getWidth();
                        float dy = y - btns[i].fy * getHeight();
                        float dist = dx * dx + dy * dy;
                        if (dist < best) { best = dist; dragIndex = i; }
                    }
                    invalidate();
                } else if (action == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() >= 2 && dragIndex >= 0) {
                    pinchStartDist = pointerDistance(e);
                    pinchStartScale = btns[dragIndex].scale;
                } else if (action == MotionEvent.ACTION_MOVE && dragIndex >= 0) {
                    if (e.getPointerCount() >= 2 && pinchStartDist > 0) {
                        float ratio = pointerDistance(e) / pinchStartDist;
                        btns[dragIndex].scale = Math.max(0.6f, Math.min(1.8f, pinchStartScale * ratio));
                    } else if (e.getPointerCount() == 1) {
                        btns[dragIndex].fx = Math.max(0.03f, Math.min(0.97f, x / Math.max(1, getWidth())));
                        btns[dragIndex].fy = Math.max(0.03f, Math.min(0.97f, y / Math.max(1, getHeight())));
                    }
                    invalidate();
                } else if (action == MotionEvent.ACTION_POINTER_UP) {
                    pinchStartDist = 0;
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    // Guardar al soltar también, por si sale sin terminar el modo edición
                    if (dragIndex >= 0) {
                        Btn b = btns[dragIndex];
                        String key = prefs.perfilPorJuego() ? romFile.getName() + ":" + b.label : b.label;
                        prefs.set("posx:" + key, b.fx); prefs.set("posy:" + key, b.fy);
                        prefs.set("bscale:" + key, b.scale);
                    }
                    dragIndex = -1; pinchStartDist = 0; invalidate();
                }
                return true;
            }
            boolean[] now = new boolean[btns.length];
            if (action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL) {
                for (int p = 0; p < e.getPointerCount(); p++) {
                    float x = e.getX(p), y = e.getY(p);
                    for (int i = 0; i < btns.length; i++) {
                        if (!visible(i)) continue;
                        Btn b = btns[i];
                        float cx = b.fx * getWidth(), cy = b.fy * getHeight(), r = radius(b);
                        float dx = x - cx, dy = y - cy;
                        float hitR = r * (b.rect ? 1.6f : 1.25f);
                        if (dx * dx + dy * dy <= hitR * hitR) now[i] = true;
                    }
                }
            }
            boolean changed = false;
            for (int i = 0; i < btns.length; i++) {
                if (now[i] != pressed[i]) {
                    pressed[i] = now[i];
                    changed = true;
                    if (now[i] && prefs.vibracion() && vibrator != null) {
                        vibrator.vibrate(VibrationEffect.createOneShot(15,
                                VibrationEffect.DEFAULT_AMPLITUDE));
                    }
                }
            }
            if (changed) { publishButtons(); invalidate(); }
            return true;
        }
    }
}
