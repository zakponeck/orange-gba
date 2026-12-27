package com.zakponeck.orangegba;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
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

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;

/**
 * Link por internet/WiFi para 3-4 jugadores GBA (2 sigue en WifiActivity).
 * Topología estrella: el anfitrión (Jugador 1) acepta a los invitados por
 * TCP, reparte ROMs/guardados de todos y reenvía por UDP los botones de
 * cada quien a los demás. Cada teléfono simula las 3-4 instancias mGBA
 * unidas por cable link (lockstep) y solo viajan entradas indexadas por
 * cuadro con retardo fijo, igual que el WiFi de 2 jugadores.
 * En internet el anfitrión reenvía TCP 47620 y UDP 47622 en su router o
 * todos usan VPN/Tailscale; sin servidor central no hay sala pública.
 * Núcleo mGBA de Jeffrey Pfau (endrift) y colaboradores, MPL-2.0.
 */
public class NetLinkActivity extends Activity {
    private final TapGate tapGate = new TapGate(); // v1.42 anti doble-toque
    private static final int TCP_PORT = 47620;
    private static final int UDP_PORT = 47622;
    private static final int MAGIC = 0x4F47424E; // "OGBN"
    private static final int DELAY = 10; // ~167 ms: internet es más lento que WiFi local
    private static final int RING = 8192;

    private boolean host;
    private int players = 4;
    private int localPlayer = 0;
    private File ownRom;
    private String peerIp;
    private TextView status;
    private volatile boolean alive = true;
    private volatile boolean destroyed = false;
    private volatile boolean running = false;
    private volatile boolean paused = false;
    private volatile boolean lifecyclePaused = false;
    private volatile boolean desyncWarned = false;
    private Thread renderThread, audioThread;
    private final java.util.concurrent.ExecutorService nativeExec =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    // Red estrella
    private DatagramSocket udp;
    private InetAddress hostAddr;                 // invitados: dirección del anfitrión
    private final InetAddress[] guestAddr = new InetAddress[4];   // anfitrión: UDP de cada invitado
    private final int[] guestUdpPort = new int[4];
    private volatile int currentMask = 0;
    private volatile int padMask = 0;
    private final int[] localInputs = new int[RING];
    private volatile int nextSample = DELAY;
    private final int[] contiguous = new int[4];
    private final boolean[][] remoteHave = new boolean[4][RING];
    private final int[] ackForMe = new int[4];    // lo que cada par confirmó de mis entradas
    private final long[] lastPacketAt = new long[4];
    private final boolean[] disconnectWarned = new boolean[4];
    private final Map<Integer, int[]> myHashes = new HashMap<>();
    private volatile int hashFrame = -1;
    private final int[] hashes = new int[4];

    // Pantalla/audio
    private final ImageView[] screens = new ImageView[4];
    private final Bitmap[] bitmaps = new Bitmap[4];
    private final ByteBuffer[] buffers = new ByteBuffer[4];
    private AudioTrack audio;
    private volatile boolean uiPending = false;
    private TextView netLabel;

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        host = getIntent().getBooleanExtra("host", true);
        players = Math.max(3, Math.min(4, getIntent().getIntExtra("players", 4)));
        peerIp = getIntent().getStringExtra("peerIp");
        String rom = getIntent().getStringExtra("rom");
        if (rom == null) { finish(); return; }
        ownRom = new File(rom);
        if (!ownRom.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".gba")) {
            Toast.makeText(this, "Link 3-4 solo GBA (GB/GBC máximo 2 por hardware)",
                    Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        for (int i = 0; i < 4; i++) { contiguous[i] = DELAY - 1; ackForMe[i] = DELAY - 1; }
        showLobby();
        if (host) startHost();
        else if (peerIp != null && peerIp.matches("\\d{1,3}(\\.\\d{1,3}){3}")) connectTo(peerIp);
        else fail("Falta la IP/código de sala del anfitrión");
    }

    // ---------- Lobby ----------
    private void showLobby() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF1A0F05);
        root.setPadding(dp(20), dp(20), dp(20), dp(20));
        Compat.applyInsets(root, dp(20), dp(20), dp(20), dp(20));
        TextView title = new TextView(this);
        title.setText("🌐 Link internet · " + players + " jugadores"
                + (host ? " · Crear sala" : " · Unirse"));
        title.setTextColor(0xFFFF8C1A); title.setTextSize(22);
        title.setMaxLines(2); title.setLineSpacing(0, 1.05f);
        root.addView(title);
        status = new TextView(this);
        status.setTextColor(Color.WHITE); status.setTextSize(15);
        status.setLineSpacing(0, 1.15f);
        status.setPadding(0, dp(12), 0, dp(12));
        root.addView(status);
        if (host) {
            String ip = ownIp();
            status.setText("Tu juego: " + ownRom.getName()
                    + "\nEsperando a " + (players - 1) + " invitados… (1/" + players + ")"
                    + "\nTu IP local: " + ip
                    + "\nCódigo de sala local: " + roomCode(ip, players)
                    + "\n\nMisma WiFi: comparte el código. Internet: comparte tu IP pública"
                    + " y reenvía TCP 47620 + UDP 47622 en tu router, o usen VPN/Tailscale"
                    + " y comparte tu IP de VPN. Los invitados eligen su juego GBA y se unen con el código.");
        } else {
            status.setText("Tu juego: " + ownRom.getName()
                    + "\nConectando con el anfitrión " + peerIp + "…"
                    + "\nLa partida arranca cuando estén los " + players + " jugadores.");
        }
        Button cancel = lobbyButton("✕ Cancelar y volver");
        cancel.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        root.addView(cancel, lp);
        setContentView(root);
        root.requestApplyInsets();
    }

    private Button lobbyButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setMinHeight(dp(52));
        b.setMaxLines(2); b.setLineSpacing(0, 1.05f);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFF7A00); bg.setCornerRadius(dp(20));
        b.setBackground(bg);
        b.setPadding(dp(16), dp(6), dp(16), dp(6));
        return b;
    }

    static String roomCode(String ip, int players) {
        try {
            String[] p = ip.split("\\.");
            byte[] bytes = new byte[4];
            for (int i = 0; i < 4; i++) bytes[i] = (byte) Integer.parseInt(p[i]);
            return "OGB" + players + "-" + android.util.Base64.encodeToString(bytes,
                    android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE).replace("=", "");
        } catch (Exception e) { return ""; }
    }

    /** Devuelve {ip, jugadores} o null. Acepta código OGB3-/OGB4-/OGB- o IP sola. */
    static String[] decodeRoom(String code) {
        if (code == null) return null;
        code = code.trim();
        if (code.matches("\\d{1,3}(\\.\\d{1,3}){3}")) return new String[]{code, "4"};
        try {
            String up = code.toUpperCase(java.util.Locale.ROOT);
            int players = 4;
            if (up.startsWith("OGB3-")) { players = 3; code = code.substring(5); }
            else if (up.startsWith("OGB4-")) { players = 4; code = code.substring(5); }
            else if (up.startsWith("OGB-")) code = code.substring(4);
            else return null;
            byte[] b = android.util.Base64.decode(code, android.util.Base64.URL_SAFE);
            if (b.length != 4) return null;
            return new String[]{(b[0] & 255) + "." + (b[1] & 255) + "."
                    + (b[2] & 255) + "." + (b[3] & 255), String.valueOf(players)};
        } catch (Exception e) { return null; }
    }

    private String ownIp() {
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs.hasMoreElements()) {
                Enumeration<InetAddress> addrs = ifs.nextElement().getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (!a.isLoopbackAddress() && a.isSiteLocalAddress()
                            && a.getHostAddress().indexOf(':') < 0)
                        return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return "desconocida";
    }

    private void fail(String msg) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            if (status != null && !running) status.setText(msg);
        });
    }

    private void setStatus(String msg) {
        runOnUiThread(() -> { if (status != null && !running) status.setText(msg); });
    }

    // ---------- Intercambio de ROMs/guardados ----------
    private static class RomBundle {
        String name; byte[] rom; byte[] save;
    }

    private byte[] readAll(File f) throws Exception {
        if (f == null || !f.exists()) return new byte[0];
        if (f.length() > 64L * 1024 * 1024) throw new Exception("Archivo demasiado grande");
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] data = new byte[(int) f.length()];
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n < 0) break;
                off += n;
            }
            return data;
        }
    }

    private void writeAll(File f, byte[] data) throws Exception {
        f.getParentFile().mkdirs();
        File tmp = new File(f.getAbsolutePath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!tmp.renameTo(f)) {
            try (FileOutputStream out = new FileOutputStream(f)) { out.write(data); }
            tmp.delete();
        }
    }

    private RomBundle ownBundle() throws Exception {
        RomBundle b = new RomBundle();
        b.name = ownRom.getName();
        b.rom = RomLoader.load(this, ownRom);
        File saveDir = new File(getFilesDir(), "saves"); saveDir.mkdirs();
        b.save = readAll(new File(saveDir, ownRom.getName() + ".sav"));
        return b;
    }

    private void writeBundle(DataOutputStream out, RomBundle b) throws Exception {
        out.writeUTF(b.name);
        out.writeInt(b.rom.length); out.write(b.rom);
        out.writeInt(b.save.length); out.write(b.save);
    }

    private RomBundle readBundle(DataInputStream in) throws Exception {
        RomBundle b = new RomBundle();
        b.name = new File(in.readUTF()).getName();
        if (!b.name.toLowerCase(java.util.Locale.ROOT).endsWith(".gba"))
            throw new Exception("Link 3-4 solo acepta juegos GBA");
        int romLen = in.readInt();
        if (romLen <= 0 || romLen > 64 * 1024 * 1024) throw new Exception("ROM inválida");
        b.rom = new byte[romLen]; in.readFully(b.rom);
        int saveLen = in.readInt();
        if (saveLen < 0 || saveLen > 4 * 1024 * 1024) throw new Exception("Guardado inválido");
        b.save = new byte[saveLen]; in.readFully(b.save);
        return b;
    }

    private void startHost() {
        new Thread(() -> {
            RomBundle[] roster = new RomBundle[players];
            Socket[] guestSockets = new Socket[players];
            try {
                roster[0] = ownBundle();
                try (ServerSocket server = new ServerSocket(TCP_PORT)) {
                    server.setSoTimeout(1000);
                    int joined = 1;
                    while (alive && !running && joined < players) {
                        Socket socket = null;
                        try { socket = server.accept(); } catch (Exception ignored) {}
                        if (socket == null) continue;
                        try {
                            socket.setTcpNoDelay(true);
                            socket.setSoTimeout(30000);
                            DataInputStream in = new DataInputStream(socket.getInputStream());
                            if (in.readInt() != MAGIC) throw new Exception("No es Orange GBA");
                            int wantPlayers = in.readInt();
                            if (wantPlayers != players)
                                throw new Exception("La sala es de " + players + " jugadores");
                            roster[joined] = readBundle(in);
                            guestSockets[joined] = socket;
                            joined++;
                            final int now = joined;
                            setStatus("Tu juego: " + ownRom.getName()
                                    + "\nJugadores conectados: " + now + "/" + players
                                    + (now < players ? "\nEsperando a los demás…" : "\n¡Sala completa! Repartiendo juegos…"));
                        } catch (Exception e) {
                            try { socket.close(); } catch (Exception ignored) {}
                            fail("Un invitado no pudo unirse: " + e.getMessage()
                                    + "\nSigo esperando invitados.");
                        }
                    }
                }
                if (!alive || roster[players - 1] == null) return;
                udp = new DatagramSocket(UDP_PORT);
                // Repartir la lista completa: cada invitado recibe su número
                // y las ROMs/guardados de todos en orden de jugador.
                for (int i = 1; i < players; i++) {
                    DataOutputStream out = new DataOutputStream(guestSockets[i].getOutputStream());
                    out.writeInt(MAGIC);
                    out.writeInt(players);
                    out.writeInt(i);
                    for (int p = 0; p < players; p++) writeBundle(out, roster[p]);
                    out.flush();
                    guestSockets[i].close();
                }
                localPlayer = 0;
                startGame(roster);
            } catch (Exception e) {
                for (Socket s : guestSockets) if (s != null)
                    try { s.close(); } catch (Exception ignored) {}
                if (alive && !running)
                    fail("No se pudo crear la sala: " + e.getMessage());
            }
        }).start();
    }

    private void connectTo(String ip) {
        new Thread(() -> {
            try {
                hostAddr = InetAddress.getByName(ip);
                Socket socket = new Socket();
                socket.connect(new java.net.InetSocketAddress(ip, TCP_PORT), 8000);
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(120000); // esperar a que la sala se llene
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                DataInputStream in = new DataInputStream(socket.getInputStream());
                out.writeInt(MAGIC);
                out.writeInt(players);
                writeBundle(out, ownBundle());
                out.flush();
                setStatus("Tu juego: " + ownRom.getName()
                        + "\nConectado. Esperando a que se llene la sala de "
                        + players + " jugadores…");
                if (in.readInt() != MAGIC) throw new Exception("El anfitrión no es Orange GBA");
                int rosterPlayers = in.readInt();
                if (rosterPlayers != players)
                    throw new Exception("La sala es de " + rosterPlayers + " jugadores");
                localPlayer = in.readInt();
                RomBundle[] roster = new RomBundle[players];
                for (int p = 0; p < players; p++) roster[p] = readBundle(in);
                socket.close();
                udp = new DatagramSocket();
                startGame(roster);
            } catch (Exception e) {
                if (alive && !running)
                    fail("No se pudo unir a la sala: " + e.getMessage()
                            + "\nRevisa IP/código, que el anfitrión haya creado sala de "
                            + players + " y, en internet, puertos TCP 47620 + UDP 47622 o VPN.");
            }
        }).start();
    }

    // ---------- Juego ----------
    private void startGame(RomBundle[] roster) {
        try {
            File dir = new File(getCacheDir(), "netlink"); dir.mkdirs();
            File saveDir = new File(getFilesDir(), "saves"); saveDir.mkdirs();
            String[] roms = new String[players];
            String[] saves = new String[players];
            String[] names = new String[players];
            for (int p = 0; p < players; p++) {
                names[p] = roster[p].name;
                if (p == localPlayer) {
                    roms[p] = RomLoader.materializeTemp(this, ownRom).getAbsolutePath();
                    saves[p] = new File(saveDir, ownRom.getName() + ".sav").getAbsolutePath();
                } else {
                    File rom = new File(dir, "p" + (p + 1) + "-" + roster[p].name);
                    File save = new File(dir, "p" + (p + 1) + ".sav");
                    writeAll(rom, roster[p].rom);
                    writeAll(save, roster[p].save);
                    roms[p] = rom.getAbsolutePath();
                    saves[p] = save.getAbsolutePath();
                }
            }
            MultiplayerNative.setNetplay(true);
            MultiplayerNative.setAudioPlayer(localPlayer);
            for (int f = 0; f < DELAY; f++)
                for (int p = 0; p < players; p++) {
                    MultiplayerNative.pushInput(p, f, 0);
                    remoteHave[p][f % RING] = true;
                }
            runOnUiThread(() -> buildGameUi(names));
            new Thread(() -> {
                int ret = MultiplayerNative.loadN(roms, saves, 0);
                if (ret < 0) {
                    MultiplayerNative.setNetplay(false);
                    if (udp != null) udp.close();
                    fail(ret == -2 ? "No se puede mezclar GBA con GB/GBC en el cable link"
                            : "No se pudo iniciar el link de " + players + " jugadores");
                    runOnUiThread(this::finish);
                    return;
                }
                if (destroyed) {
                    MultiplayerNative.unload();
                    MultiplayerNative.setNetplay(false);
                    return;
                }
                running = true;
                long now = System.currentTimeMillis();
                for (int p = 0; p < players; p++) lastPacketAt[p] = now;
                startAudio();
                startRender();
                new Thread(this::netLoop).start();
                new Thread(this::receiveLoop).start();
                runOnUiThread(() -> Toast.makeText(this,
                        "🌐 Link conectado · eres el Jugador " + (localPlayer + 1)
                                + " de " + players, Toast.LENGTH_LONG).show());
            }).start();
        } catch (Exception e) {
            fail("No se pudo preparar la partida: " + e.getMessage());
        }
    }

    private GradientDrawable circle(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke(dp(2), 0xFFFF8C1A);
        return g;
    }

    private void buildGameUi(String[] names) {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF120A04);
        Compat.applyInsets(root, 0, 0, 0, 0);
        ImageView own = new ImageView(this);
        own.setScaleType(ImageView.ScaleType.FIT_CENTER);
        own.setBackgroundColor(Color.BLACK);
        screens[localPlayer] = own;
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        slp.bottomMargin = dp(70); slp.leftMargin = dp(120); slp.rightMargin = dp(120);
        slp.topMargin = dp(64);
        root.addView(own, slp);

        // Pantallas de los demás en miniatura arriba.
        LinearLayout thumbs = new LinearLayout(this);
        thumbs.setOrientation(LinearLayout.HORIZONTAL);
        thumbs.setGravity(Gravity.CENTER);
        for (int p = 0; p < players; p++) {
            if (p == localPlayer) continue;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackgroundColor(Color.BLACK);
            iv.setContentDescription("Pantalla del Jugador " + (p + 1));
            screens[p] = iv;
            cell.addView(iv, new LinearLayout.LayoutParams(dp(110), dp(74)));
            TextView label = new TextView(this);
            label.setText("J" + (p + 1) + " · " + names[p]);
            label.setTextColor(Color.WHITE); label.setTextSize(11);
            label.setMaxLines(1);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            cell.addView(label, new LinearLayout.LayoutParams(dp(110),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = dp(4); clp.rightMargin = dp(4);
            thumbs.addView(cell, clp);
        }
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tlp.topMargin = dp(4);
        root.addView(thumbs, tlp);

        netLabel = new TextView(this);
        netLabel.setTextColor(Color.WHITE); netLabel.setTextSize(13);
        netLabel.setPadding(dp(10), dp(4), dp(10), dp(4));
        netLabel.setBackgroundColor(0x88000000);
        netLabel.setMaxLines(2);
        netLabel.setLineSpacing(0, 1.05f);
        netLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        netLabel.setMaxWidth(dp(300));
        netLabel.setText("Jugador " + (localPlayer + 1) + "/" + players
                + " · " + ownRom.getName());
        root.addView(netLabel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START));

        Button menu = new Button(this);
        menu.setText("☰"); menu.setTextColor(Color.WHITE);
        menu.setBackground(circle(0xCC3A2410));
        menu.setContentDescription("Menú link internet");
        menu.setOnClickListener(v -> showMenu());
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(dp(52), dp(52),
                Gravity.TOP | Gravity.END);
        mlp.topMargin = dp(4); mlp.rightMargin = dp(4);
        root.addView(menu, mlp);

        root.addView(padButton("▲", MultiplayerNative.UP), bottomLeft(dp(58), dp(118)));
        root.addView(padButton("▼", MultiplayerNative.DOWN), bottomLeft(dp(58), dp(6)));
        root.addView(padButton("◀", MultiplayerNative.LEFT), bottomLeft(dp(2), dp(62)));
        root.addView(padButton("▶", MultiplayerNative.RIGHT), bottomLeft(dp(114), dp(62)));
        root.addView(padButton("B", MultiplayerNative.B), bottomRight(dp(76), dp(10)));
        root.addView(padButton("A", MultiplayerNative.A), bottomRight(dp(10), dp(58)));
        root.addView(padButton("L", MultiplayerNative.L), bottomLeft(dp(10), dp(182)));
        root.addView(padButton("R", MultiplayerNative.R), bottomRight(dp(10), dp(182)));
        LinearLayout center = new LinearLayout(this);
        center.addView(smallButton("SELECT", MultiplayerNative.SELECT));
        center.addView(smallButton("START", MultiplayerNative.START));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        clp.bottomMargin = dp(2);
        root.addView(center, clp);
        setContentView(root);
        hideBars();
    }

    private FrameLayout.LayoutParams bottomLeft(int left, int bottom) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(56), dp(56),
                Gravity.BOTTOM | Gravity.START);
        lp.leftMargin = left; lp.bottomMargin = bottom;
        return lp;
    }

    private FrameLayout.LayoutParams bottomRight(int right, int bottom) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(60), dp(60),
                Gravity.BOTTOM | Gravity.END);
        lp.rightMargin = right; lp.bottomMargin = bottom;
        return lp;
    }

    private Button padButton(String text, int key) {
        Button b = new Button(this);
        b.setText(text); b.setContentDescription("Botón " + text);
        b.setTextColor(Color.WHITE); b.setTextSize(16);
        b.setAllCaps(false); b.setBackground(circle(0x663A2410));
        b.setPadding(0, 0, 0, 0);
        b.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) currentMask |= key;
            else if (e.getActionMasked() == MotionEvent.ACTION_UP
                    || e.getActionMasked() == MotionEvent.ACTION_CANCEL) currentMask &= ~key;
            return true;
        });
        return b;
    }

    private Button smallButton(String text, int key) {
        Button b = new Button(this);
        b.setText(text); b.setContentDescription("Botón " + text);
        b.setMinHeight(dp(48)); b.setMinWidth(dp(76));
        b.setTextColor(Color.WHITE); b.setTextSize(11);
        b.setAllCaps(false);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x663A2410); g.setCornerRadius(dp(14));
        g.setStroke(dp(1), 0xFFFF8C1A);
        b.setBackground(g);
        b.setPadding(dp(10), dp(2), dp(10), dp(2));
        b.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) currentMask |= key;
            else if (e.getActionMasked() == MotionEvent.ACTION_UP
                    || e.getActionMasked() == MotionEvent.ACTION_CANCEL) currentMask &= ~key;
            return true;
        });
        return b;
    }

    private void startRender() {
        for (int p = 0; p < players; p++)
            buffers[p] = ByteBuffer.allocateDirect(256 * 224 * 2).order(ByteOrder.nativeOrder());
        renderThread = new Thread(() -> {
            while (running) {
                if (paused || lifecyclePaused) {
                    try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                    continue;
                }
                boolean changed = false;
                for (int p = 0; p < players; p++) {
                    int wh = MultiplayerNative.copyFrame(p, buffers[p]);
                    int w = wh & 0xFFFF, h = wh >>> 16;
                    if (w <= 0 || h <= 0) continue;
                    if (bitmaps[p] == null || bitmaps[p].getWidth() != w
                            || bitmaps[p].getHeight() != h)
                        bitmaps[p] = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
                    buffers[p].rewind();
                    buffers[p].limit(w * h * 2);
                    bitmaps[p].copyPixelsFromBuffer(buffers[p]);
                    changed = true;
                }
                if (changed && !uiPending) {
                    uiPending = true;
                    runOnUiThread(() -> {
                        uiPending = false;
                        for (int p = 0; p < players; p++)
                            if (screens[p] != null) screens[p].setImageBitmap(bitmaps[p]);
                    });
                }
                try { Thread.sleep(16); } catch (InterruptedException ignored) {}
            }
        }, "orange-netlink-render");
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
                int n = paused ? 0 : MultiplayerNative.drainAudio(buf);
                if (n > 0) audio.write(buf, 0, n);
                else try { Thread.sleep(10); } catch (InterruptedException ignored) {}
            }
        }, "orange-netlink-audio");
        audioThread.start();
    }

    // ---------- Red de entradas (estrella con relay del anfitrión) ----------
    private void netLoop() {
        int lastHashAt = 0;
        while (running) {
            int completed = MultiplayerNative.netFrame(localPlayer);
            while (nextSample - DELAY <= completed) {
                int mask = currentMask | padMask;
                localInputs[nextSample % RING] = mask;
                MultiplayerNative.pushInput(localPlayer, nextSample, mask);
                nextSample++;
            }
            if (completed - lastHashAt >= 180 && completed > 0) {
                lastHashAt = completed;
                int f = completed - 1;
                for (int p = 0; p < players; p++) hashes[p] = MultiplayerNative.frameHash(p, f);
                hashFrame = f;
                synchronized (myHashes) {
                    myHashes.put(f, hashes.clone());
                    myHashes.keySet().removeIf(k -> k < f - 1800);
                }
            }
            sendInputPacket();
            long now = System.currentTimeMillis();
            for (int p = 0; p < players; p++) {
                if (p == localPlayer) continue;
                if (!disconnectWarned[p] && now - lastPacketAt[p] > 8000) {
                    disconnectWarned[p] = true;
                    final int who = p;
                    abortDisconnectedSession("Se perdió el Jugador " + (who + 1)
                            + "; la partida se detuvo");
                    break;
                }
            }
            try { Thread.sleep(8); } catch (InterruptedException ignored) {}
        }
    }

    private void sendRaw(byte[] data, int len, int exceptPlayer) {
        try {
            if (host) {
                for (int p = 1; p < players; p++) {
                    if (p == exceptPlayer || guestAddr[p] == null) continue;
                    udp.send(new DatagramPacket(data, len, guestAddr[p], guestUdpPort[p]));
                }
            } else if (hostAddr != null) {
                udp.send(new DatagramPacket(data, len, hostAddr, UDP_PORT));
            }
        } catch (Exception ignored) {}
    }

    private final byte[] sendBuf = new byte[64 + 64 * 2];

    private void sendInputPacket() {
        try {
            int minAck = Integer.MAX_VALUE;
            for (int p = 0; p < players; p++)
                if (p != localPlayer) minAck = Math.min(minAck, ackForMe[p]);
            if (minAck == Integer.MAX_VALUE) minAck = DELAY - 1;
            int start = Math.max(minAck + 1, nextSample - 64);
            int count = Math.min(64, Math.max(0, nextSample - start));
            ByteBuffer bb = ByteBuffer.wrap(sendBuf);
            bb.putShort((short) 0x4F47); bb.put((byte) 1);
            bb.put((byte) localPlayer); bb.put((byte) players);
            for (int p = 0; p < 4; p++) bb.putInt(contiguous[p]);
            bb.putInt(start); bb.put((byte) count);
            for (int i = 0; i < count; i++) bb.putShort((short) localInputs[(start + i) % RING]);
            bb.putInt(hashFrame);
            for (int p = 0; p < players; p++) bb.putInt(hashes[p]);
            sendRaw(sendBuf, bb.position(), -1);
        } catch (Exception ignored) {}
    }

    private void sendControl(int code) {
        ByteBuffer bb = ByteBuffer.allocate(6);
        bb.putShort((short) 0x4F47); bb.put((byte) 2);
        bb.put((byte) localPlayer); bb.put((byte) players); bb.put((byte) code);
        byte[] data = bb.array();
        for (int i = 0; i < 3; i++) sendRaw(data, data.length, -1);
    }

    private void receiveLoop() {
        byte[] buf = new byte[512];
        while (running) {
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            try { udp.receive(packet); } catch (Exception e) { break; }
            int len = packet.getLength();
            if (len < 5) continue;
            ByteBuffer bb = ByteBuffer.wrap(buf, 0, len);
            if (bb.getShort() != (short) 0x4F47) continue;
            int type = bb.get();
            int sender = bb.get();
            int packetPlayers = bb.get();
            if (sender < 0 || sender >= players || sender == localPlayer
                    || packetPlayers != players) continue;
            if (host) {
                // Aprender/actualizar la dirección UDP del invitado (NAT).
                guestAddr[sender] = packet.getAddress();
                guestUdpPort[sender] = packet.getPort();
                // Relay a los demás invitados tal cual.
                byte[] copy = java.util.Arrays.copyOf(buf, len);
                sendRaw(copy, len, sender);
            } else if (hostAddr == null || !hostAddr.equals(packet.getAddress())
                    || packet.getPort() != UDP_PORT) {
                continue;
            }
            if (type == 2) {
                if (bb.remaining() != 1) continue;
                lastPacketAt[sender] = System.currentTimeMillis();
                disconnectWarned[sender] = false;
                int code = bb.get();
                if (code == 1) setPausedBoth(true, "⏸ El Jugador " + (sender + 1) + " pausó");
                else if (code == 2) setPausedBoth(false, "▶ El Jugador " + (sender + 1) + " continuó");
                else if (code == 3) runOnUiThread(() -> {
                    Toast.makeText(this, "El Jugador " + (sender + 1) + " salió de la partida",
                            Toast.LENGTH_LONG).show();
                    setPausedBoth(true, null);
                });
                continue;
            }
            if (type != 1 || bb.remaining() < 16 + 4 + 1) continue;
            int[] acks = new int[4];
            for (int p = 0; p < 4; p++) acks[p] = bb.getInt();
            if (acks[localPlayer] > ackForMe[sender]) ackForMe[sender] = acks[localPlayer];
            int start = bb.getInt();
            int count = bb.get() & 0xFF;
            if (!SafeLogic.validFramePayloadLength(bb.remaining(), 4 + players * 4, count)
                    || !SafeLogic.validFrameWindow(start, count, contiguous[sender],
                    nextSample, RING, 64)) continue;
            lastPacketAt[sender] = System.currentTimeMillis();
            disconnectWarned[sender] = false;
            for (int i = 0; i < count; i++) {
                int mask = bb.getShort() & 0xFFFF;
                int frame = start + i;
                if (frame > contiguous[sender] && !remoteHave[sender][frame % RING]) {
                    remoteHave[sender][frame % RING] = true;
                    MultiplayerNative.pushInput(sender, frame, mask);
                }
            }
            while (remoteHave[sender][(contiguous[sender] + 1) % RING]) contiguous[sender]++;
            if (bb.remaining() >= 4 + players * 4) {
                int hf = bb.getInt();
                int[] remoteHashes = new int[players];
                for (int p = 0; p < players; p++) remoteHashes[p] = bb.getInt();
                if (hf > 0 && !desyncWarned) {
                    int[] mine;
                    synchronized (myHashes) { mine = myHashes.get(hf); }
                    if (mine != null) {
                        for (int p = 0; p < players; p++) {
                            if (mine[p] != remoteHashes[p]) {
                                desyncWarned = true;
                                runOnUiThread(() -> Toast.makeText(this,
                                        "⚠ Desincronización detectada: las partidas ya no coinciden. "
                                                + "Salgan y vuelvan a conectar.",
                                        Toast.LENGTH_LONG).show());
                                break;
                            }
                        }
                    }
                }
            }
        }
    }

    private void setPausedBoth(boolean p, String msg) {
        paused = p;
        if (running) nativeExec.execute(() -> MultiplayerNative.setPaused(p));
        if (msg != null) runOnUiThread(() ->
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show());
    }

    private void abortDisconnectedSession(String msg) {
        if (!running) return;
        running = false;
        paused = true;
        if (udp != null) udp.close();
        nativeExec.execute(() -> {
            MultiplayerNative.abortNetplay();
            MultiplayerNative.unload();
            MultiplayerNative.setNetplay(false);
        });
        runOnUiThread(() -> {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            if (!isFinishing() && !isDestroyed()) finish();
        });
    }

    private void showMenu() {
        if (!tapGate.tryAcquire("menu", android.os.SystemClock.elapsedRealtime(), 700)) return;
        new AlertDialog.Builder(this)
                .setTitle("Link internet " + players + " jugadores 🌐")
                .setItems(new String[]{
                        paused ? "▶ Continuar (todos)" : "⏸ Pausar (todos)",
                        "ℹ Cómo se juega",
                        "🚪 Salir (guarda tu partida)"}, (d, w) -> {
                    switch (w) {
                        case 0:
                            sendControl(paused ? 2 : 1);
                            setPausedBoth(!paused, null);
                            break;
                        case 1:
                            new AlertDialog.Builder(this)
                                    .setTitle("Cómo se juega")
                                    .setMessage(players + " teléfonos unidos por cable link emulado; "
                                            + "el anfitrión reenvía los botones de todos. Cada quien ve "
                                            + "su pantalla grande y las demás en miniatura.\n\n"
                                            + "• Solo juegos GBA (GB/GBC máximo 2 por hardware).\n"
                                            + "• En cada juego entra a su modo de enlace como si hubiera cable.\n"
                                            + "• Los botones viajan con ~167 ms de retardo fijo para internet.\n"
                                            + "• Tu guardado es el tuyo; los de los demás no se tocan.\n"
                                            + "• Internet: el anfitrión reenvía TCP 47620 + UDP 47622 o usen VPN/Tailscale. "
                                            + "Si el anfitrión sale, la partida se detiene.\n\n"
                                            + "Núcleo mGBA de Jeffrey Pfau (endrift) y colaboradores, MPL-2.0.")
                                    .setPositiveButton("Entendido", null)
                                    .show();
                            break;
                        case 2: finish(); break;
                    }
                })
                .show();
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
        if (key != 0) { padMask |= key; return true; }
        return super.onKeyDown(keyCode, event);
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        int key = padKey(keyCode);
        if (key != 0) { padMask &= ~key; return true; }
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
            int dirs = MultiplayerNative.LEFT | MultiplayerNative.RIGHT
                    | MultiplayerNative.UP | MultiplayerNative.DOWN;
            padMask &= ~dirs;
            if (x < -0.45f) padMask |= MultiplayerNative.LEFT;
            if (x > 0.45f) padMask |= MultiplayerNative.RIGHT;
            if (y < -0.45f) padMask |= MultiplayerNative.UP;
            if (y > 0.45f) padMask |= MultiplayerNative.DOWN;
            return true;
        }
        return super.onGenericMotionEvent(event);
    }

    @Override protected void onPause() {
        super.onPause();
        currentMask = 0; padMask = 0;
        if (running && !paused) {
            lifecyclePaused = true;
            sendControl(1);
            setPausedBoth(true, null);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (running) hideBars();
        if (running && lifecyclePaused) {
            lifecyclePaused = false;
            sendControl(2);
            setPausedBoth(false, null);
        }
    }

    @Override protected void onDestroy() {
        alive = false;
        destroyed = true;
        if (running) sendControl(3);
        boolean wasRunning = running;
        running = false;
        if (udp != null) udp.close();
        if (audio != null) { try { audio.stop(); audio.release(); } catch (Exception ignored) {} }
        joinQuietly(renderThread);
        joinQuietly(audioThread);
        if (wasRunning) nativeExec.execute(() -> {
            MultiplayerNative.unload();
            MultiplayerNative.setNetplay(false);
        });
        nativeExec.shutdown();
        RomLoader.releaseTemps(this);
        super.onDestroy();
    }

    private static void joinQuietly(Thread t) {
        if (t == null) return;
        try { t.join(700); } catch (InterruptedException ignored) {}
    }
}
