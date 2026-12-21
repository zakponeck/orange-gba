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
        screen.setScaleType(ImageView.ScaleType.FIT_CENTER);
        bitmap = Bitmap.createBitmap(240, 160, Bitmap.Config.RGB_565);
        frameBuffer = ByteBuffer.allocateDirect(240 * 160 * 2).order(ByteOrder.nativeOrder());
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        slp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        root.addView(screen, slp);

        ControlsView controls = new ControlsView(this);
        root.addView(controls, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.END);
        top.setPadding(dp(8), dp(8), dp(8), 0);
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
            for (int i = 0; i < speed; i++) Native.runFrame();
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
                Bitmap toShow = bitmap;
                runOnUiThread(() -> {
                    screen.setImageBitmap(toShow);
                    screen.setScaleType(ImageView.ScaleType.FIT_CENTER);
                });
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

    private void persistSave() {
        try {
            byte[] data = Native.getSaveRam();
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
                speed == 1 ? "⏩ Avance rápido x2" : "▶ Velocidad normal",
                "💾 Guardar estado", "📂 Cargar estado",
                "↺ Reiniciar juego",
                "🕹 Estilo de botones: " + Prefs.ESTILOS_BOTON[prefs.estiloBoton()],
                "🚪 Salir (guarda partida)"};
        new AlertDialog.Builder(this)
                .setTitle(romFile.getName())
                .setItems(opts, (d, w) -> {
                    switch (w) {
                        case 0: paused = !wasPaused; break;
                        case 1: speed = speed == 1 ? 2 : 1; paused = wasPaused; break;
                        case 2: chooseSlot(true); break;
                        case 3: chooseSlot(false); break;
                        case 4: Native.reset(); paused = wasPaused; break;
                        case 5:
                            new AlertDialog.Builder(this).setTitle("Estilo de botones")
                                    .setSingleChoiceItems(Prefs.ESTILOS_BOTON, prefs.estiloBoton(),
                                            (dd, ww) -> {
                                                prefs.set("estiloBoton", ww);
                                                dd.dismiss(); recreate();
                                            }).show();
                            break;
                        case 6: finish(); break;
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
                        byte[] data = Native.serialize();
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
                                if (read > 0 && Native.unserialize(data))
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

    @Override protected void onPause() {
        super.onPause();
        persistSave();
    }

    @Override protected void onDestroy() {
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
            int id; String label; float fx, fy; int r; boolean rect;
            Btn(int id, String label, float fx, float fy, int r, boolean rect) {
                this.id = id; this.label = label; this.fx = fx; this.fy = fy; this.r = r; this.rect = rect;
            }
        }
        private final Btn[] btns = {
                new Btn(Native.UP, "▲", 0.16f, 0.66f, 30, false),
                new Btn(Native.DOWN, "▼", 0.16f, 0.84f, 30, false),
                new Btn(Native.LEFT, "◀", 0.07f, 0.75f, 30, false),
                new Btn(Native.RIGHT, "▶", 0.25f, 0.75f, 30, false),
                new Btn(Native.B, "B", 0.78f, 0.82f, 34, false),
                new Btn(Native.A, "A", 0.91f, 0.72f, 38, false),
                new Btn(Native.L, "L", 0.10f, 0.08f, 30, true),
                new Btn(Native.R, "R", 0.90f, 0.08f, 30, true),
                new Btn(Native.SELECT, "SELECT", 0.40f, 0.95f, 26, true),
                new Btn(Native.START, "START", 0.60f, 0.95f, 26, true),
        };
        private final boolean[] pressed = new boolean[btns.length];
        private Vibrator vibrator;

        ControlsView(Context c) {
            super(c);
            textPaint.setColor(Color.WHITE);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            vibrator = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        }

        private float radius(Btn b) {
            return dp(b.r) * prefs.tamanoBotones() / 100f;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int style = prefs.estiloBoton();
            int alpha = (int) (255 * prefs.opacidad() / 100f);
            int accent = Prefs.TEMA_ACENTO[prefs.tema()];
            for (int i = 0; i < btns.length; i++) {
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
            }
        }

        private void drawShape(Canvas canvas, Btn b, float cx, float cy, float r, RectF rect) {
            if (b.rect) canvas.drawRoundRect(rect, r * 0.6f, r * 0.6f, paint);
            else canvas.drawCircle(cx, cy, r, paint);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            boolean[] now = new boolean[btns.length];
            int action = e.getActionMasked();
            if (action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL) {
                for (int p = 0; p < e.getPointerCount(); p++) {
                    float x = e.getX(p), y = e.getY(p);
                    for (int i = 0; i < btns.length; i++) {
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
                    Native.setButton(btns[i].id, now[i]);
                    changed = true;
                    if (now[i] && prefs.vibracion() && vibrator != null) {
                        vibrator.vibrate(VibrationEffect.createOneShot(15,
                                VibrationEffect.DEFAULT_AMPLITUDE));
                    }
                }
            }
            if (changed) invalidate();
            return true;
        }
    }
}
