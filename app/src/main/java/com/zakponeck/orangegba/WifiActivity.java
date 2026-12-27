package com.zakponeck.orangegba;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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
import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Intent;
import android.content.pm.PackageManager;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

/**
 * Multijugador WiFi entre dos teléfonos en la misma red local.
 * Ambos teléfonos simulan las dos instancias mGBA unidas por cable link
 * (lockstep) y solo intercambian los botones por UDP, indexados por cuadro
 * con un retardo fijo. Así la latencia del cable no depende del WiFi.
 * Núcleo mGBA de Jeffrey Pfau (endrift) y colaboradores, MPL-2.0.
 */
public class WifiActivity extends Activity {
    private final TapGate tapGate = new TapGate(); // v1.42 anti doble-toque
    private static final int TCP_PORT = 47620;
    private static final int DISCOVERY_PORT = 47621;
    private static final int UDP_PORT = 47622;
    private static final int MAGIC = 0x4F474257; // "OGBW"
    private static final int DELAY = 6; // cuadros de retardo de entrada (~100 ms)
    private static final int RING = 8192;

    private boolean host;
    private boolean bluetooth = false;
    private static final UUID BT_UUID = UUID.fromString("4f474257-4f72-616e-6765-4742414c494e");
    private BluetoothAdapter btAdapter;
    private BluetoothServerSocket btServer;
    private BluetoothSocket btSocket;
    private DataInputStream btIn;
    private DataOutputStream btOut;
    private final Object btSendLock = new Object();
    private static final int REQ_BT_PERMS = 91;
    private int localPlayer; // 0 anfitrión, 1 invitado
    private File ownRom;
    private TextView status;
    private LinearLayout hostList;
    private volatile boolean alive = true;
    private volatile boolean destroyed = false;
    private volatile boolean discovering = false;
    private Thread renderThread, audioThread;
    private final java.util.concurrent.ExecutorService nativeExec =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile boolean running = false;
    private volatile boolean paused = false;
    private volatile boolean lifecyclePaused = false;
    private volatile boolean desyncWarned = false;

    // Red de entradas
    private DatagramSocket udp;
    private InetAddress peerAddr;
    private int peerUdpPort;
    private volatile int currentMask = 0;
    private volatile int padMask = 0;
    private final int[] localInputs = new int[RING];
    private volatile int nextSample = DELAY;
    private volatile int peerAck = DELAY - 1;      // mis entradas confirmadas por el otro
    private volatile int remoteContiguous = DELAY - 1;
    private final boolean[] remoteHave = new boolean[RING];
    private volatile long lastPacketAt = 0;
    private volatile boolean disconnectWarned = false;
    private final Map<Integer, int[]> myHashes = new HashMap<>();
    private volatile int hashFrame = -1, hash0, hash1;

    // Pantalla/audio
    private ImageView ownScreen, otherScreen;
    private final Bitmap[] bitmaps = new Bitmap[2];
    private final ByteBuffer[] buffers = new ByteBuffer[2];
    private AudioTrack audio;
    private volatile boolean uiPending = false;
    private TextView netLabel;

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        host = getIntent().getBooleanExtra("host", true);
        bluetooth = "bluetooth".equals(getIntent().getStringExtra("transport"));
        localPlayer = host ? 0 : 1;
        String rom = getIntent().getStringExtra("rom");
        if (rom == null) { finish(); return; }
        ownRom = new File(rom);
        showLobby();
        String peerIp = getIntent().getStringExtra("peerIp");
        if (bluetooth) startBluetoothFlow();
        else if (host) startHost();
        else if (peerIp != null && peerIp.matches("\\d{1,3}(\\.\\d{1,3}){3}")) connectTo(peerIp);
        else startDiscovery();
    }

    // ---------- Lobby ----------
    private void showLobby() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF1A0F05);
        root.setPadding(dp(20), dp(20), dp(20), dp(20));
        // targetSdk 35: el lobby no debe quedar bajo barras de estado/navegación.
Compat.applyInsets(root, dp(20), dp(20), dp(20), dp(20));
        TextView title = new TextView(this);
        title.setText(bluetooth
                ? (host ? "🔵 Multijugador Bluetooth · Crear partida"
                        : "🔵 Multijugador Bluetooth · Unirse")
                : (host ? "📶 Multijugador WiFi · Crear partida"
                        : "📶 Multijugador WiFi · Unirse"));
        title.setTextColor(0xFFFF8C1A); title.setTextSize(22);
        root.addView(title);
        status = new TextView(this);
        status.setTextColor(Color.WHITE); status.setTextSize(15);
        status.setPadding(0, dp(12), 0, dp(12));
        root.addView(status);
        if (bluetooth) {
            status.setText("Tu juego: " + ownRom.getName()
                    + (host
                        ? "\nEsperando al otro teléfono por Bluetooth…\nEn el otro: Multijugador → Bluetooth → Unirse y toca este teléfono (deben estar emparejados)."
                        : "\nToca el teléfono anfitrión emparejado para unirte:"));
            hostList = new LinearLayout(this);
            hostList.setOrientation(LinearLayout.VERTICAL);
            ScrollView btScroll = new ScrollView(this);
            btScroll.addView(hostList);
            root.addView(btScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        } else if (host) {
            status.setText("Tu juego: " + ownRom.getName()
                    + "\nEsperando al otro teléfono en la misma red WiFi…"
                    + "\nTu IP: " + ownIp()
                    + "\n\nEn el otro teléfono: Multijugador → WiFi → Unirse, elige tu juego y toca esta partida (o escribe la IP)." + (getIntent().getBooleanExtra("netplay", false) ? "\n🌐 Netplay internet: reenvía TCP 47620 y UDP 47622 o usa VPN/Tailscale." : ""));
        } else {
            status.setText("Tu juego: " + ownRom.getName()
                    + "\nBuscando partidas en la red WiFi…");
            hostList = new LinearLayout(this);
            hostList.setOrientation(LinearLayout.VERTICAL);
            ScrollView scroll = new ScrollView(this);
            scroll.addView(hostList);
            root.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            LinearLayout manual = new LinearLayout(this);
            manual.setOrientation(LinearLayout.HORIZONTAL);
            EditText ip = new EditText(this);
            ip.setHint("IP del anfitrión, ej. 192.168.1.50");
            ip.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                    | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
            ip.setMinHeight(dp(48));
            ip.setTextColor(Color.WHITE); ip.setHintTextColor(0xFFAAAAAA);
            manual.addView(ip, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Button join = lobbyButton("Unirse");
            join.setOnClickListener(v -> {
                String text = ip.getText().toString().trim();
                if (text.matches("\\d{1,3}(\\.\\d{1,3}){3}")) connectTo(text);
                else Toast.makeText(this,
                        "Escribe la IP del anfitrión, ej. 192.168.1.50",
                        Toast.LENGTH_LONG).show();
            });
            manual.addView(join);
            root.addView(manual);
            Button again = lobbyButton("🔎 Buscar de nuevo");
            again.setOnClickListener(v -> startDiscovery());
            root.addView(again);
        }
        Button cancel = lobbyButton("✕ Cancelar y volver");
        cancel.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelLp.topMargin = dp(14);
        root.addView(cancel, cancelLp);
        setContentView(root);
        root.requestApplyInsets();
    }

    private Button lobbyButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setMinHeight(dp(48));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFF7A00); bg.setCornerRadius(dp(20));
        b.setBackground(bg);
        b.setPadding(dp(16), dp(6), dp(16), dp(6));
        return b;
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

    private WifiManager.MulticastLock multicastLock() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext()
                    .getSystemService(WIFI_SERVICE);
            WifiManager.MulticastLock lock = wm.createMulticastLock("orange-gba-wifi");
            lock.setReferenceCounted(false);
            lock.acquire();
            return lock;
        } catch (Exception e) { return null; }
    }

    // ---------- Bluetooth (mismo lockstep, transporte RFCOMM) ----------
    private boolean btPermsGranted() {
        if (android.os.Build.VERSION.SDK_INT < 31) return true;
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_BT_PERMS) {
            if (btPermsGranted()) startBluetoothFlow();
            else fail("Sin permiso Bluetooth no se puede jugar por Bluetooth. Actívalo en Ajustes de la app.");
        }
    }

    private void startBluetoothFlow() {
        if (!btPermsGranted()) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE}, REQ_BT_PERMS);
            return;
        }
        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        btAdapter = bm == null ? null : bm.getAdapter();
        if (btAdapter == null) { fail("Este teléfono no tiene Bluetooth"); return; }
        if (!btAdapter.isEnabled()) {
            fail("Activa Bluetooth en tu teléfono y vuelve a entrar");
            try { startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); }
            catch (Exception ignored) {}
            return;
        }
        if (host) {
            try {
                Intent discoverable = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
                discoverable.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
                startActivity(discoverable);
            } catch (Exception ignored) {}
            new Thread(() -> {
                try {
                    btServer = btAdapter.listenUsingRfcommWithServiceRecord("OrangeGBA", BT_UUID);
                    while (alive && !running) {
                        BluetoothSocket socket;
                        try { socket = btServer.accept(5000); }
                        catch (Exception e) { continue; }
                        if (socket != null && handshakeBluetooth(socket)) break;
                    }
                } catch (Exception e) {
                    if (alive && !running) fail("No se pudo crear la partida Bluetooth: " + e.getMessage());
                } finally {
                    try { if (btServer != null) btServer.close(); } catch (Exception ignored) {}
                }
            }).start();
        } else {
            java.util.Set<BluetoothDevice> bonded;
            try { bonded = btAdapter.getBondedDevices(); }
            catch (SecurityException e) { fail("Sin permiso Bluetooth"); return; }
            if (bonded == null || bonded.isEmpty()) {
                status.setText("Tu juego: " + ownRom.getName()
                        + "\nNo hay teléfonos emparejados. Empareja primero ambos teléfonos en Ajustes → Bluetooth.");
                return;
            }
            for (BluetoothDevice device : bonded) {
                String name;
                try { name = device.getName(); } catch (SecurityException e) { name = null; }
                Button b = lobbyButton("🔵 " + (name == null ? device.getAddress() : name));
                b.setOnClickListener(v -> connectBluetooth(device));
                if (hostList != null) hostList.addView(b);
            }
        }
    }

    private void connectBluetooth(BluetoothDevice device) {
        if (connecting || running) return;
        connecting = true;
        status.setText("Conectando por Bluetooth…");
        new Thread(() -> {
            try {
                BluetoothSocket socket = device.createRfcommSocketToServiceRecord(BT_UUID);
                try { btAdapter.cancelDiscovery(); } catch (Exception ignored) {}
                socket.connect();
                handshakeBluetooth(socket);
            } catch (Exception e) {
                connecting = false;
                fail("No se pudo conectar por Bluetooth: " + e.getMessage()
                        + "\nRevisa que el otro teléfono haya creado la partida y estén emparejados.");
            }
        }).start();
    }

    private boolean handshakeBluetooth(BluetoothSocket socket) {
        btSocket = socket;
        try {
            InputStream rawIn = socket.getInputStream();
            OutputStream rawOut = socket.getOutputStream();
            boolean ok = handshakeStreams(new DataInputStream(rawIn),
                    new DataOutputStream(rawOut), true);
            if (!ok) {
                connecting = false;
                try { socket.close(); } catch (Exception ignored) {}
            }
            return ok;
        } catch (Exception e) {
            connecting = false;
            try { socket.close(); } catch (Exception ignored) {}
            fail("Falló el intercambio Bluetooth: " + e.getMessage());
            return false;
        }
    }

    private void startHost() {
        new Thread(() -> {
            WifiManager.MulticastLock lock = multicastLock();
            Thread discovery = new Thread(() -> {
                try (DatagramSocket ds = new DatagramSocket(DISCOVERY_PORT)) {
                    ds.setSoTimeout(1000);
                    byte[] buf = new byte[128];
                    while (alive && !running) {
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        try { ds.receive(p); } catch (Exception e) { continue; }
                        String msg = new String(p.getData(), 0, p.getLength(), "UTF-8");
                        if (msg.startsWith("ORANGEGBA_DISCOVER")) {
                            byte[] reply = ("ORANGEGBA_HOST " + ownRom.getName())
                                    .getBytes("UTF-8");
                            ds.send(new DatagramPacket(reply, reply.length,
                                    p.getAddress(), p.getPort()));
                        }
                    }
                } catch (Exception ignored) {}
            });
            discovery.start();
            try (ServerSocket server = new ServerSocket(TCP_PORT)) {
                server.setSoTimeout(1000);
                // Si un intento falla, seguir esperando: antes el anfitrión
                // quedaba sordo y había que salir y crear la partida otra vez.
                while (alive && !running) {
                    Socket socket = null;
                    try { socket = server.accept(); } catch (Exception ignored) {}
                    if (socket != null && handshake(socket)) break;
                }
            } catch (Exception e) {
                fail("No se pudo crear la partida: " + e.getMessage());
            } finally {
                if (lock != null) try { lock.release(); } catch (Exception ignored) {}
            }
        }).start();
    }

    private void startDiscovery() {
        if (discovering) return;
        discovering = true;
        if (hostList != null) hostList.removeAllViews();
        new Thread(() -> {
            WifiManager.MulticastLock lock = multicastLock();
            try (DatagramSocket ds = new DatagramSocket()) {
                ds.setBroadcast(true);
                ds.setSoTimeout(700);
                byte[] msg = "ORANGEGBA_DISCOVER".getBytes("UTF-8");
                long end = System.currentTimeMillis() + 3500;
                java.util.Set<String> found = new java.util.HashSet<>();
                while (alive && !running && System.currentTimeMillis() < end) {
                    try {
                        ds.send(new DatagramPacket(msg, msg.length,
                                InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT));
                    } catch (Exception ignored) {}
                    byte[] buf = new byte[256];
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    try { ds.receive(p); } catch (Exception e) { continue; }
                    String reply = new String(p.getData(), 0, p.getLength(), "UTF-8");
                    if (reply.startsWith("ORANGEGBA_HOST")) {
                        String ip = p.getAddress().getHostAddress();
                        if (found.add(ip)) {
                            String name = reply.substring("ORANGEGBA_HOST".length()).trim();
                            runOnUiThread(() -> {
                                Button b = lobbyButton("🎮 Partida en " + ip + " · " + name);
                                b.setOnClickListener(v -> connectTo(ip));
                                if (hostList != null) hostList.addView(b);
                                status.setText("Tu juego: " + ownRom.getName()
                                        + "\nToca una partida para unirte:");
                            });
                        }
                    }
                }
                if (found.isEmpty() && alive && !running)
                    runOnUiThread(() -> status.setText("Tu juego: " + ownRom.getName()
                            + "\nNo se encontraron partidas. Revisa que ambos estén en la misma red WiFi, o escribe la IP del anfitrión."));
            } catch (Exception e) {
                fail("Error buscando partidas: " + e.getMessage());
            } finally {
                discovering = false;
                if (lock != null) try { lock.release(); } catch (Exception ignored) {}
            }
        }).start();
    }

    private volatile boolean connecting = false;
    private void connectTo(String ip) {
        if (connecting || running) return;
        connecting = true;
        status.setText("Conectando a " + ip + "…");
        new Thread(() -> {
            try {
                Socket socket = new Socket();
                socket.connect(new java.net.InetSocketAddress(ip, TCP_PORT), 6000);
                handshake(socket);
            } catch (Exception e) {
                connecting = false;
                fail("No se pudo conectar a " + ip + ": " + e.getMessage());
            }
        }).start();
    }

    private void fail(String msg) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            if (status != null && !running) status.setText(msg);
        });
    }

    // ---------- Intercambio de ROM/guardado ----------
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

    private void sendBundle(DataOutputStream out) throws Exception {
        File saveDir = new File(getFilesDir(), "saves"); saveDir.mkdirs();
        byte[] rom = RomLoader.load(this, ownRom);
        byte[] save = readAll(new File(saveDir, ownRom.getName() + ".sav"));
        out.writeInt(MAGIC); out.writeInt(1);
        out.writeUTF(ownRom.getName());
        out.writeInt(rom.length); out.write(rom);
        out.writeInt(save.length); out.write(save);
        out.flush();
    }

    private Object[] readBundle(DataInputStream in) throws Exception {
        if (in.readInt() != MAGIC) throw new Exception("El otro teléfono no es Orange GBA");
        in.readInt(); // versión
        String name = in.readUTF();
        int romLen = in.readInt();
        if (romLen <= 0 || romLen > 64 * 1024 * 1024) throw new Exception("ROM inválida");
        byte[] rom = new byte[romLen]; in.readFully(rom);
        int saveLen = in.readInt();
        if (saveLen < 0 || saveLen > 4 * 1024 * 1024) throw new Exception("Guardado inválido");
        byte[] save = new byte[saveLen]; in.readFully(save);
        return new Object[]{name, rom, save};
    }

    private boolean handshake(Socket socket) {
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(20000);
            peerAddr = socket.getInetAddress();
            boolean ok = handshakeStreams(new DataInputStream(socket.getInputStream()),
                    new DataOutputStream(socket.getOutputStream()), false);
            if (ok) socket.close();
            return ok;
        } catch (Exception e) {
            connecting = false;
            try { socket.close(); } catch (Exception ignored) {}
            fail("Falló el intercambio: " + e.getMessage());
            return false;
        }
    }

    private boolean handshakeStreams(DataInputStream in, DataOutputStream out, boolean keepOpen) {
        try {
            runOnUiThread(() -> status.setText("Conectado. Intercambiando juegos y guardados…"));
            Object[] remote;
            if (host) { sendBundle(out); remote = readBundle(in); }
            else { remote = readBundle(in); sendBundle(out); }

            String remoteName = new File((String) remote[0]).getName();
            File wifiDir = new File(getCacheDir(), "wifi"); wifiDir.mkdirs();
            File remoteRom = new File(wifiDir, "remote-" + remoteName);
            File remoteSave = new File(wifiDir, "remote.sav");
            writeAll(remoteRom, (byte[]) remote[1]);
            writeAll(remoteSave, (byte[]) remote[2]);
            File saveDir = new File(getFilesDir(), "saves"); saveDir.mkdirs();
            File ownSave = new File(saveDir, ownRom.getName() + ".sav");

            if (keepOpen) {
                btIn = in; btOut = out;
            } else {
                try { udp = new DatagramSocket(UDP_PORT); } catch (Exception e) { udp = new DatagramSocket(); }
                out.writeInt(udp.getLocalPort()); out.flush();
                peerUdpPort = in.readInt();
            }
            if (host) { out.writeByte(1); out.flush(); }
            else in.readByte();
            startGame(remoteRom, remoteSave, ownSave, remoteName);
            return true;
        } catch (Exception e) {
            connecting = false;
            fail("Falló el intercambio: " + e.getMessage()
                    + (host ? "\nSigo esperando: inténtalo otra vez desde el otro teléfono."
                            : bluetooth
                                ? "\nRevisa que ambos estén emparejados e inténtalo de nuevo."
                                : "\nRevisa que ambos estén en la misma WiFi e inténtalo de nuevo."));
            return false;
        }
    }

    // ---------- Juego ----------
    private void startGame(File remoteRom, File remoteSave, File ownSave, String remoteName) {
        File ownPlay;
        try { ownPlay = RomLoader.materializeTemp(this, ownRom); }
        catch (Exception e) { fail("No se pudo leer tu juego desde su ZIP/original: " + e.getMessage()); return; }
        String rom0 = (host ? ownPlay : remoteRom).getAbsolutePath();
        String rom1 = (host ? remoteRom : ownPlay).getAbsolutePath();
        String save0 = (host ? ownSave : remoteSave).getAbsolutePath();
        String save1 = (host ? remoteSave : ownSave).getAbsolutePath();
        MultiplayerNative.setNetplay(true);
        MultiplayerNative.setAudioPlayer(localPlayer);
        for (int f = 0; f < DELAY; f++) {
            MultiplayerNative.pushInput(0, f, 0);
            MultiplayerNative.pushInput(1, f, 0);
            remoteHave[f % RING] = true;
        }
        runOnUiThread(() -> buildGameUi(remoteName));
        new Thread(() -> {
            int ret = MultiplayerNative.load(rom0, rom1, save0, save1);
            if (ret < 0) {
                MultiplayerNative.setNetplay(false);
                if (udp != null) udp.close();
        closeBluetooth();
                closeBluetooth();
                fail(ret == -2 ? "No se puede mezclar GBA con GB/GBC en el cable link"
                        : bluetooth ? "No se pudo iniciar el multijugador Bluetooth" : "No se pudo iniciar el multijugador WiFi");
                runOnUiThread(this::finish);
                return;
            }
            if (destroyed) {
                MultiplayerNative.unload();
                MultiplayerNative.setNetplay(false);
                return;
            }
            running = true;
            lastPacketAt = System.currentTimeMillis();
            startAudio();
            startRender();
            new Thread(this::netLoop).start();
            new Thread(this::receiveLoop).start();
            runOnUiThread(() -> Toast.makeText(this,
                    (bluetooth ? "🔵 Bluetooth conectado" : "📶 WiFi conectado")
                            + " · eres el Jugador " + (localPlayer + 1),
                    Toast.LENGTH_LONG).show());
        }).start();
    }

    private GradientDrawable circle(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke(dp(2), 0xFFFF8C1A);
        return g;
    }

    private void buildGameUi(String remoteName) {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF120A04);
        ownScreen = new ImageView(this);
        ownScreen.setScaleType(ImageView.ScaleType.FIT_CENTER);
        ownScreen.setBackgroundColor(Color.BLACK);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        slp.bottomMargin = dp(70); slp.leftMargin = dp(120); slp.rightMargin = dp(120);
        root.addView(ownScreen, slp);
        otherScreen = new ImageView(this);
        otherScreen.setScaleType(ImageView.ScaleType.FIT_CENTER);
        otherScreen.setBackgroundColor(0xFF000000);
        FrameLayout.LayoutParams olp = new FrameLayout.LayoutParams(dp(150), dp(100),
                Gravity.TOP | Gravity.END);
        olp.topMargin = dp(6); olp.rightMargin = dp(64);
        root.addView(otherScreen, olp);

        netLabel = new TextView(this);
        netLabel.setTextColor(Color.WHITE); netLabel.setTextSize(13);
        netLabel.setPadding(dp(10), dp(4), dp(10), dp(4));
        netLabel.setBackgroundColor(0x88000000);
        netLabel.setMaxLines(2);
        netLabel.setLineSpacing(0, 1.05f);
        netLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        netLabel.setMaxWidth(dp(380));
        netLabel.setText("Jugador " + (localPlayer + 1) + " · " + ownRom.getName()
                + "  vs  " + remoteName);
        root.addView(netLabel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START));

        Button menu = new Button(this);
        menu.setText("☰"); menu.setTextColor(Color.WHITE);
        menu.setBackground(circle(0xCC3A2410));
        menu.setContentDescription(bluetooth ? "Menú multijugador Bluetooth" : "Menú multijugador WiFi");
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
        b.setText(text); b.setContentDescription("Botón " + text); b.setMinHeight(dp(48)); b.setMinWidth(dp(76));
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
                        if (ownScreen != null) ownScreen.setImageBitmap(bitmaps[localPlayer]);
                        if (otherScreen != null) otherScreen.setImageBitmap(bitmaps[1 - localPlayer]);
                    });
                }
                try { Thread.sleep(16); } catch (InterruptedException ignored) {}
            }
        }, "orange-wifi-render");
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
        }, "orange-wifi-audio");
        audioThread.start();
    }

    // ---------- Red de entradas ----------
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
                hash0 = MultiplayerNative.frameHash(0, f);
                hash1 = MultiplayerNative.frameHash(1, f);
                hashFrame = f;
                synchronized (myHashes) {
                    myHashes.put(f, new int[]{hash0, hash1});
                    myHashes.keySet().removeIf(k -> k < f - 1800);
                }
            }
            sendInputPacket();
            if (!disconnectWarned && System.currentTimeMillis() - lastPacketAt > 6000) {
                disconnectWarned = true;
                abortDisconnectedSession(bluetooth
                        ? "Se perdió el otro teléfono por Bluetooth; la partida se detuvo"
                        : "Se perdió el otro teléfono; la partida se detuvo");
            }
            try { Thread.sleep(8); } catch (InterruptedException ignored) {}
        }
    }

    private final byte[] sendBuf = new byte[24 + 64 * 2];
    private final DatagramPacket sendPacket = new DatagramPacket(sendBuf, sendBuf.length);

    private void sendInputPacket() {
        try {
            int start = Math.max(peerAck + 1, nextSample - 64);
            int count = Math.min(64, Math.max(0, nextSample - start));
            ByteBuffer bb = ByteBuffer.wrap(sendBuf);
            bb.putShort((short) 0x4F47); bb.put((byte) 1);
            bb.putInt(remoteContiguous);
            bb.putInt(start); bb.put((byte) count);
            for (int i = 0; i < count; i++) bb.putShort((short) localInputs[(start + i) % RING]);
            bb.putInt(hashFrame); bb.putInt(hash0); bb.putInt(hash1);
            if (bluetooth) {
                sendBluetoothFrame(sendBuf, bb.position());
            } else {
                sendPacket.setLength(bb.position());
                sendPacket.setAddress(peerAddr);
                sendPacket.setPort(peerUdpPort);
                udp.send(sendPacket);
            }
        } catch (Exception ignored) {}
    }

    private void sendControl(int code) {
        try {
            ByteBuffer bb = ByteBuffer.allocate(4);
            bb.putShort((short) 0x4F47); bb.put((byte) 2); bb.put((byte) code);
            byte[] data = bb.array();
            if (bluetooth) {
                sendBluetoothFrame(data, data.length);
            } else {
                for (int i = 0; i < 3; i++)
                    udp.send(new DatagramPacket(data, data.length, peerAddr, peerUdpPort));
            }
        } catch (Exception ignored) {}
    }

    private void sendBluetoothFrame(byte[] data, int len) {
        if (btOut == null) return;
        synchronized (btSendLock) {
            try {
                btOut.writeShort(len);
                btOut.write(data, 0, len);
                btOut.flush();
            } catch (Exception ignored) {}
        }
    }

    private void closeBluetooth() {
        try { if (btServer != null) btServer.close(); } catch (Exception ignored) {}
        try { if (btSocket != null) btSocket.close(); } catch (Exception ignored) {}
    }

    private void receiveLoop() {
        byte[] buf = new byte[512];
        while (running) {
            int packetLen;
            if (bluetooth) {
                try {
                    packetLen = btIn.readUnsignedShort();
                    if (packetLen <= 0 || packetLen > buf.length) break;
                    btIn.readFully(buf, 0, packetLen);
                } catch (Exception e) { break; }
            } else {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try { udp.receive(p); } catch (Exception e) { break; }
                if (peerAddr == null || !peerAddr.equals(p.getAddress())
                        || p.getPort() != peerUdpPort) continue;
                packetLen = p.getLength();
            }
            ByteBuffer bb = ByteBuffer.wrap(buf, 0, packetLen);
            if (bb.remaining() < 3 || bb.getShort() != (short) 0x4F47) continue;
            int type = bb.get();
            if (type == 2) {
                if (bb.remaining() != 1) continue;
                lastPacketAt = System.currentTimeMillis();
                disconnectWarned = false;
                int code = bb.get();
                if (code == 1) setPausedBoth(true, "⏸ El otro jugador pausó");
                else if (code == 2) setPausedBoth(false, "▶ El otro jugador continuó");
                else if (code == 3) runOnUiThread(() -> {
                    Toast.makeText(this, "El otro jugador salió de la partida",
                            Toast.LENGTH_LONG).show();
                    setPausedBoth(true, null);
                });
                continue;
            }
            if (type != 1 || bb.remaining() < 21) continue;
            int ack = bb.getInt();
            if (ack > peerAck) peerAck = ack;
            int start = bb.getInt();
            int count = bb.get() & 0xFF;
            if (!SafeLogic.validFramePayloadLength(bb.remaining(), 12, count)
                    || !SafeLogic.validFrameWindow(start, count, remoteContiguous,
                    nextSample, RING, 64)) continue;
            lastPacketAt = System.currentTimeMillis();
            disconnectWarned = false;
            for (int i = 0; i < count; i++) {
                int mask = bb.getShort() & 0xFFFF;
                int frame = start + i;
                if (frame > remoteContiguous && !remoteHave[frame % RING]) {
                    remoteHave[frame % RING] = true;
                    MultiplayerNative.pushInput(1 - localPlayer, frame, mask);
                }
            }
            while (remoteHave[(remoteContiguous + 1) % RING]) remoteContiguous++;
            if (bb.remaining() >= 12) {
                int hf = bb.getInt(), h0 = bb.getInt(), h1 = bb.getInt();
                if (hf > 0 && !desyncWarned) {
                    int[] mine;
                    synchronized (myHashes) { mine = myHashes.get(hf); }
                    if (mine != null && (mine[0] != h0 || mine[1] != h1)) {
                        desyncWarned = true;
                        runOnUiThread(() -> Toast.makeText(this,
                                "⚠ Desincronización detectada: las partidas ya no coinciden. "
                                        + "Salgan y vuelvan a conectar.",
                                Toast.LENGTH_LONG).show());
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
        closeBluetooth();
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
                .setTitle(bluetooth ? "Multijugador Bluetooth 🔵" : "Multijugador WiFi 📶")
                .setItems(new String[]{
                        paused ? "▶ Continuar (ambos)" : "⏸ Pausar (ambos)",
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
                                    .setMessage((bluetooth
                                            ? "Dos teléfonos emparejados por Bluetooth, unidos por cable link emulado. "
                                            : "Dos teléfonos en la misma red WiFi, unidos por cable link emulado. ")
                                            + "Cada quien ve su pantalla grande y la del otro en pequeño.\n\n"
                                            + "• En cada juego entra a su modo de enlace/intercambio como si hubiera cable.\n"
                                            + "• Los botones viajan con ~100 ms de retardo fijo para que la partida no se desincronice.\n"
                                            + "• Tu guardado es el tuyo; el del otro teléfono no se toca.\n"
                                            + "• No se puede mezclar GBA con GB/GBC. Juegos con reloj (RTC) pueden desincronizarse con el tiempo.\n\n"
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
        // En segundo plano pausar en ambos teléfonos: antes seguía corriendo
        // y gastando batería, y la partida se desincronizaba.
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
        closeBluetooth();
        if (audio != null) { try { audio.stop(); audio.release(); } catch (Exception ignored) {} }
        // Esperar a render/audio antes de descargar el núcleo.
        joinQuietly(renderThread);
        joinQuietly(audioThread);
        if (wasRunning) nativeExec.execute(() -> {
            MultiplayerNative.unload();
            MultiplayerNative.setNetplay(false);
        });
        else MultiplayerNative.setNetplay(false);
        nativeExec.shutdown();
        RomLoader.releaseTemps(this);
        super.onDestroy();
    }

    private static void joinQuietly(Thread t) {
        if (t == null) return;
        try { t.join(700); } catch (InterruptedException ignored) {}
    }
}
