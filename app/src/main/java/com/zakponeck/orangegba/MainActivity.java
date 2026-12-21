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
import android.provider.OpenableColumns;
import android.provider.DocumentsContract;
import android.view.Gravity;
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
    private static final int REQ_ROM = 1, REQ_COVER = 2, REQ_BACKUP_OUT = 3, REQ_BACKUP_IN = 4, REQ_FOLDER = 5;
    private Prefs prefs;
    private File romDir, coverDir;
    private List<File> roms = new ArrayList<>();
    private File coverTarget;
    private GridView grid;
    private ListView list;
    private TextView empty;
    private boolean autoScanDone = false, coversGenerating = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        romDir = new File(getFilesDir(), "roms"); romDir.mkdirs();
        coverDir = new File(getFilesDir(), "covers"); coverDir.mkdirs();
        buildUi();
        autoScanSavedFolder();
    }

    /** Escaneo automático al iniciar de la carpeta de ROMs elegida (si está activado). */
    private void autoScanSavedFolder() {
        if (autoScanDone || !prefs.escaneoAutomatico()) return;
        String saved = prefs.texto("carpetaRoms", "");
        if (saved.isEmpty()) return;
        autoScanDone = true;
        Uri tree = Uri.parse(saved);
        new Thread(() -> {
            int[] counts = scanFolder(tree);
            if (counts[0] > 0) runOnUiThread(() -> {
                refresh();
                Toast.makeText(this, "🔎 Escaneo automático: " + counts[0] + " ROM(s) nuevas", Toast.LENGTH_SHORT).show();
            });
        }).start();
    }

    private void pickRomFolder() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(pick, REQ_FOLDER);
    }

    @Override protected void onResume() { super.onResume(); refresh(); }

    private int fondo() { return Prefs.TEMA_FONDO[prefs.tema()]; }
    private int acento() { return Prefs.TEMA_ACENTO[prefs.tema()]; }
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(fondo());

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(14), dp(16), dp(8));
        TextView title = new TextView(this);
        title.setText("🍊 Orange GBA");
        title.setTextColor(Color.WHITE);
        title.setTextSize(24);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button settings = chip("⚙ Personalizar");
        settings.setOnClickListener(v -> showSettings());
        header.addView(settings);
        root.addView(header);

        TextView sub = new TextView(this);
        sub.setText("Emulador GBA/GB/GBC con núcleo mGBA · tus ROMs, tus carátulas, tus botones");
        sub.setTextColor(0xFFBBBBBB); sub.setTextSize(13);
        sub.setPadding(dp(16), 0, dp(16), dp(10));
        root.addView(sub);

        // WiFi visible sin abrir menús: dos botones grandes bajo el título.
        LinearLayout wifiActions = new LinearLayout(this);
        wifiActions.setOrientation(LinearLayout.HORIZONTAL);
        wifiActions.setPadding(dp(16), 0, dp(16), dp(10));
        Button wifiHost = chip("📶 WiFi · Crear partida");
        wifiHost.setTextSize(15);
        wifiHost.setMinHeight(dp(52));
        wifiHost.setOnClickListener(v -> startWifi(true));
        wifiActions.addView(wifiHost, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button wifiJoin = chip("📶 WiFi · Unirse");
        wifiJoin.setTextSize(15);
        wifiJoin.setMinHeight(dp(52));
        wifiJoin.setOnClickListener(v -> startWifi(false));
        LinearLayout.LayoutParams wifiLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        wifiLp.leftMargin = dp(8);
        wifiActions.addView(wifiJoin, wifiLp);
        root.addView(wifiActions);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(dp(16), 0, dp(16), dp(10));
        Button add = chip("＋ Agregar ROMs");
        add.setOnClickListener(v -> pickRoms());
        actions.addView(add);
        Button view = chip("▦ Vista");
        view.setOnClickListener(v -> choose("Vista de biblioteca", Prefs.VISTAS, prefs.vista(),
                i -> { prefs.set("vista", i); buildUi(); }));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
        actions.addView(view, lp);
        Button filter = chip("★ " + Prefs.BIBLIOTECA[prefs.biblioteca()]);
        filter.setOnClickListener(v -> choose("Biblioteca", Prefs.BIBLIOTECA, prefs.biblioteca(),
                i -> { prefs.set("biblioteca", i); buildUi(); }));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp2.leftMargin = dp(8);
        actions.addView(filter, lp2);
        root.addView(scrollableRow(actions));
        LinearLayout actions2 = new LinearLayout(this);
        actions2.setOrientation(LinearLayout.HORIZONTAL);
        actions2.setPadding(dp(16), 0, dp(16), dp(10));
        String savedFolder = prefs.texto("carpetaRoms", "");
        Button folder = chip(savedFolder.isEmpty() ? "📁 Elegir carpeta de ROMs" : "🔎 Escanear carpeta");
        folder.setOnClickListener(v -> {
            if (prefs.texto("carpetaRoms", "").isEmpty()) pickRomFolder();
            else new AlertDialog.Builder(this).setTitle("Carpeta de ROMs")
                    .setItems(new String[]{"🔎 Escanear ahora", "📁 Cambiar carpeta"}, (d, w) -> {
                        if (w == 1) pickRomFolder();
                        else new Thread(() -> {
                            int[] counts = scanFolder(Uri.parse(prefs.texto("carpetaRoms", "")));
                            runOnUiThread(() -> { refresh(); Toast.makeText(this,
                                    counts[0] + " ROM(s) nuevas de la carpeta", Toast.LENGTH_LONG).show(); });
                        }).start();
                    }).show();
        });
        actions2.addView(folder);
        String colSel = prefs.texto("coleccionSel", "");
        Button col = chip("🗂 " + (colSel.isEmpty() ? "Colecciones" : colSel));
        col.setOnClickListener(v -> chooseCollection());
        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp3.leftMargin = dp(8);
        actions2.addView(col, lp3);
        Button multi = chip("🔗 Multijugador");
        multi.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("🔗 Multijugador")
                .setItems(new String[]{"📱 Mismo teléfono (pantalla dividida)",
                        "📶 WiFi · Crear partida (dos teléfonos)",
                        "📶 WiFi · Unirse a partida"}, (d, w) -> {
                    if (w == 0) startMultiplayer();
                    else startWifi(w == 1);
                })
                .show());
        LinearLayout.LayoutParams lp5 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp5.leftMargin = dp(8);
        actions2.addView(multi, lp5);
        Button logros = chip("🏆 Logros");
        logros.setOnClickListener(v -> showAchievements());
        LinearLayout.LayoutParams lp4 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp4.leftMargin = dp(8);
        actions2.addView(logros, lp4);
        root.addView(scrollableRow(actions2));

        empty = new TextView(this);
        empty.setText("Sin juegos en esta vista.\nToca «Agregar ROMs» y elige archivos .gba, .gb, .gbc o .zip con ROMs.\n\nOrange GBA no incluye juegos: usa copias de tus propios cartuchos.");
        empty.setTextColor(0xFFCCCCCC); empty.setTextSize(15);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(24), dp(40), dp(24), dp(24));
        root.addView(empty);

        grid = new GridView(this);
        grid.setNumColumns(prefs.vista() == 2 ? 2 : 3);
        grid.setPadding(dp(10), 0, dp(10), dp(10));
        grid.setHorizontalSpacing(dp(10)); grid.setVerticalSpacing(dp(12));
        grid.setAdapter(new RomAdapter());
        root.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        list = new ListView(this);
        list.setDividerHeight(dp(1));
        list.setAdapter(new RomAdapter());
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        setContentView(root);
        refresh();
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

    private Button chip(String text) {
        Button b = new Button(this);
        b.setText(text); b.setTextColor(Color.WHITE); b.setTextSize(14);
        b.setAllCaps(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(acento()); bg.setCornerRadius(dp(20));
        b.setBackground(bg);
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        return b;
    }

    private void refresh() {
        File[] files = romDir.listFiles((d, n) -> {
            String s = n.toLowerCase();
            return s.endsWith(".gba") || s.endsWith(".gb") || s.endsWith(".gbc") || s.endsWith(".sgb");
        });
        roms = files == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(files));
        if (prefs.biblioteca() == 1) roms.removeIf(f -> !prefs.favorito(f.getName()));
        String colSel = prefs.texto("coleccionSel", "");
        if (!colSel.isEmpty()) roms.removeIf(f -> !colSel.equals(prefs.coleccion(f.getName())));
        if (prefs.biblioteca() == 2) roms.removeIf(f -> prefs.ultimo(f.getName()) == 0);
        if (prefs.biblioteca() == 2) roms.sort(Comparator.comparingLong((File f) -> prefs.ultimo(f.getName())).reversed());
        else if (prefs.biblioteca() == 3) roms.sort(Comparator.comparingInt((File f) -> prefs.veces(f.getName())).reversed()
                .thenComparing(f -> f.getName().toLowerCase()));
        else roms.sort(Comparator.comparing((File f) -> !prefs.favorito(f.getName()))
                .thenComparing(f -> f.getName().toLowerCase()));
        boolean isList = prefs.vista() == 1;
        if (grid != null) grid.setVisibility(isList || roms.isEmpty() ? View.GONE : View.VISIBLE);
        if (list != null) list.setVisibility(isList && !roms.isEmpty() ? View.VISIBLE : View.GONE);
        if (empty != null) empty.setVisibility(roms.isEmpty() ? View.VISIBLE : View.GONE);
        if (grid != null && grid.getAdapter() != null) ((BaseAdapter) grid.getAdapter()).notifyDataSetChanged();
        if (list != null && list.getAdapter() != null) ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
        generateMissingCovers();
    }

    /** Portadas automáticas: genera y guarda la carátula de cada ROM que no tenga una. */
    private void generateMissingCovers() {
        if (coversGenerating) return;
        java.util.List<File> missing = new ArrayList<>();
        File[] files = romDir.listFiles((d, n) -> {
            String low = n.toLowerCase();
            return low.endsWith(".gba") || low.endsWith(".gb") || low.endsWith(".gbc") || low.endsWith(".sgb");
        });
        if (files != null) for (File f : files) if (!coverFile(f).exists()) missing.add(f);
        if (missing.isEmpty()) return;
        coversGenerating = true;
        new Thread(() -> {
            for (File rom : missing) {
                try (FileOutputStream out = new FileOutputStream(coverFile(rom))) {
                    generatedCover(rom, 400, 500).compress(Bitmap.CompressFormat.PNG, 100, out);
                } catch (Exception ignored) {}
            }
            coversGenerating = false;
            runOnUiThread(() -> {
                if (grid != null && grid.getAdapter() != null) ((BaseAdapter) grid.getAdapter()).notifyDataSetChanged();
                if (list != null && list.getAdapter() != null) ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
            });
        }).start();
    }

    private String displayName(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    private File coverFile(File rom) { return new File(coverDir, rom.getName() + ".png"); }

    /** Carátula: imagen del usuario, portada automática guardada o generada al momento. */
    private Bitmap coverBitmap(File rom, int w, int h) {
        File cf = coverFile(rom);
        if (cf.exists()) {
            Bitmap bmp = BitmapFactory.decodeFile(cf.getAbsolutePath());
            if (bmp != null) return Bitmap.createScaledBitmap(bmp, w, h, true);
        }
        return generatedCover(rom, w, h);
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
        String name = displayName(rom).trim();
        String initials = name.isEmpty() ? "?" :
                (name.length() >= 2 ? name.substring(0, 2) : name).toUpperCase();
        p.setTextSize(w * 0.42f);
        c.drawText(initials, w / 2f, h * 0.62f, p);
        p.setTextSize(w * 0.10f);
        String shortTitle = name.length() > 22 ? name.substring(0, 22) + "…" : name;
        c.drawText(shortTitle, w / 2f, h * 0.78f, p);
        p.setTextSize(w * 0.11f);
        String ext = rom.getName().substring(rom.getName().lastIndexOf('.') + 1).toUpperCase();
        c.drawText(ext, w / 2f, h * 0.88f, p);
        return bmp;
    }

    private class RomAdapter extends BaseAdapter {
        @Override public int getCount() { return roms.size(); }
        @Override public Object getItem(int i) { return roms.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View convert, ViewGroup parent) {
            File rom = roms.get(i);
            boolean isList = prefs.vista() == 1;
            LinearLayout cell = new LinearLayout(MainActivity.this);
            cell.setOrientation(isList ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            cell.setGravity(isList ? Gravity.CENTER_VERTICAL : Gravity.CENTER_HORIZONTAL);
            cell.setPadding(dp(6), dp(6), dp(6), dp(6));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0x22FFFFFF); bg.setCornerRadius(dp(14));
            cell.setBackground(bg);

            int cw = isList ? dp(52) : dp(prefs.vista() == 2 ? 150 : 100);
            int ch = isList ? dp(52) : (int) (cw * 1.25f);
            ImageView img = new ImageView(MainActivity.this);
            img.setImageBitmap(coverBitmap(rom, Math.max(cw, 60), Math.max(ch, 60)));
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cell.addView(img, new LinearLayout.LayoutParams(cw, ch));

            TextView label = new TextView(MainActivity.this);
            label.setText((prefs.favorito(rom.getName()) ? "★ " : "") + displayName(rom));
            label.setTextColor(Color.WHITE); label.setTextSize(isList ? 16 : 13);
            label.setGravity(isList ? Gravity.START : Gravity.CENTER);
            label.setMaxLines(2);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    isList ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, isList ? 1 : 0);
            if (isList) lp.leftMargin = dp(12); else lp.topMargin = dp(6);
            cell.addView(label, lp);

            cell.setOnClickListener(v -> play(rom));
            cell.setOnLongClickListener(v -> { romMenu(rom); return true; });
            return cell;
        }
    }

    private void startMultiplayer() {
        File[] files = romDir.listFiles((d, n) -> {
            String s = n.toLowerCase();
            return s.endsWith(".gba") || s.endsWith(".gb") || s.endsWith(".gbc") || s.endsWith(".sgb");
        });
        if (files == null || files.length == 0) {
            Toast.makeText(this, "Primero agrega ROMs a la biblioteca", Toast.LENGTH_LONG).show();
            return;
        }
        java.util.Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = displayName(files[i]);
        new AlertDialog.Builder(this)
                .setTitle("🔗 Multijugador local · elige juego del Jugador 1")
                .setItems(names, (d, w) -> {
                    File rom1 = files[w];
                    new AlertDialog.Builder(this)
                            .setTitle("Elige juego del Jugador 2")
                            .setItems(names, (dd, ww) -> {
                                Intent i = new Intent(this, MultiplayerActivity.class);
                                i.putExtra("rom1", rom1.getAbsolutePath());
                                i.putExtra("rom2", files[ww].getAbsolutePath());
                                startActivity(i);
                            })
                            .setNegativeButton("Cancelar", null)
                            .show();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void startWifi(boolean host) {
        File[] files = romDir.listFiles((d, n) -> {
            String s = n.toLowerCase();
            return s.endsWith(".gba") || s.endsWith(".gb") || s.endsWith(".gbc") || s.endsWith(".sgb");
        });
        if (files == null || files.length == 0) {
            Toast.makeText(this, "Primero agrega ROMs a la biblioteca", Toast.LENGTH_LONG).show();
            return;
        }
        java.util.Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        String[] names = new String[files.length];
        for (int i = 0; i < files.length; i++) names[i] = displayName(files[i]);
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

    private void play(File rom) {
        prefs.set("last:" + rom.getName(), System.currentTimeMillis());
        prefs.set("plays:" + rom.getName(), prefs.veces(rom.getName()) + 1);
        Intent i = new Intent(this, EmulatorActivity.class);
        i.putExtra("rom", rom.getAbsolutePath());
        startActivity(i);
    }

    private void romMenu(File rom) {
        String[] opts = {"▶ Jugar", prefs.favorito(rom.getName()) ? "☆ Quitar favorito" : "★ Marcar favorito",
                "🖼 Cambiar carátula", "↺ Quitar carátula", "🗂 Colección", "ℹ Información", "✎ Renombrar", "🗑 Eliminar ROM"};
        new AlertDialog.Builder(this)
                .setTitle(displayName(rom))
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
                        case 5:
                            new AlertDialog.Builder(this).setTitle(displayName(rom))
                                    .setMessage("Archivo: " + rom.getName() + "\nTamaño: " +
                                            String.format("%.2f MB", rom.length() / 1048576.0) +
                                            "\nVeces jugado: " + prefs.veces(rom.getName()) +
                                            "\nFavorito: " + (prefs.favorito(rom.getName()) ? "sí" : "no") +
                                            "\nColección: " + (prefs.coleccion(rom.getName()).isEmpty() ? "—" : prefs.coleccion(rom.getName())) +
                                            "\nTiempo jugado: " + (prefs.segundos(rom.getName()) / 60) + " min")
                                    .setPositiveButton("Cerrar", null).show(); break;
                        case 6: renameRom(rom); break;
                        case 7:
                            new AlertDialog.Builder(this)
                                    .setTitle("Eliminar ROM")
                                    .setMessage("Se borra «" + displayName(rom) + "» de Orange GBA. Tu archivo original no se toca.")
                                    .setPositiveButton("Eliminar", (dd, ww) -> {
                                        rom.delete(); coverFile(rom).delete(); refresh();
                                    })
                                    .setNegativeButton("Cancelar", null).show();
                            break;
                    }
                }).show();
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
        input.setText(prefs.coleccion(rom.getName()));
        new AlertDialog.Builder(this).setTitle("Colección de " + displayName(rom)).setView(input)
                .setPositiveButton("Guardar", (d, w) -> {
                    prefs.set("col:" + rom.getName(), input.getText().toString().trim());
                    refresh();
                })
                .setNeutralButton("Quitar", (d, w) -> { prefs.set("col:" + rom.getName(), ""); refresh(); })
                .setNegativeButton("Cancelar", null).show();
    }

    private void showAchievements() {
        File[] files = romDir.listFiles((d, n) -> {
            String s = n.toLowerCase();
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
        String msg = (total >= 1 ? "✅" : "⬜") + " Primer juego en biblioteca (" + total + ")\n"
                + (total >= 10 ? "✅" : "⬜") + " Coleccionista: 10 juegos\n"
                + (played >= 1 ? "✅" : "⬜") + " Primera partida\n"
                + (plays >= 25 ? "✅" : "⬜") + " 25 partidas (" + plays + ")\n"
                + (secs >= 3600 ? "✅" : "⬜") + " 1 hora jugada (" + (secs / 60) + " min)\n"
                + (secs >= 36000 ? "✅" : "⬜") + " 10 horas jugadas\n"
                + (favs >= 5 ? "✅" : "⬜") + " 5 favoritos (" + favs + ")\n"
                + (allCollections().size() >= 3 ? "✅" : "⬜") + " 3 colecciones (" + allCollections().size() + ")";
        new AlertDialog.Builder(this).setTitle("🏆 Logros locales").setMessage(msg)
                .setPositiveButton("Cerrar", null).show();
    }

    private void renameRom(File rom) {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setText(displayName(rom));
        new AlertDialog.Builder(this).setTitle("Renombrar").setView(input)
                .setPositiveButton("Guardar", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) return;
                    String ext = rom.getName().substring(rom.getName().lastIndexOf('.'));
                    File dst = new File(romDir, name.replaceAll("[/\\\\:*?\"<>|]", "_") + ext);
                    if (rom.renameTo(dst)) {
                        File cf = coverFile(rom);
                        if (cf.exists()) cf.renameTo(coverFile(dst));
                        refresh();
                    }
                }).setNegativeButton("Cancelar", null).show();
    }

    private void pickRoms() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.setType("*/*");
        pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(pick, REQ_ROM);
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
                int ok = 0, bad = 0;
                for (Uri uri : uris) {
                    String name = queryName(uri);
                    String low = name == null ? "" : name.toLowerCase();
                    if (low.endsWith(".zip")) {
                        int extracted = extractZipRoms(uri);
                        if (extracted > 0) ok += extracted; else bad++;
                        continue;
                    }
                    if (!(low.endsWith(".gba") || low.endsWith(".gb") || low.endsWith(".gbc") || low.endsWith(".sgb"))) {
                        bad++; continue;
                    }
                    if (copyUri(uri, new File(romDir, new File(name).getName()))) ok++; else bad++;
                }
                int fok = ok, fbad = bad;
                runOnUiThread(() -> {
                    refresh();
                    Toast.makeText(this, fok + " ROM(s) agregadas (incluye ZIP)" +
                            (fbad > 0 ? " · " + fbad + " ignoradas (no .gba/.gb/.gbc/.zip)" : ""),
                            Toast.LENGTH_LONG).show();
                });
            }).start();
        } else if (req == REQ_FOLDER && data.getData() != null) {
            Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            prefs.set("carpetaRoms", tree.toString());
            Toast.makeText(this, "Buscando ROMs en la carpeta…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                int[] counts = scanFolder(tree);
                runOnUiThread(() -> {
                    refresh();
                    Toast.makeText(this, counts[0] + " ROM(s) importadas · carpeta guardada para escaneo automático" +
                            (counts[1] > 0 ? " · " + counts[1] + " ya existían/ignoradas" : ""),
                            Toast.LENGTH_LONG).show();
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
            new Thread(() -> {
                boolean ok = importBackup(uri);
                runOnUiThread(() -> { refresh(); Toast.makeText(this, ok ? "Respaldo importado" : "Respaldo no válido", Toast.LENGTH_LONG).show(); });
            }).start();
        } else if (req == REQ_COVER && data.getData() != null && coverTarget != null) {
            Uri uri = data.getData();
            new Thread(() -> {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    Bitmap bmp = BitmapFactory.decodeStream(in);
                    if (bmp != null) {
                        Bitmap scaled = Bitmap.createScaledBitmap(bmp, 400, 500, false);
                        try (FileOutputStream out = new FileOutputStream(coverFile(coverTarget))) {
                            scaled.compress(Bitmap.CompressFormat.PNG, 100, out);
                        }
                    }
                } catch (Exception ignored) {}
                runOnUiThread(this::refresh);
            }).start();
        }
    }

    private final java.util.Map<String, Uri> pendingCovers = new java.util.HashMap<>();

    private int[] scanFolder(Uri tree) {
        int[] counts = {0, 0};
        pendingCovers.clear();
        try {
            String rootId = DocumentsContract.getTreeDocumentId(tree);
            scanFolderRec(tree, rootId, counts, 0);
        } catch (Exception ignored) {}
        // Portada automática: imagen con el mismo nombre que la ROM (ej. Pokemon.png)
        File[] files = romDir.listFiles();
        if (files != null) for (File rom : files) {
            Uri img = pendingCovers.get(displayName(rom).toLowerCase());
            if (img != null && !coverFile(rom).exists()) {
                try (InputStream in = getContentResolver().openInputStream(img)) {
                    Bitmap bmp = BitmapFactory.decodeStream(in);
                    if (bmp != null) try (FileOutputStream out = new FileOutputStream(coverFile(rom))) {
                        Bitmap.createScaledBitmap(bmp, 400, 500, false)
                                .compress(Bitmap.CompressFormat.PNG, 100, out);
                    }
                } catch (Exception ignored) {}
            }
        }
        pendingCovers.clear();
        return counts;
    }

    private void scanFolderRec(Uri tree, String docId, int[] counts, int depth) {
        if (depth > 6 || counts[0] > 500) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        try (Cursor c = getContentResolver().query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (name == null) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    scanFolderRec(tree, id, counts, depth + 1);
                    continue;
                }
                String low = name.toLowerCase();
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                if (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".webp")) {
                    pendingCovers.put(name.substring(0, name.lastIndexOf('.')).toLowerCase(), doc);
                    continue;
                }
                if (low.endsWith(".zip")) {
                    int n = extractZipRoms(doc);
                    if (n > 0) counts[0] += n; else counts[1]++;
                } else if (low.endsWith(".gba") || low.endsWith(".gb") ||
                        low.endsWith(".gbc") || low.endsWith(".sgb")) {
                    File dst = new File(romDir, new File(name).getName());
                    if (dst.exists()) counts[1]++;
                    else if (copyUri(doc, dst)) counts[0]++; else counts[1]++;
                }
            }
        } catch (Exception ignored) {}
    }

    private int extractZipRoms(Uri uri) {
        int count = 0;
        try (InputStream raw = getContentResolver().openInputStream(uri);
             ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry; byte[] buf = new byte[65536];
            while ((entry = zip.getNextEntry()) != null) {
                String name = new File(entry.getName()).getName();
                String low = name.toLowerCase();
                if (!entry.isDirectory() && (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg"))) {
                    // Portada automática dentro del ZIP: mismo nombre que la ROM
                    String base = name.substring(0, name.lastIndexOf('.'));
                    for (String ext : new String[]{".gba", ".gb", ".gbc", ".sgb"}) {
                        File romGuess = new File(romDir, base + ext);
                        if (!coverFile(romGuess).exists()) {
                            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                            byte[] ibuf = new byte[65536]; int in2;
                            while ((in2 = zip.read(ibuf)) > 0 && bos.size() < 8 * 1024 * 1024) bos.write(ibuf, 0, in2);
                            byte[] imgBytes = bos.toByteArray();
                            Bitmap bmp = BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.length);
                            if (bmp != null) try (FileOutputStream out = new FileOutputStream(coverFile(romGuess))) {
                                Bitmap.createScaledBitmap(bmp, 400, 500, false)
                                        .compress(Bitmap.CompressFormat.PNG, 100, out);
                            } catch (Exception ignored) {}
                            break;
                        }
                    }
                    continue;
                }
                if (entry.isDirectory() || !(low.endsWith(".gba") || low.endsWith(".gb") ||
                        low.endsWith(".gbc") || low.endsWith(".sgb"))) continue;
                File dst = new File(romDir, name);
                long total = 0; boolean tooBig = false;
                try (FileOutputStream out = new FileOutputStream(dst)) {
                    int n;
                    while ((n = zip.read(buf)) > 0) {
                        total += n;
                        if (total > 64L * 1024 * 1024) { tooBig = true; break; }
                        out.write(buf, 0, n);
                    }
                }
                if (tooBig) dst.delete(); else count++;
            }
        } catch (Exception ignored) {}
        return count;
    }

    private void addDirToZip(ZipOutputStream zip, File dir, String prefix) throws Exception {
        File[] files = dir.listFiles();
        if (files == null) return;
        byte[] buf = new byte[65536];
        for (File f : files) {
            if (f.isDirectory()) { addDirToZip(zip, f, prefix + f.getName() + "/"); continue; }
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
            return true;
        } catch (Exception e) { return false; }
    }

    private boolean importBackup(Uri uri) {
        int count = 0;
        try (ZipInputStream zip = new ZipInputStream(getContentResolver().openInputStream(uri))) {
            ZipEntry entry; byte[] buf = new byte[65536];
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/');
                if (entry.isDirectory() || !(name.startsWith("saves/") || name.startsWith("states/") || name.startsWith("covers/"))) continue;
                String base = new File(name).getName();
                if (base.isEmpty()) continue;
                File dir = new File(getFilesDir(), name.substring(0, name.indexOf('/')));
                dir.mkdirs();
                long total = 0; boolean tooBig = false;
                File dst = new File(dir, base);
                try (FileOutputStream out = new FileOutputStream(dst)) {
                    int n;
                    while ((n = zip.read(buf)) > 0) {
                        total += n;
                        if (total > 64L * 1024 * 1024) { tooBig = true; break; }
                        out.write(buf, 0, n);
                    }
                }
                if (tooBig) dst.delete(); else count++;
            }
        } catch (Exception ignored) {}
        return count > 0;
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

    private boolean copyUri(Uri uri, File dst) {
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return true;
        } catch (Exception e) { return false; }
    }

    private interface Chooser { void onChoose(int i); }

    private void choose(String title, String[] opts, int current, Chooser cb) {
        new AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(opts, current, (d, w) -> { cb.onChoose(w); d.dismiss(); })
                .show();
    }

    private void showSettings() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(10));
        scroll.addView(box);

        addSettingButton(box, "🎨 Tema: " + Prefs.TEMAS[prefs.tema()], v ->
                choose("Tema", Prefs.TEMAS, prefs.tema(), i -> { prefs.set("tema", i); buildUi(); }));
        addSettingButton(box, "🕹 Estilo de botones: " + Prefs.ESTILOS_BOTON[prefs.estiloBoton()], v ->
                choose("Estilo de botones", Prefs.ESTILOS_BOTON, prefs.estiloBoton(),
                        i -> prefs.set("estiloBoton", i)));
        addSettingButton(box, "▦ Vista biblioteca: " + Prefs.VISTAS[prefs.vista()], v ->
                choose("Vista", Prefs.VISTAS, prefs.vista(), i -> { prefs.set("vista", i); buildUi(); }));

        addSlider(box, "Opacidad de botones", prefs.opacidad(), 30, 100,
                v -> prefs.set("opacidad", v));
        addSlider(box, "Tamaño de botones", prefs.tamanoBotones(), 70, 140,
                v -> prefs.set("tamano", v));
        addSettingButton(box, "🔘 Tamaño preferido: " + Prefs.TAMANOS_BOTONES[prefs.tamanoPreset()] + " (Chico/Mediano/Grande)", v ->
                choose("Tamaño de botones", Prefs.TAMANOS_BOTONES, prefs.tamanoPreset(),
                        i -> prefs.set("tamano", Prefs.TAMANO_BOTONES_VALOR[i])));
        addSettingButton(box, "📐 Pantalla del juego: " + Prefs.ESCALA_PANTALLA[prefs.escalaPantalla()], v ->
                choose("Pantalla del juego", Prefs.ESCALA_PANTALLA, prefs.escalaPantalla(),
                        i -> prefs.set("escalaPantalla", i)));
        addToggle(box, "🔎 Escaneo automático de carpeta al iniciar", prefs.escaneoAutomatico(),
                v -> prefs.set("escaneoAutomatico", v));
        addSettingButton(box, prefs.texto("carpetaRoms", "").isEmpty() ?
                "📁 Elegir carpeta de ROMs" : "📁 Cambiar carpeta de ROMs (guardada)", v -> pickRomFolder());
        addToggle(box, "Vibración al tocar", prefs.vibracion(), v -> prefs.set("vibracion", v));
        addToggle(box, "Sonido", prefs.sonido(), v -> prefs.set("sonido", v));
        addSettingButton(box, "📺 Filtro de pantalla: " + Prefs.FILTROS[prefs.filtroPantalla()], v ->
                choose("Filtro de pantalla", Prefs.FILTROS, prefs.filtroPantalla(),
                        i -> { prefs.set("filtroPantalla", i); prefs.set("filtro", i == 1); }));
        addToggle(box, "Turbo botón A", prefs.turboA(), v -> prefs.set("turboA", v));
        addToggle(box, "Turbo botón B", prefs.turboB(), v -> prefs.set("turboB", v));
        addToggle(box, "Botones macro A+B y L+R", prefs.macros(), v -> prefs.set("macros", v));
        addSettingButton(box, "🔄 Orientación: " + Prefs.ORIENTACIONES[prefs.orientacion()], v ->
                choose("Orientación del juego", Prefs.ORIENTACIONES, prefs.orientacion(),
                        i -> prefs.set("orientacion", i)));
        addSettingButton(box, "🖼 Relleno de pantalla: " + Prefs.MARCOS[prefs.marco()], v ->
                choose("Relleno de pantalla (estilo consola)", Prefs.MARCOS, prefs.marco(), i -> prefs.set("marco", i)));
        addSettingButton(box, "🎮 Carcasa horizontal: " + Prefs.CARCASAS_HORIZONTAL[prefs.carcasaHorizontal()], v ->
                choose("Carcasa horizontal", Prefs.CARCASAS_HORIZONTAL, prefs.carcasaHorizontal(),
                        i -> prefs.set("carcasaHorizontal", i)));
        addSettingButton(box, "⚡ Rendimiento: " + Prefs.RENDIMIENTO[prefs.rendimiento()], v ->
                choose("Rendimiento", Prefs.RENDIMIENTO, prefs.rendimiento(), i -> prefs.set("rendimiento", i)));
        addToggle(box, "Perfil de controles por juego", prefs.perfilPorJuego(), v -> prefs.set("perfilPorJuego", v));
        addToggle(box, "💾 Guardado automático de estado (guarda al salir/cerrar y carga al abrir)",
                prefs.estadoAutomatico(), v -> prefs.set("estadoAutomatico", v));
        addSettingButton(box, "🎮 Consola para juegos GB/GBC: " + Prefs.MODELOS_GB[prefs.modeloGb()], v ->
                choose("Consola para juegos GB/GBC", Prefs.MODELOS_GB, prefs.modeloGb(),
                        i -> prefs.set("modeloGb", i)));
        addSettingButton(box, "↺ Restablecer posición de botones", v -> {
            prefs.borrarPosiciones();
            Toast.makeText(this, "Posiciones restablecidas", Toast.LENGTH_SHORT).show();
        });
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

        TextView about = new TextView(this);
        about.setText("\nOrange GBA 1.8 · Creado por Brandon Alberto Mendoza Morales (zakponeck)\n" +
                "Núcleo de emulación mGBA de Jeffrey Pfau (endrift) y colaboradores, licencia MPL-2.0.\n" +
                "Código fuente del núcleo: github.com/libretro/mgba · Crédito completo a su creador.\n" +
                "Interfaz y puente propios. Sin juegos incluidos.");
        about.setTextSize(13);
        box.addView(about);

        new AlertDialog.Builder(this).setTitle("Personalizar").setView(scroll)
                .setPositiveButton("Listo", null).show();
    }

    private void addSettingButton(LinearLayout box, String text, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text); b.setAllCaps(false); b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setOnClickListener(click);
        box.addView(b);
    }

    private interface IntCb { void onValue(int v); }
    private interface BoolCb { void onValue(boolean v); }

    private void addSlider(LinearLayout box, String label, int value, int min, int max, IntCb cb) {
        TextView t = new TextView(this);
        t.setText(label + ": " + value + "%");
        box.addView(t);
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min); bar.setProgress(value - min);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                t.setText(label + ": " + (p + min) + "%");
                cb.onValue(p + min);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(bar);
    }

    private void addToggle(LinearLayout box, String label, boolean value, BoolCb cb) {
        android.widget.CheckBox check = new android.widget.CheckBox(this);
        check.setText(label); check.setChecked(value);
        check.setOnCheckedChangeListener((v, checked) -> cb.onValue(checked));
        box.addView(check);
    }
}
