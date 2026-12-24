package com.zakponeck.orangegba;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Contraseña WebDAV cifrada con AndroidKeyStore (AES-GCM); la llave nunca
 * sale del teléfono. Migra la contraseña en texto plano de versiones
 * anteriores y la borra de preferencias normales.
 */
final class SecretStore {
    private static final String ALIAS = "orange-gba-webdav";
    private static final String ENC_KEY = "webdavPassEnc";
    private static final String PLAIN_KEY = "webdavPass";

    private SecretStore() {}

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return kg.generateKey();
    }

    static void putWebdavPass(Prefs prefs, String pass) {
        try {
            if (pass == null || pass.isEmpty()) {
                prefs.set(ENC_KEY, "");
            } else {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.ENCRYPT_MODE, key());
                byte[] iv = c.getIV();
                byte[] ct = c.doFinal(pass.getBytes(StandardCharsets.UTF_8));
                byte[] all = new byte[iv.length + ct.length];
                System.arraycopy(iv, 0, all, 0, iv.length);
                System.arraycopy(ct, 0, all, iv.length, ct.length);
                prefs.set(ENC_KEY, Base64.encodeToString(all, Base64.NO_WRAP));
            }
        } catch (Exception e) {
            // Sin KeyStore no se guarda en claro: mejor pedirla otra vez.
            prefs.set(ENC_KEY, "");
        }
        prefs.borrar(PLAIN_KEY);
    }

    static String webdavPass(Prefs prefs) {
        String plain = prefs.texto(PLAIN_KEY, "");
        if (!plain.isEmpty()) { // migración desde versiones anteriores
            putWebdavPass(prefs, plain);
            return plain;
        }
        String enc = prefs.texto(ENC_KEY, "");
        if (enc.isEmpty()) return "";
        try {
            byte[] all = Base64.decode(enc, Base64.NO_WRAP);
            if (all.length <= 12) return "";
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
