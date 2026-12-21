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
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.GridView;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_ROM = 1, REQ_COVER = 2;
    private Prefs prefs;
    private File romDir, coverDir;
    private List<File> roms = new ArrayList<>();
    private File coverTarget;
    private GridView grid;
    private ListView list;
    private TextView empty;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        romDir = new File(getFilesDir(), "roms"); romDir.mkdirs();
        coverDir = new File(getFilesDir(), "covers"); coverDir.mkdirs();
        buildUi();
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
        root.addView(actions);

        empty = new TextView(this);
        empty.setText("Sin juegos todavía.\nToca «Agregar ROMs» y elige tus archivos .gba, .gb o .gbc.\n\nOrange GBA no incluye juegos: usa copias de tus propios cartuchos.");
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
        roms.sort(Comparator.comparing(f -> f.getName().toLowerCase()));
        boolean isList = prefs.vista() == 1;
        if (grid != null) grid.setVisibility(isList || roms.isEmpty() ? View.GONE : View.VISIBLE);
        if (list != null) list.setVisibility(isList && !roms.isEmpty() ? View.VISIBLE : View.GONE);
        if (empty != null) empty.setVisibility(roms.isEmpty() ? View.VISIBLE : View.GONE);
        if (grid != null && grid.getAdapter() != null) ((BaseAdapter) grid.getAdapter()).notifyDataSetChanged();
        if (list != null && list.getAdapter() != null) ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
    }

    private String displayName(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    private File coverFile(File rom) { return new File(coverDir, rom.getName() + ".png"); }

    /** Carátula: imagen del usuario o portada generada con degradado + iniciales. */
    private Bitmap coverBitmap(File rom, int w, int h) {
        File cf = coverFile(rom);
        if (cf.exists()) {
            Bitmap bmp = BitmapFactory.decodeFile(cf.getAbsolutePath());
            if (bmp != null) return Bitmap.createScaledBitmap(bmp, w, h, true);
        }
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
            label.setText(displayName(rom));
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

    private void play(File rom) {
        Intent i = new Intent(this, EmulatorActivity.class);
        i.putExtra("rom", rom.getAbsolutePath());
        startActivity(i);
    }

    private void romMenu(File rom) {
        String[] opts = {"▶ Jugar", "🖼 Cambiar carátula", "↺ Quitar carátula", "✎ Renombrar", "🗑 Eliminar ROM"};
        new AlertDialog.Builder(this)
                .setTitle(displayName(rom))
                .setItems(opts, (d, w) -> {
                    switch (w) {
                        case 0: play(rom); break;
                        case 1:
                            coverTarget = rom;
                            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            pick.setType("image/*");
                            startActivityForResult(pick, REQ_COVER);
                            break;
                        case 2:
                            coverFile(rom).delete(); refresh(); break;
                        case 3: renameRom(rom); break;
                        case 4:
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
                    if (!(low.endsWith(".gba") || low.endsWith(".gb") || low.endsWith(".gbc") || low.endsWith(".sgb"))) {
                        bad++; continue;
                    }
                    if (copyUri(uri, new File(romDir, name))) ok++; else bad++;
                }
                int fok = ok, fbad = bad;
                runOnUiThread(() -> {
                    refresh();
                    Toast.makeText(this, fok + " ROM(s) agregadas" +
                            (fbad > 0 ? " · " + fbad + " ignoradas (no .gba/.gb/.gbc)" : ""),
                            Toast.LENGTH_LONG).show();
                });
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
        addToggle(box, "Vibración al tocar", prefs.vibracion(), v -> prefs.set("vibracion", v));
        addToggle(box, "Sonido", prefs.sonido(), v -> prefs.set("sonido", v));
        addToggle(box, "Filtro suave de imagen", prefs.filtroSuave(), v -> prefs.set("filtro", v));

        TextView about = new TextView(this);
        about.setText("\nOrange GBA 1.0 · Creado por Brandon Alberto Mendoza Morales (zakponeck)\n" +
                "Núcleo de emulación mGBA (licencia MPL-2.0), código fuente: github.com/libretro/mgba\n" +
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
