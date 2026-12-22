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
    private final ImageView[] screens = new ImageView[2];
    private final Bitmap[] bitmaps = new Bitmap[2];
    private final ByteBuffer[] buffers = new ByteBuffer[2];
    private final int[] touchMask = new int[2];
    private final int[] padMask = new int[2];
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

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        String rom1 = getIntent().getStringExtra("rom1");
        String rom2 = getIntent().getStringExtra("rom2");
        if (rom1 == null || rom2 == null) { finish(); return; }
        File saveDir = new File(getFilesDir(), "saves"); saveDir.mkdirs();
        String save1 = new File(saveDir, new File(rom1).getName() + ".sav").getAbsolutePath();
        String save2 = new File(saveDir, new File(rom2).getName() + ".p2.sav").getAbsolutePath();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF120A04);
        LinearLayout halves = new LinearLayout(this);
        halves.setOrientation(LinearLayout.HORIZONTAL);
        for (int p = 0; p < 2; p++) halves.addView(half(p, p == 0 ? rom1 : rom2),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        root.addView(halves);
        Button menu = new Button(this);
        menu.setText("☰");
        menu.setTextColor(Color.WHITE);
        menu.setBackground(circle(0xCC3A2410));
        menu.setContentDescription("Menú multijugador");
        menu.setOnClickListener(v -> showMenu());
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        mlp.topMargin = dp(4);
        root.addView(menu, mlp);
        setContentView(root);
        hideBars();

        new Thread(() -> {
            int ret = MultiplayerNative.load(rom1, rom2, save1, save2);
            if (destroyed) { if (ret >= 0) MultiplayerNative.unload(); return; }
            runOnUiThread(() -> {
                if (ret < 0) {
                    Toast.makeText(this, ret == -2
                            ? "No se puede mezclar GBA con GB/GBC en el cable link"
                            : "No se pudo iniciar el multijugador", Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                running = true;
                startAudio();
                startRender();
                Toast.makeText(this, "🔗 Cable link conectado · Jugador 1 izquierda, Jugador 2 derecha",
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
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setMaxWidth(dp(220));
        label.setTextColor(Color.WHITE);
        label.setTextSize(12);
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
        b.setMinHeight(dp(48));
        b.setTextColor(Color.WHITE);
        b.setTextSize(10);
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
        for (int p = 0; p < 2; p++)
            buffers[p] = ByteBuffer.allocateDirect(256 * 224 * 2).order(ByteOrder.nativeOrder());
        renderThread = new Thread(() -> {
            while (running) {
                if (paused || lifecyclePaused) {
                    try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                    continue;
                }
                boolean changed = false;
                for (int p = 0; p < 2; p++) {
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
                        if (screens[0] != null) screens[0].setImageBitmap(bitmaps[0]);
                        if (screens[1] != null) screens[1].setImageBitmap(bitmaps[1]);
                    });
                }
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

    private void showMenu() {
        boolean wasPaused = paused;
        setPausedUi(true);
        new AlertDialog.Builder(this)
                .setTitle("Multijugador local 🔗")
                .setItems(new String[]{
                        wasPaused ? "▶ Continuar" : "⏸ Pausar",
                        "↺ Reiniciar ambos juegos",
                        "ℹ Cómo se juega",
                        "🚪 Salir (guarda ambas partidas)"}, (d, w) -> {
                    switch (w) {
                        case 0: setPausedUi(!wasPaused); break;
                        case 1:
                            new AlertDialog.Builder(this)
                                    .setTitle("Reiniciar ambos juegos")
                                    .setMessage("Ambos juegos vuelven a empezar. "
                                            + "Las partidas guardadas no se borran, "
                                            + "pero el progreso no guardado se pierde.")
                                    .setPositiveButton("Reiniciar", (dd, ww) -> new Thread(() -> {
                                        MultiplayerNative.reset();
                                        runOnUiThread(() -> setPausedUi(wasPaused));
                                    }).start())
                                    .setNegativeButton("Cancelar", (dd, ww) -> setPausedUi(wasPaused))
                                    .setOnCancelListener(dd -> setPausedUi(wasPaused))
                                    .show();
                            break;
                        case 2:
                            new AlertDialog.Builder(this)
                                    .setTitle("Cómo se juega")
                                    .setMessage("Pantalla dividida en el mismo teléfono: Jugador 1 a la izquierda y Jugador 2 a la derecha, unidos por cable link emulado.\n\n"
                                            + "• Cada mitad tiene su cruceta, A/B, L/R, Select y Start táctiles (multitáctil).\n"
                                            + "• Con dos mandos Bluetooth/USB: el primero controla al Jugador 1 y el segundo al Jugador 2.\n"
                                            + "• En cada juego entra a su modo de enlace/intercambio como si hubiera cable conectado.\n"
                                            + "• El Jugador 1 usa su guardado normal y el Jugador 2 uno separado (.p2.sav), así pueden usar el mismo juego sin pisarse la partida.\n"
                                            + "• No se puede mezclar GBA con GB/GBC.\n\n"
                                            + "Núcleo mGBA de Jeffrey Pfau (endrift) y colaboradores, MPL-2.0.")
                                    .setPositiveButton("Entendido", (dd, ww) -> setPausedUi(wasPaused))
                                    .setOnCancelListener(dd -> setPausedUi(wasPaused))
                                    .show();
                            break;
                        case 3: finish(); break;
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
            p = padPlayer.size() >= 2 ? 1 : padPlayer.size();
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
        for (int p = 0; p < 2; p++) {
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
        super.onDestroy();
    }

    private static void joinQuietly(Thread t) {
        if (t == null) return;
        try { t.join(700); } catch (InterruptedException ignored) {}
    }
}
