
package com.zakponeck.orangegba;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** Tercera ronda: biblioteca pro, parches, notas, sync, accesibilidad y límites honestos. */
public class ExtrasActivity extends Activity {
    private static final int REQ_PATCH=11, REQ_GUIDE=12, REQ_SYNC_FOLDER=13;
    private Prefs prefs; private File romDir, romFile; private LinearLayout box;
    private TextView status, counterView, timerView;
    private long timerStart=0, timerAccum=0; private boolean timerRunning=false;
    private final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());

    @Override protected void onCreate(Bundle b){
        super.onCreate(b); prefs=new Prefs(this);
        romDir=new File(getFilesDir(),"roms"); romDir.mkdirs();
        String rp=getIntent().getStringExtra("rom"); if(rp!=null) romFile=new File(rp);
        ScrollView scroll=new ScrollView(this); scroll.setBackgroundColor(Prefs.TEMA_FONDO[prefs.tema()]);
        box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(16),dp(16),dp(16),dp(32));
        scroll.addView(box); setContentView(scroll);
        Compat.applyInsets(scroll,0,0,0,0);
        build();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration cfg){super.onConfigurationChanged(cfg); /* Girar no reconstruye: no se pierde lo escrito ni el temporizador. */ if(box!=null)box.requestLayout();}
    @Override protected void onPause(){super.onPause(); handler.removeCallbacksAndMessages(null);}
    @Override protected void onResume(){super.onResume(); if(timerRunning)tickTimer();}
    @Override protected void onDestroy(){handler.removeCallbacksAndMessages(null); super.onDestroy();}
    private int dp(int v){return (int)(v*getResources().getDisplayMetrics().density);}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    private TextView title(String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextColor(Color.WHITE);t.setTextSize(size);t.setTypeface(null,android.graphics.Typeface.BOLD);t.setMaxLines(2);t.setLineSpacing(0,1.05f);t.setPadding(0,dp(14),0,dp(6));box.addView(t);return t;}
    private TextView text(String s){TextView t=new TextView(this);t.setText(s);t.setTextColor(0xFFDDDDDD);t.setTextSize(15);t.setLineSpacing(0,1.15f);t.setPadding(0,dp(4),0,dp(8));box.addView(t);return t;}
    private Button button(String s,View.OnClickListener c){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextColor(Color.WHITE);b.setTextSize(15);b.setMinHeight(dp(52));b.setMaxLines(2);b.setLineSpacing(0,1.05f);b.setEllipsize(android.text.TextUtils.TruncateAt.END);b.setGravity(Gravity.CENTER_VERTICAL);b.setPadding(dp(14),dp(8),dp(14),dp(8));GradientDrawable bg=new GradientDrawable();bg.setColor(Prefs.TEMA_ACENTO[prefs.tema()]);bg.setCornerRadius(dp(14));b.setBackground(bg);b.setOnClickListener(c);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);lp.topMargin=dp(4);lp.bottomMargin=dp(4);box.addView(b,lp);return b;}
    private EditText input(String hint,String value,boolean multi){EditText e=new EditText(this);e.setHint(hint);e.setText(value);e.setTextColor(Color.WHITE);e.setHintTextColor(0xFFAAAAAA);e.setTextSize(15);e.setMinHeight(dp(52));e.setPadding(dp(14),dp(10),dp(14),dp(10));GradientDrawable ibg=new GradientDrawable();ibg.setColor(0x22FFFFFF);ibg.setCornerRadius(dp(14));ibg.setStroke(dp(1),Prefs.TEMA_ACENTO[prefs.tema()]);e.setBackground(ibg);if(multi){e.setMinLines(5);e.setGravity(Gravity.TOP);}else e.setSingleLine(true);box.addView(e);return e;}
    private CheckBox toggle(String label,String key,boolean def){CheckBox c=new CheckBox(this);c.setText(label);c.setTextColor(Color.WHITE);c.setTextSize(15);c.setMaxLines(2);c.setLineSpacing(0,1.05f);c.setButtonTintList(android.content.res.ColorStateList.valueOf(Prefs.TEMA_ACENTO[prefs.tema()]));c.setMinHeight(dp(52));c.setChecked(prefs.texto(key,def?"1":"0").equals("1"));c.setOnCheckedChangeListener((v,checked)->prefs.set(key,checked?"1":"0"));box.addView(c);return c;}
    private File[] roms(){File[] f=romDir.listFiles((d,n)->{String s=n.toLowerCase(Locale.ROOT);return s.endsWith(".gba")||s.endsWith(".gb")||s.endsWith(".gbc")||s.endsWith(".sgb");}); if(f==null)return new File[0]; Arrays.sort(f,Comparator.comparing(File::getName,String.CASE_INSENSITIVE_ORDER)); return f;}
    private String base(File f){String n=f.getName();int i=n.lastIndexOf('.');return i>0?n.substring(0,i):n;}
    private String ext(File f){String n=f.getName();int i=n.lastIndexOf('.');return i>=0?n.substring(i):".gba";}

    private void build(){
        box.removeAllViews();
        title("🧩 Tercera ronda",24);
        text(romFile==null?"Biblioteca, sincronización, skins, accesibilidad y extras.":"Juego: "+romFile.getName());
        status=text("");
        if(romFile!=null) gameSection();
        if(romFile!=null) thirdGameSection();
        netplaySection(); librarySection(); syncSection(); luaSection(); ocrSection(); lookSection(); accessSection(); performanceSection(); raSection(); limitsSection();
    }
    private void gameSection(){
        title("🎮 Este juego",19);
        EditText tags=input("Etiquetas separadas por coma (ej. Pokémon, RPG, hack)",prefs.texto("tags:"+romFile.getName(),""),false);
        button("🏷 Guardar etiquetas",v->{prefs.set("tags:"+romFile.getName(),tags.getText().toString().trim());toast("Etiquetas guardadas; filtra desde 🏷 en biblioteca");});
        EditText notes=input("Notas / guía offline de este juego",readText(noteFile()),true);
        button("📝 Guardar notas/guía",v->toast(writeText(noteFile(),notes.getText().toString())?"Notas guardadas offline":"No se pudieron guardar las notas"));
        button("📂 Importar guía .txt offline",v->{Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("text/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,REQ_GUIDE);});
        counterView=text("👣 Encuentros: "+prefs.texto("enc:"+romFile.getName(),"0"));
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);box.addView(row);
        // Botones del contador dentro de la pantalla (no diálogo texto)
        Button plus=button("＋ Encuentro",v->setCounter(1)); Button minus=button("－ Quitar",v->setCounter(-1)); Button reset=button("↺ Contador a 0",v->{prefs.set("enc:"+romFile.getName(),"0");counterView.setText("👣 Encuentros: 0");});
        // En fila de verdad (antes quedaban apilados a todo el ancho).
        for(Button cb:new Button[]{plus,minus,reset}){box.removeView(cb);LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1);clp.setMargins(dp(3),dp(4),dp(3),dp(4));row.addView(cb,clp);}
        timerView=text("⏱ Temporizador: 00:00");
        button("⏱ Iniciar/pausar temporizador",v->{if(timerRunning){timerAccum+=System.currentTimeMillis()-timerStart;timerRunning=false;}else{timerStart=System.currentTimeMillis();timerRunning=true;tickTimer();}});
        button("↺ Temporizador a 0",v->{timerRunning=false;timerAccum=0;timerView.setText("⏱ Temporizador: 00:00");});
        button("🧩 Aplicar parche IPS / UPS / BPS (crea ROM nueva)",v->{Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,REQ_PATCH);});
        saveEditor();
    }

    private void thirdGameSection(){
        title("🚀 Tercera ronda · este juego",19);
        // Checklist / guía interactiva offline
        text("✅ Checklist offline: escribe una tarea por línea; marca con [x] al completar.");
        EditText checklist=input("Ej. [ ] Primer gimnasio\n[x] Conseguir bicicleta",prefs.texto("check:"+romFile.getName(),""),true);
        button("✅ Guardar checklist",v->{prefs.set("check:"+romFile.getName(),checklist.getText().toString());int done=0,total=0;for(String l:checklist.getText().toString().split("\n")){if(l.trim().isEmpty())continue;total++;if(l.trim().toLowerCase(Locale.ROOT).startsWith("[x]"))done++;}status.setText("✅ Checklist: "+done+"/"+total+" completado");});
        // ROM hack metadata
        EditText hackBase=input("ROM hack: juego base (ej. Pokémon Esmeralda)",prefs.texto("hackBase:"+romFile.getName(),""),false);
        EditText hackVer=input("Versión del hack / compatibilidad",prefs.texto("hackVer:"+romFile.getName(),""),false);
        button("🧬 Guardar datos de ROM hack",v->{prefs.set("hackBase:"+romFile.getName(),hackBase.getText().toString().trim());prefs.set("hackVer:"+romFile.getName(),hackVer.getText().toString().trim());toast("Datos de hack guardados");});
        button("🧬 Ver ROM hacks marcados",v->{StringBuilder sb=new StringBuilder();for(File f:roms()){String b=prefs.texto("hackBase:"+f.getName(),"");if(!b.isEmpty())sb.append("• ").append(f.getName()).append(" ← ").append(b).append(" ").append(prefs.texto("hackVer:"+f.getName(),"")).append("\n");}status.setText(sb.length()==0?"Sin hacks marcados todavía.":sb.toString());});
        pokemonSection();
        translatorSection();
    }
    private void pokemonSection(){
        title("⚡ Editor Pokémon seguro (Gen 3)",19);
        text("Valida secciones y checksum de partidas Pokémon GBA de 128 KB. Reparar crea respaldo fechado antes. No edita equipo/cajas a ciegas: eso puede corromper si el hack cambia offsets.");
        button("⚡ Validar checksum Pokémon Gen 3",v->status.setText(pokemonReport(false)));
        button("🛠 Reparar checksum con respaldo",v->new AlertDialog.Builder(this).setTitle("Reparar checksum").setMessage("Se crea respaldo fechado y se recalculan checksums de secciones Gen 3.").setPositiveButton("Reparar",(d,w)->status.setText(pokemonReport(true))).setNegativeButton("Cancelar",null).show());
    }
    private String pokemonReport(boolean repair){
        try{
            File sav=new File(new File(getFilesDir(),"saves"),romFile.getName()+".sav");
            if(!sav.exists())return "⚡ No hay .sav todavía.";
            byte[] d=readAll(new FileInputStream(sav));
            if(d.length<131072)return "⚡ .sav de "+d.length+" bytes: no parece Pokémon Gen 3 de 128 KB.";
            byte[] original=d.clone(); // respaldo previo a reparar checksums
            SafeLogic.PokemonResult result=SafeLogic.pokemonChecksum(d,repair);
            int valid=result.valid,total=result.total,repaired=result.repaired;
            if(total==0)return "⚡ No se encontraron secciones Pokémon Gen 3 válidas (firma 0x08012025).";
            if(repair&&repaired>0){
                File bakDir=new File(new File(getFilesDir(),"saves"),"respaldos-editor");bakDir.mkdirs();
                File bak=new File(bakDir,romFile.getName()+".pokemon-"+System.currentTimeMillis()+".bak");
                try(FileOutputStream o=new FileOutputStream(bak)){o.write(original);o.getFD().sync();}
                File tmp=new File(sav.getAbsolutePath()+".tmp");try(FileOutputStream o=new FileOutputStream(tmp)){o.write(d);o.getFD().sync();}
                if(!tmp.renameTo(sav)){try(FileOutputStream o=new FileOutputStream(sav)){o.write(d);}tmp.delete();}
                return "⚡ Checksum reparado en "+repaired+" sección(es). Válidas "+valid+"/"+total+". Respaldo: "+bak.getName();
            }
            return "⚡ Pokémon Gen 3: secciones válidas "+valid+"/"+total+(valid==total?" ✅":" ⚠ hay checksum incorrecto");
        }catch(Exception e){return "⚡ Error validando: "+e.getMessage();}
    }
    private void translatorSection(){
        title("🌐 Traductor offline de menús",19);
        text("Diccionario offline EN/JA → ES para palabras comunes de menús. No es OCR automático: escribe/pega el texto que ves. Sin internet.");
        EditText src=input("Texto del juego (ej. Save Continue Options はい いいえ)","",true);
        button("🌐 Traducir offline",v->status.setText("🌐 "+translateOffline(src.getText().toString())));
    }
    private String translateOffline(String s){
        Map<String,String> m=new HashMap<>();
        String[][] pairs={{"save","guardar"},{"load","cargar"},{"continue","continuar"},{"new game","nueva partida"},{"options","opciones"},{"yes","sí"},{"no","no"},{"cancel","cancelar"},{"back","atrás"},{"item","objeto"},{"items","objetos"},{"pokemon","Pokémon"},{"battle","batalla"},{"fight","luchar"},{"run","huir"},{"bag","mochila"},{"party","equipo"},{"map","mapa"},{"town","pueblo"},{"city","ciudad"},{"gym","gimnasio"},{"badge","medalla"},{"level","nivel"},{"health","salud"},{"attack","ataque"},{"defense","defensa"},{"speed","velocidad"},{"はい","sí"},{"いいえ","no"},{"セーブ","guardar"},{"つづきから","continuar"},{"はじめから","nueva partida"},{"どうぐ","objetos"},{"ポケモン","Pokémon"},{"たたかう","luchar"},{"にげる","huir"},{"もどる","atrás"}};
        for(String[] p:pairs)m.put(p[0],p[1]);
        String out=s;
        List<String> keys=new ArrayList<>(m.keySet());keys.sort((a,b)->b.length()-a.length());
        for(String k:keys)out=out.replaceAll("(?i)"+java.util.regex.Pattern.quote(k),m.get(k));
        return out;
    }
    private void netplaySection(){
        title("🌐 Netplay / Link internet 2-4 jugadores",19);
        text("Sala para dos teléfonos (WiFi/Bluetooth) y link GBA de 3-4 teléfonos por WiFi/internet: el anfitrión comparte código con su IP; los invitados lo pegan. Cada teléfono simula todas las consolas con entradas deterministas (retraso fijo ~167 ms). En internet el anfitrión debe abrir/reenvi­ar TCP 47620 y UDP 47622 en su router, o usar VPN/Tailscale. Sin servidor central no hay sala pública automática; CGNAT sin VPN puede impedir entrar.");
        if(romFile==null){text("Abre Tercera ronda desde un juego para crear/unirte a una sala con esa ROM.");return;}
        EditText ip=input("IP pública o VPN del anfitrión",prefs.texto("netplayIp",""),false);
        button("🎟 Crear código de sala",v->{String host=ip.getText().toString().trim();if(!host.matches("\\d{1,3}(\\.\\d{1,3}){3}")){toast("Escribe IP válida");return;}prefs.set("netplayIp",host);String code=roomCode(host);status.setText("🎟 Código de sala: "+code+"\nCompártelo. Luego toca Crear sala.");});
        button("🌐 Crear sala (anfitrión)",v->{Intent i=new Intent(this,WifiActivity.class);i.putExtra("host",true);i.putExtra("rom",romFile.getAbsolutePath());i.putExtra("netplay",true);startActivity(i);});
        EditText code=input("Pega código de sala del anfitrión","",false);
        button("🌐 Unirse con código (2 jugadores)",v->{String host=decodeRoom(code.getText().toString().trim());if(host==null){toast("Código inválido");return;}Intent i=new Intent(this,WifiActivity.class);i.putExtra("host",false);i.putExtra("rom",romFile.getAbsolutePath());i.putExtra("peerIp",host);i.putExtra("netplay",true);startActivity(i);});
        if(romFile.getName().toLowerCase(Locale.ROOT).endsWith(".gba")){
            button("🌐 Link internet 3 jugadores · Crear sala",v->startNetLink(true,3));
            button("🌐 Link internet 4 jugadores · Crear sala",v->startNetLink(true,4));
            button("🌐 Link internet 3-4 · Unirse con código de arriba",v->{
                String[] decoded=NetLinkActivity.decodeRoom(code.getText().toString());
                if(decoded==null){toast("Código/IP inválido");return;}
                Intent i=new Intent(this,NetLinkActivity.class);i.putExtra("host",false);
                i.putExtra("players",Integer.parseInt(decoded[1]));i.putExtra("peerIp",decoded[0]);
                i.putExtra("rom",romFile.getAbsolutePath());startActivity(i);
            });
        } else text("Link 3-4 solo GBA; GB/GBC máximo 2 por hardware.");
    }
    private void startNetLink(boolean host,int players){
        Intent i=new Intent(this,NetLinkActivity.class);i.putExtra("host",host);
        i.putExtra("players",players);i.putExtra("rom",romFile.getAbsolutePath());startActivity(i);
    }
    private String roomCode(String ip){try{String[] p=ip.split("\\.");byte[] b=new byte[4];for(int i=0;i<4;i++)b[i]=(byte)Integer.parseInt(p[i]);return "OGB-"+Base64.encodeToString(b,Base64.NO_WRAP|Base64.URL_SAFE).replace("=","");}catch(Exception e){return "";}}
    private String decodeRoom(String code){try{if(code.toUpperCase(Locale.ROOT).startsWith("OGB-"))code=code.substring(4);byte[] b=Base64.decode(code,Base64.URL_SAFE);if(b.length!=4)return null;return (b[0]&255)+"."+(b[1]&255)+"."+(b[2]&255)+"."+(b[3]&255);}catch(Exception e){return null;}}
    private void performanceSection(){
        title("⚡ Rendimiento / batería / audio",19);
        String[] modes={"Equilibrado","Rendimiento","Ahorro batería"};
        int cur=0;try{cur=Integer.parseInt(prefs.texto("rendimiento","0"));}catch(Exception ignored){}
        final int curF=Math.max(0,Math.min(2,cur));
        button("⚡ Perfil global: "+modes[curF],v->new AlertDialog.Builder(this).setTitle("Perfil de rendimiento").setSingleChoiceItems(modes,curF,(d,w)->{prefs.set("rendimiento",w);d.dismiss();build();}).show());
        if(romFile!=null){
            int pg=-1;try{pg=Integer.parseInt(prefs.texto("perf:"+romFile.getName(),"-1"));}catch(Exception ignored){}
            final int pgF=pg;
            button("🎮 Perfil de este juego: "+(pgF<0?"Global":modes[Math.max(0,Math.min(2,pgF))]),v->new AlertDialog.Builder(this).setTitle("Perfil por juego").setSingleChoiceItems(new String[]{"Global","Equilibrado","Rendimiento","Ahorro batería"},pgF+1,(d,w)->{prefs.set("perf:"+romFile.getName(),String.valueOf(w-1));d.dismiss();build();}).show());
        }
        toggle("📊 Mostrar FPS y frametime en el juego","showFps",false);
        toggle("🔊 Audio de baja latencia (buffer corto)","audioLowLatency",false);
        toggle("🎙 MP4 con micrófono + audio del juego","mp4Mic",false);
        text("Ahorro batería reduce rebobinado; Rendimiento lo hace más frecuente. FPS/frametime se ven arriba en el juego si lo activas.");
    }
    private void setCounter(int d){int n=0;try{n=Integer.parseInt(prefs.texto("enc:"+romFile.getName(),"0"));}catch(Exception ignored){} n=Math.max(0,n+d);prefs.set("enc:"+romFile.getName(),String.valueOf(n));counterView.setText("👣 Encuentros: "+n);}
    private void tickTimer(){if(!timerRunning)return;long ms=timerAccum+System.currentTimeMillis()-timerStart;long s=ms/1000;timerView.setText(String.format(Locale.ROOT,"⏱ Temporizador: %02d:%02d",s/60,s%60));handler.postDelayed(this::tickTimer,1000);}
    private File noteFile(){File d=new File(getFilesDir(),"notes");d.mkdirs();return new File(d,romFile.getName()+".txt");}
    private String readText(File f){try{return new String(readAll(new FileInputStream(f)),StandardCharsets.UTF_8);}catch(Exception e){return "";}}
    private boolean writeText(File f,String s){File tmp=new File(f.getAbsolutePath()+".tmp");try{if(f.getParentFile()!=null)f.getParentFile().mkdirs();try(FileOutputStream o=new FileOutputStream(tmp)){o.write(s.getBytes(StandardCharsets.UTF_8));o.getFD().sync();}if(tmp.renameTo(f))return true;File bak=new File(f.getAbsolutePath()+".bak");bak.delete();boolean movedOld=!f.exists()||f.renameTo(bak);if(movedOld&&tmp.renameTo(f)){bak.delete();return true;}if(movedOld&&bak.exists()&&!f.exists())bak.renameTo(f);tmp.delete();return false;}catch(Exception e){tmp.delete();return false;}}
    private void saveEditor(){
        File sav=new File(new File(getFilesDir(),"saves"),romFile.getName()+".sav");
        text("🛠 Editor de partida .sav: "+(sav.exists()?sav.length()+" bytes":"aún no hay .sav")+". Antes de escribir se crea respaldo con fecha en saves/respaldos-editor.");
        EditText off=input("Desplazamiento hex (ej. 0x100 o 100)", "0x0",false);
        EditText val=input("Valor hex (ej. FF o 9999)", "",false);
        EditText size=input("Bytes a escribir: 1, 2 o 4 (little-endian)", "1",false);
        button("✎ Escribir en .sav con respaldo",v->{
            try{
                if(!sav.exists()){toast("No hay partida .sav todavía");return;}
                int o=parseHex(off.getText().toString()); long value=parseHexLong(val.getText().toString()); int n=Integer.parseInt(size.getText().toString().trim());
                if(n!=1&&n!=2&&n!=4)throw new Exception("bytes");
                byte[] data=readAll(new FileInputStream(sav));
                byte[] original=data.clone(); // respaldo ANTES de alterar (antes el .bak guardaba ya editado)
                SafeLogic.writeSavValue(data,o,value,n);
                File bakDir=new File(new File(getFilesDir(),"saves"),"respaldos-editor");bakDir.mkdirs();
                File bak=new File(bakDir,romFile.getName()+"."+System.currentTimeMillis()+".bak");
                try(FileOutputStream o2=new FileOutputStream(bak)){o2.write(original);o2.getFD().sync();}
                File tmp=new File(sav.getAbsolutePath()+".tmp");try(FileOutputStream o2=new FileOutputStream(tmp)){o2.write(data);o2.getFD().sync();}
                if(!tmp.renameTo(sav)){try(FileOutputStream o2=new FileOutputStream(sav)){o2.write(data);}tmp.delete();}
                toast("Guardado. Respaldo: "+bak.getName());
            }catch(Exception e){toast("No se escribió: revisa desplazamiento, valor y tamaño");}
        });
    }
    private int parseHex(String s){s=s.trim().toLowerCase(Locale.ROOT);if(s.startsWith("0x"))s=s.substring(2);return Integer.parseInt(s,16);}
    private long parseHexLong(String s){s=s.trim().toLowerCase(Locale.ROOT);if(s.startsWith("0x"))s=s.substring(2);return Long.parseLong(s,16);}

    private void librarySection(){
        title("📚 Biblioteca pro",19);
        text("Colecciones ya existen manteniendo presionado un juego. Aquí: etiquetas, duplicados exactos por SHA-256 y parches por juego.");
        button("🔎 Buscar duplicados exactos",v->findDuplicates());
        button("🏷 Ver etiquetas usadas",v->{
            TreeSet<String> all=new TreeSet<>();for(File f:roms())for(String t:prefs.texto("tags:"+f.getName(),"").split(","))if(!t.trim().isEmpty())all.add(t.trim());
            status.setText(all.isEmpty()?"Sin etiquetas todavía. Abre un juego → Tercera ronda → Etiquetas.":"Etiquetas: "+Compat.join(", ",all));
        });
    }
    private void findDuplicates(){
        status.setText("Calculando SHA-256…");
        new Thread(()->{
            Map<String,List<File>> map=new HashMap<>();
            for(File f:roms()){try{String h=sha256(f);map.computeIfAbsent(h,k->new ArrayList<>()).add(f);}catch(Exception ignored){}}
            List<List<File>> groups=new ArrayList<>();for(List<File> g:map.values())if(g.size()>1)groups.add(g);
            runOnUiThread(()->{
                if(groups.isEmpty()){status.setText("✅ Sin duplicados exactos.");return;}
                StringBuilder sb=new StringBuilder("Duplicados exactos:\n");
                for(List<File> g:groups){sb.append("• ");for(File f:g)sb.append(f.getName()).append("  ");sb.append("\n");}
                status.setText(sb.toString());
                new AlertDialog.Builder(this).setTitle("Borrar copias duplicadas").setMessage(sb+"\nSe conserva la primera de cada grupo y se borran solo las ROM repetidas. Partidas/estados no se tocan.")
                    .setPositiveButton("Borrar repetidas", (d,w)->{int n=0;for(List<File> g:groups)for(int i=1;i<g.size();i++)if(g.get(i).delete())n++;toast(n+" duplicada(s) borradas");status.setText("✅ "+n+" duplicada(s) borradas.");})
                    .setNegativeButton("Cancelar",null).show();
            });
        }).start();
    }
    private String sha256(File f)throws Exception{MessageDigest md=MessageDigest.getInstance("SHA-256");try(InputStream in=new FileInputStream(f)){byte[] buf=new byte[65536];int n;while((n=in.read(buf))>0)md.update(buf,0,n);}StringBuilder sb=new StringBuilder();for(byte b:md.digest())sb.append(String.format(Locale.ROOT,"%02x",b));return sb.toString();}

    private void syncSection(){
        title("☁ Sincronizar partidas/estados",19);
        text("Respaldo ZIP con partidas, estados, carátulas, notas y scripts Lua. Con usuario/contraseña solo https (http únicamente en tu red local) y la contraseña queda cifrada en el teléfono.  WebDAV directo; Drive/SMB por carpeta elegida del sistema (la app de Drive o tu explorador pone la carpeta). Sender/compartir usa el selector de Android.");
        EditText url=input("URL WebDAV del archivo (https://…/orange-gba-respaldo.zip)",prefs.texto("webdavUrl",""),false);
        EditText user=input("Usuario WebDAV",prefs.texto("webdavUser",""),false);
        EditText pass=input("Contraseña WebDAV (cifrada en este teléfono)",SecretStore.webdavPass(prefs),false);pass.setInputType(0x81);
        button("☁ Subir respaldo a WebDAV",v->{saveWebdav(url,user,pass);syncWebdav(true);});
        button("☁ Bajar respaldo de WebDAV",v->{saveWebdav(url,user,pass);new AlertDialog.Builder(this).setTitle("Bajar respaldo").setMessage("Reemplazará partidas/estados/carátulas actuales con los del servidor.").setPositiveButton("Bajar", (d,w)->syncWebdav(false)).setNegativeButton("Cancelar",null).show();});
        button("📁 Sincronizar con carpeta (Drive/SMB/SD)",v->{Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);startActivityForResult(i,REQ_SYNC_FOLDER);});
        button("📤 Compartir respaldo (Sender / otra app)",v->shareBackup());
        toggle("☁ Nube automática: subir a WebDAV al abrir (máx. 1 vez/hora)","cloudAuto",false);
        button("☁ Subir ahora a WebDAV (nube)",v->{saveWebdav(url,user,pass);status.setText("Subiendo…");new Thread(()->{try{CloudSync.upload(this,prefs);runOnUiThread(()->status.setText("✅ Nube: respaldo subido"));}catch(Exception e){runOnUiThread(()->status.setText("❌ Nube: "+e.getMessage()));}}).start();});
        text("☁ Nube directa Dropbox/OneDrive: registra tu propia app OAuth gratuita una vez (sin tarjeta), pega su Client ID aquí y autoriza en el navegador. Redirect a registrar: orangegba://oauth/dropbox y orangegba://oauth/onedrive. Tokens cifrados en este teléfono; nunca pongas tu contraseña de la nube aquí. Drive directo no: Google exige redirect con tu Client ID invertido y no se puede declarar antes de conocerlo; Drive sigue por carpeta del sistema.");
        EditText dropboxId=input("Client ID (App key) de tu app Dropbox",prefs.texto("dropboxClientId",""),false);
        button(CloudOAuth.connected(this,CloudOAuth.DROPBOX)?"☁ Dropbox conectado · volver a autorizar":"☁ Conectar Dropbox directo",v->connectCloud(CloudOAuth.DROPBOX,dropboxId));
        button("☁ Subir respaldo a Dropbox",v->cloudDirect(CloudOAuth.DROPBOX,true));
        button("☁ Bajar respaldo de Dropbox",v->confirmCloudDownload(CloudOAuth.DROPBOX));
        EditText onedriveId=input("Client ID de tu app OneDrive (Azure)",prefs.texto("onedriveClientId",""),false);
        button(CloudOAuth.connected(this,CloudOAuth.ONEDRIVE)?"☁ OneDrive conectado · volver a autorizar":"☁ Conectar OneDrive directo",v->connectCloud(CloudOAuth.ONEDRIVE,onedriveId));
        button("☁ Subir respaldo a OneDrive",v->cloudDirect(CloudOAuth.ONEDRIVE,true));
        button("☁ Bajar respaldo de OneDrive",v->confirmCloudDownload(CloudOAuth.ONEDRIVE));
        button("🔑 Registrar app en Dropbox (OAuth)",v->openUrl("https://www.dropbox.com/developers/apps"));
        button("🔑 Registrar app en OneDrive/Azure (OAuth)",v->openUrl("https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade"));
        button("🔑 Guía: registrar app en Google Drive (OAuth)",v->openUrl("https://console.cloud.google.com/apis/credentials"));
        button("🗂 Guardar versión local del respaldo",v->status.setText(saveLocalVersion()));
        button("🗂 Restaurar una versión local",v->restoreLocalVersion());
    }
    private String saveLocalVersion(){
        try{File dir=new File(getFilesDir(),"versiones-respaldo");dir.mkdirs();File zip=makeBackupZip();File dst=new File(dir,"orange-gba-"+System.currentTimeMillis()+".zip");try(InputStream in=new FileInputStream(zip);OutputStream o=new FileOutputStream(dst)){copy(in,o);}pruneVersions(dir);return "🗂 Versión guardada: "+dst.getName();}catch(Exception e){return "❌ Versión: "+e.getMessage();}
    }
    private void pruneVersions(File dir){File[] f=dir.listFiles((d,n)->n.endsWith(".zip"));if(f==null||f.length<=5)return;Arrays.sort(f,Comparator.comparingLong(File::lastModified));for(int i=0;i<f.length-5;i++)f[i].delete();}
    private void saveLocalVersionOrThrow()throws Exception{String r=saveLocalVersion();if(r.startsWith("❌"))throw new Exception("no se pudo guardar la versión local previa ("+r+")");}
    private void restoreLocalVersion(){
        File dir=new File(getFilesDir(),"versiones-respaldo");File[] f=dir.listFiles((d,n)->n.endsWith(".zip"));
        if(f==null||f.length==0){toast("Sin versiones locales todavía");return;}
        Arrays.sort(f,(a,b)->Long.compare(b.lastModified(),a.lastModified()));String[] names=new String[f.length];for(int i=0;i<f.length;i++)names[i]=f[i].getName();
        new AlertDialog.Builder(this).setTitle("Restaurar versión local").setItems(names,(d,w)->new Thread(()->{try{saveLocalVersionOrThrow();restoreBackupZip(f[w]);runOnUiThread(()->status.setText("✅ Versión restaurada: "+names[w]));}catch(Exception e){runOnUiThread(()->status.setText("❌ Restaurar: "+e.getMessage()));}}).start()).show();
    }
    private void saveWebdav(EditText u,EditText user,EditText p){prefs.set("webdavUrl",u.getText().toString().trim());prefs.set("webdavUser",user.getText().toString().trim());SecretStore.putWebdavPass(prefs,p.getText().toString());}
    private void connectCloud(String provider,EditText idInput){
        String clientId=idInput.getText().toString().trim();
        if(clientId.isEmpty()){toast("Pega primero el Client ID de tu app registrada");return;}
        try{openUrl(CloudOAuth.authorizeUrl(this,provider,clientId));status.setText("☁ Autoriza en el navegador; al volver quedará conectado.");}
        catch(Exception e){status.setText("☁ No se pudo iniciar OAuth: "+e.getMessage());}
    }
    private void confirmCloudDownload(String provider){
        new AlertDialog.Builder(this).setTitle("Bajar respaldo").setMessage("Reemplazará partidas/estados/carátulas actuales con los de la nube. Antes se guarda una versión local.")
            .setPositiveButton("Bajar",(d,w)->cloudDirect(provider,false)).setNegativeButton("Cancelar",null).show();
    }
    private void cloudDirect(String provider,boolean upload){
        String name=CloudOAuth.DROPBOX.equals(provider)?"Dropbox":"OneDrive";
        status.setText(upload?"Subiendo respaldo a "+name+"…":"Bajando respaldo de "+name+"…");
        new Thread(()->{try{
            if(upload)CloudOAuth.upload(this,provider);
            else{File zip=CloudOAuth.download(this,provider);saveLocalVersionOrThrow();restoreBackupZip(zip);}
            runOnUiThread(()->status.setText(upload?"✅ Respaldo subido a "+name:"✅ Respaldo bajado de "+name+" y restaurado"));
        }catch(Exception e){runOnUiThread(()->status.setText("❌ "+name+": "+e.getMessage()));}}).start();
    }
    private File makeBackupZip()throws Exception{
        // Una sola ruta de respaldo (CloudSync): saves/states/covers/notes/lua.
        // Antes esta copia omitía los scripts Lua y la nube directa no.
        return CloudSync.makeBackupZip(this);
    }
    private void addDir(ZipOutputStream z,File dir,String prefix)throws Exception{
        if(!dir.exists())return;File[] fs=dir.listFiles();if(fs==null)return;
        for(File f:fs){if(f.isDirectory()){addDir(z,f,prefix+"/"+f.getName());continue;}if(f.getName().endsWith(".tmp")||f.getName().endsWith(".bak")||f.getName().endsWith(".restore-tmp")||f.getName().endsWith(".restore-bak"))continue;z.putNextEntry(new ZipEntry(prefix+"/"+f.getName()));try(InputStream in=new FileInputStream(f)){copy(in,z);}z.closeEntry();}
    }
    private void restoreBackupZip(File zip)throws Exception{
        // Restauración en dos fases: primero se prepara TODO en temporales y se
        // valida (tope por archivo y total, rutas canónicas); si algo falla o
        // el ZIP no trae nada válido se lanza error y no se toca lo actual
        // (antes se saltaba lo malo en silencio y se anunciaba ✅ a medias).
        // Después se mueve cada archivo apartando el anterior para poder
        // revertir si un movimiento falla a mitad.
        Map<String,File[]> staged=new LinkedHashMap<>(); // destino -> [tmp, destino]
        long totalAll=0;int entries=0;
        try{
            try(ZipInputStream z=new ZipInputStream(new FileInputStream(zip))){
                ZipEntry e;while((e=z.getNextEntry())!=null){
                    String name=e.getName().replace('\\','/');
                    if(name.contains(".."))continue;
                    String[] parts=name.split("/",2);if(parts.length<2)continue;
                    if(!(parts[0].equals("saves")||parts[0].equals("states")||parts[0].equals("covers")||parts[0].equals("notes")||parts[0].equals("lua")))continue;
                    if(e.isDirectory()||parts[1].isEmpty())continue;
                    if(++entries>10000)throw new Exception("respaldo con demasiados archivos");
                    File base=new File(getFilesDir(),parts[0]).getCanonicalFile();
                    File dst=new File(base,parts[1]).getCanonicalFile();
                    if(!dst.getPath().startsWith(base.getPath()+File.separator))
                        throw new Exception("ruta no válida en el respaldo: "+name);
                    dst.getParentFile().mkdirs();
                    File tmp=new File(dst.getPath()+".restore-tmp");long total=0;
                    try(FileOutputStream o=new FileOutputStream(tmp)){
                        byte[] buf=new byte[65536];int n;
                        while((n=z.read(buf))>0){
                            total+=n;totalAll+=n;
                            if(total>64L*1024*1024)throw new Exception("archivo demasiado grande en el respaldo: "+name);
                            if(totalAll>1024L*1024*1024)throw new Exception("respaldo demasiado grande (más de 1 GB)");
                            o.write(buf,0,n);
                        }
                        o.getFD().sync();
                    }
                    staged.put(dst.getPath(),new File[]{tmp,dst});
                }
            }
            if(staged.isEmpty())throw new Exception("el respaldo no trae partidas/estados válidos");
            List<File[]> done=new ArrayList<>(); // [destino, respaldoAnterior o null]
            try{
                for(File[] pair:staged.values()){
                    File tmp=pair[0],dst=pair[1];
                    File bak=new File(dst.getPath()+".restore-bak");bak.delete();
                    boolean hadOld=dst.exists();
                    if(hadOld&&!dst.renameTo(bak))throw new Exception("no se pudo apartar "+dst.getName());
                    if(!tmp.renameTo(dst)){
                        if(hadOld)bak.renameTo(dst);
                        throw new Exception("no se pudo restaurar "+dst.getName());
                    }
                    done.add(new File[]{dst,hadOld?bak:null});
                }
            }catch(Exception ex){
                for(File[] d:done){d[0].delete();if(d[1]!=null)d[1].renameTo(d[0]);}
                throw ex;
            }
            for(File[] d:done)if(d[1]!=null)d[1].delete();
        }finally{
            for(File[] pair:staged.values())pair[0].delete();
        }
    }
    private void syncWebdav(boolean upload){
        String url=prefs.texto("webdavUrl","");if(url.isEmpty()){toast("Pon la URL WebDAV");return;}
        status.setText(upload?"Subiendo respaldo…":"Bajando respaldo…");
        new Thread(()->{try{
            String user=prefs.texto("webdavUser","");UrlSafety.requireSafeForCredentials(url,!user.isEmpty());
            HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();c.setConnectTimeout(20000);c.setReadTimeout(60000);
            if(!user.isEmpty())c.setRequestProperty("Authorization","Basic "+Base64.encodeToString((user+":"+SecretStore.webdavPass(prefs)).getBytes(StandardCharsets.UTF_8),Base64.NO_WRAP));
            if(upload){File zip=makeBackupZip();c.setRequestMethod("PUT");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/zip");try(OutputStream o=c.getOutputStream();InputStream in=new FileInputStream(zip)){copy(in,o);}}
            int code=c.getResponseCode();if(code<200||code>=300)throw new Exception("HTTP "+code);
            if(!upload){File tmp=new File(getCacheDir(),"webdav-bajada.zip");try(InputStream in=c.getInputStream();FileOutputStream o=new FileOutputStream(tmp)){copy(in,o);}saveLocalVersionOrThrow();restoreBackupZip(tmp);}
            runOnUiThread(()->status.setText(upload?"✅ Respaldo subido a WebDAV":"✅ Respaldo bajado y restaurado"));
        }catch(Exception e){runOnUiThread(()->status.setText("❌ WebDAV: "+e.getMessage()));}}).start();
    }
    private void shareBackup(){
        new Thread(()->{try{File zip=makeBackupZip();Uri uri=Uri.parse("content://"+getPackageName()+".fileprovider/"+zip.getName());
            Intent i=new Intent(Intent.ACTION_SEND);i.setType("application/zip");i.putExtra(Intent.EXTRA_STREAM,uri);i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            runOnUiThread(()->startActivity(Intent.createChooser(i,"Compartir respaldo Orange GBA")));
        }catch(Exception e){runOnUiThread(()->toast("No se pudo preparar respaldo"));}}).start();
    }

    private void openUrl(String url){try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}catch(Exception e){toast("No se pudo abrir el enlace");}}
    private File luaFile(){File dir=new File(getFilesDir(),"lua");dir.mkdirs();return new File(dir,(romFile==null?"global":romFile.getName())+".lua");}
    private void luaSection(){
        title("🌙 Scripts Lua",19);
        text("Lua real (LuaJ, Lua 5.2) en caja de arena: sin archivos ni internet. En el juego ☰ → Ejecutar script Lua controla botones. API: orange.press(\"A\"), orange.release(\"A\"), orange.tap(\"A\",10), orange.wait(60), orange.peek(0x123), orange.log(\"hola\"), print(...).");
        String def="-- Ejemplo: pulsa A, espera 1 segundo, registra RAM\norange.tap(\"A\", 10)\norange.wait(60)\nprint(\"RAM[0]=\", orange.peek(0))\n";
        EditText script=input("Script Lua de este juego",luaFile().exists()?readText(luaFile()):def,true);
        button("🌙 Guardar script Lua",v->toast(writeText(luaFile(),script.getText().toString())?"Script Lua guardado":"No se pudo guardar el script Lua"));
        button("▶ Probar script aquí (sin botones)",v->{writeText(luaFile(),script.getText().toString());status.setText("Ejecutando Lua…");new Thread(()->{String out=LuaRunner.run(script.getText().toString(),new LuaRunner.Host(){public void press(String b,boolean d){}public int peek(int o){return -1;}public void log(String l){}public boolean stopped(){return false;}});runOnUiThread(()->status.setText(out));}).start();});
    }
    private void ocrSection(){
        title("🔎 OCR / traducir pantalla",19);
        text("En el juego ☰ → OCR interno de pantalla: ML Kit lee la captura dentro de Orange GBA y te deja copiar el texto para el Traductor offline. El modelo se descarga una sola vez por Google Play Services (por eso el APK no crece ~30 MB) y después funciona offline. Si aún no está el modelo o no lee texto, se ofrece compartir a Google Lens u otra app OCR.");
        button("🔎 Abrir Google Lens (si está instalado)",v->{try{Intent i=getPackageManager().getLaunchIntentForPackage("com.google.ar.lens");if(i==null)throw new Exception();startActivity(i);}catch(Exception e){openUrl("https://lens.google.com/");}});
    }
    private void lookSection(){
        title("🎨 Skins y shaders",19);
        String[] skins={"GBA clásica (morada)","GBA SP (vertical)","Game Boy Micro (compacta)","Orange (naranja)","3D Orange cristal","3D Neón carbono","3D Retro crema"};
        int curTmp=3;try{curTmp=Integer.parseInt(prefs.texto("skin","3"));}catch(Exception ignored){} final int cur=Math.max(0,Math.min(skins.length-1,curTmp));
        button("🎮 Skin: "+skins[cur],v->new AlertDialog.Builder(this).setTitle("Skin de consola").setSingleChoiceItems(skins,cur,(d,w)->{
            prefs.set("skin",String.valueOf(w));
            if(w==0){prefs.set("orientacion",0);prefs.set("carcasaHorizontal",1);}
            else if(w==1){prefs.set("orientacion",1);}
            else if(w==2){prefs.set("orientacion",0);prefs.set("carcasaHorizontal",3);prefs.set("tamano",80);}
            else if(w>=4){prefs.set("orientacion",0);prefs.set("carcasaHorizontal",w+1);prefs.set("marco",8);}
            else {prefs.set("orientacion",0);prefs.set("carcasaHorizontal",0);}
            d.dismiss();build();toast("Skin aplicada al abrir el juego");
        }).show());
        button("📺 Shader/filtro: "+Prefs.FILTROS[prefs.filtroPantalla()],v->new AlertDialog.Builder(this).setTitle("Shader / filtro").setSingleChoiceItems(Prefs.FILTROS,prefs.filtroPantalla(),(d,w)->{prefs.set("filtroPantalla",w);prefs.set("filtro",w==1);d.dismiss();build();}).show());
        toggle("🔢 Escalado entero (píxeles exactos, bandas si sobra)","escaladoEntero",false);
        toggle("👆 Gestos: doble toque pausa, deslizar arriba guarda estado rápido","gestos",true);
        String[] pads={"Estándar","ShanWan Mini","Terios TX3","Xbox","PlayStation"};
        int pcTmp=0;try{pcTmp=Integer.parseInt(prefs.texto("padPerfil","0"));}catch(Exception ignored){} final int pc=Math.max(0,Math.min(4,pcTmp));
        button("🎮 Perfil de mando: "+pads[pc],v->new AlertDialog.Builder(this).setTitle("Perfil de mando").setSingleChoiceItems(pads,pc,(d,w)->{prefs.set("padPerfil",String.valueOf(w));applyPadProfile(w);d.dismiss();build();toast("Perfil aplicado; puedes remapear en el juego ☰");}).show());
        text("MP4: en el juego ☰ → Grabar MP4 corto. GIF sigue disponible.");
    }
    private void applyPadProfile(int w){
        // ShanWan/Terios en modo XInput reportan como Xbox; PlayStation intercambia A/B y X/Y.
        String[] actions={"A","B","L","R","SELECT","START","Arriba","Abajo","Izquierda","Derecha"};
        int[] xbox={96,97,102,103,109,108,19,20,21,22};
        int[] ps={97,96,102,103,109,108,19,20,21,22};
        int[] vals=w==4?ps:xbox;
        for(int i=0;i<actions.length;i++)prefs.set("pad:"+actions[i],vals[i]);
    }
    private void accessSection(){
        title("♿ Accesibilidad",19);
        toggle("🔘 Botones grandes","botonesGrandes",false);
        toggle("✋ Una mano (controles abajo, más juntos)","unaMano",false);
        toggle("◐ Alto contraste en botones","altoContraste",false);
        toggle("🔊 Descripciones para lector de pantalla en menús","lectorPantalla",true);
    }
    private void raSection(){
        title("🏆 RetroAchievements",19);
        text("Consulta perfil/recientes y, en el juego ☰ → RetroAchievements, lista logros del juego con progreso/puntos/hardcore y vigila memoria (IWRAM/EWRAM/SRAM en su mapa físico) para avisarte localmente cuando una condición se cumple. Aviso local no desbloquea en el servidor RA: eso exige integrar rcheevos oficial en el núcleo y reimplementarlo a mano va contra sus reglas; no te lo vendo como hecho.");
        toggle("🏆 Modo hardcore RetroAchievements (preferencia)","raHardcore",false);
        EditText user=input("Usuario RetroAchievements",prefs.texto("raUser",""),false);
        EditText key=input("Clave API RetroAchievements",prefs.texto("raKey",""),false);key.setInputType(0x81);
        button("🏆 Consultar perfil y logros recientes",v->{
            prefs.set("raUser",user.getText().toString().trim());prefs.set("raKey",key.getText().toString().trim());
            if(user.getText().toString().trim().isEmpty()||key.getText().toString().trim().isEmpty()){toast("Pon usuario y clave API");return;}
            status.setText("Consultando RetroAchievements…");
            new Thread(()->{try{
                String u=URLEncoder.encode(user.getText().toString().trim(),"UTF-8");
                String k=URLEncoder.encode(key.getText().toString().trim(),"UTF-8");
                URL url=new URL("https://retroachievements.org/API/API_GetUserRecentAchievements.php?z="+u+"&y="+k+"&u="+u+"&g=0&a=0");
                HttpURLConnection c=(HttpURLConnection)url.openConnection();c.setConnectTimeout(15000);c.setReadTimeout(20000);
                String body=new String(readAll(c.getInputStream()),StandardCharsets.UTF_8);
                runOnUiThread(()->status.setText("🏆 Perfil RA: "+body.substring(0,Math.min(600,body.length()))));
            }catch(Exception e){runOnUiThread(()->status.setText("❌ RetroAchievements: "+e.getMessage()));}}).start();
        });
    }
    private void limitsSection(){
        title("ℹ Límites honestos de esta ronda",19);
        text("• Printer GB y e-Reader GBA: sí, con drivers oficiales de mGBA (Multijugador → Printer/e-Reader). Link GBA 2-4 mismo teléfono y 3-4 teléfonos por WiFi/internet; GB/GBC máximo 2 por hardware.\n"
            +"• Lua: sí, LuaJ en caja de arena controla botones y lee RAM; no es el scripting interno de mGBA.\n"
            +"• Netplay sala: código sí; en internet requiere reenviar TCP 47620 + UDP 47622 o VPN/Tailscale; sin servidor central.\n"
            +"• RetroAchievements: perfil, progreso/puntos del juego y aviso local por memoria sí; desbloqueo en servidor no (exige rcheevos oficial).\n"
            +"• OCR interno ML Kit sí; modelo por Play Services una vez, luego offline; Lens queda de respaldo.\n"
            +"• Nube directa Dropbox/OneDrive sí con tu Client ID OAuth gratuito; Drive por carpeta (redirect Google), WebDAV y Sender también.\n"
            +"• Skins 3D: pseudo-3D con relieve/brillo/sombras en carcasa y relleno; no es modelo 3D real.");
    }

    @Override protected void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(res!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        if(req==REQ_GUIDE&&romFile!=null){
            new Thread(()->{try{String s=new String(readAll(getContentResolver().openInputStream(uri)),StandardCharsets.UTF_8);if(!writeText(noteFile(),s))throw new Exception("write");runOnUiThread(()->{toast("Guía importada offline");build();});}catch(Exception e){runOnUiThread(()->toast("No se pudo importar guía"));}}).start();
        } else if(req==REQ_PATCH&&romFile!=null){
            String name=queryName(uri);
            new Thread(()->{try{
                byte[] rom=readAll(new FileInputStream(romFile));byte[] patch=readAll(getContentResolver().openInputStream(uri));
                byte[] out=applyPatch(rom,patch,name);
                String outName=base(romFile)+" (parcheado)"+ext(romFile);File dst=new File(romDir,outName);int i=2;while(dst.exists())dst=new File(romDir,base(romFile)+" (parcheado "+(i++)+")"+ext(romFile));
                try(FileOutputStream o=new FileOutputStream(dst)){o.write(out);}
                File finalDst=dst;runOnUiThread(()->toast("ROM parcheada creada: "+finalDst.getName()));
            }catch(Exception e){runOnUiThread(()->toast("Parche no aplicado: "+e.getMessage()));}}).start();
        } else if(req==REQ_SYNC_FOLDER){
            try{getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);}catch(Exception ignored){}
            new AlertDialog.Builder(this).setTitle("Carpeta de sincronización").setItems(new String[]{"⬆ Subir respaldo a la carpeta","⬇ Bajar respaldo de la carpeta"},(d,w)->syncFolder(uri,w==0)).show();
        }
    }
    private void syncFolder(Uri tree,boolean upload){
        status.setText(upload?"Subiendo a carpeta…":"Bajando de carpeta…");
        new Thread(()->{try{
            android.provider.DocumentsContract.getTreeDocumentId(tree);
            Uri docUri=android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,android.provider.DocumentsContract.getTreeDocumentId(tree));
            if(upload){
                File zip=makeBackupZip();
                Uri created=null;
                // Buscar existente
                Uri children=android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree,android.provider.DocumentsContract.getTreeDocumentId(tree));
                try(android.database.Cursor cur=getContentResolver().query(children,new String[]{android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME},null,null,null)){
                    while(cur!=null&&cur.moveToNext())if("orange-gba-respaldo.zip".equals(cur.getString(1)))created=android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,cur.getString(0));
                }
                if(created==null)created=android.provider.DocumentsContract.createDocument(getContentResolver(),docUri,"application/zip","orange-gba-respaldo.zip");
                try(OutputStream o=getContentResolver().openOutputStream(created,"wt");InputStream in=new FileInputStream(zip)){copy(in,o);}
            }else{
                Uri found=null;Uri children=android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree,android.provider.DocumentsContract.getTreeDocumentId(tree));
                try(android.database.Cursor cur=getContentResolver().query(children,new String[]{android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME},null,null,null)){
                    while(cur!=null&&cur.moveToNext())if("orange-gba-respaldo.zip".equals(cur.getString(1)))found=android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,cur.getString(0));
                }
                if(found==null)throw new Exception("no hay orange-gba-respaldo.zip en la carpeta");
                File tmp=new File(getCacheDir(),"carpeta-bajada.zip");try(InputStream in=getContentResolver().openInputStream(found);FileOutputStream o=new FileOutputStream(tmp)){copy(in,o);}
                saveLocalVersionOrThrow();restoreBackupZip(tmp);
            }
            runOnUiThread(()->status.setText(upload?"✅ Respaldo subido a la carpeta":"✅ Respaldo bajado de la carpeta"));
        }catch(Exception e){runOnUiThread(()->status.setText("❌ Carpeta: "+e.getMessage()));}}).start();
    }
    private String queryName(Uri uri){try(android.database.Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())return c.getString(0);}catch(Exception ignored){}return "parche";}
    static byte[] readAll(InputStream in)throws Exception{ByteArrayOutputStream o=new ByteArrayOutputStream();byte[] buf=new byte[65536];int n;while((n=in.read(buf))>0)o.write(buf,0,n);in.close();return o.toByteArray();}
    static void copy(InputStream in,OutputStream out)throws Exception{byte[] buf=new byte[65536];int n;while((n=in.read(buf))>0)out.write(buf,0,n);}

    // ---------- Parches IPS / UPS / BPS (lógica probada en SafeLogic) ----------
    static byte[] applyPatch(byte[] rom,byte[] patch,String name)throws Exception{
        return SafeLogic.applyPatch(rom,patch,name);
    }
}
