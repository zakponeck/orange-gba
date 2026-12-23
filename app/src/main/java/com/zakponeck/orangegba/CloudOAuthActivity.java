package com.zakponeck.orangegba;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

/** Retorno OAuth orangegba://oauth/dropbox|onedrive tras autorizar en el navegador. */
public class CloudOAuthActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Uri uri = getIntent() == null ? null : getIntent().getData();
        if (uri == null) { finish(); return; }
        Toast.makeText(this, "☁ Conectando nube…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String message;
            try {
                String provider = CloudOAuth.handleRedirect(this, uri);
                message = "☁ " + (CloudOAuth.DROPBOX.equals(provider) ? "Dropbox" : "OneDrive")
                        + " conectado. Sube/baja el respaldo en Tercera ronda → Nube directa.";
            } catch (Exception e) {
                message = "☁ No se conectó: " + e.getMessage();
            }
            String m = message;
            runOnUiThread(() -> {
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                finish();
            });
        }).start();
    }
}
