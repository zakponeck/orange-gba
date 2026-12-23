package com.zakponeck.orangegba;

import android.content.Context;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Nube directa Dropbox/OneDrive con OAuth PKCE y la app gratuita que
 * registra el propio usuario (Client ID propio, sin contraseña de nube).
 * Tokens cifrados con AndroidKeyStore. Google Drive directo no se ofrece:
 * su redirect de app instalada es el Client ID invertido, que no se puede
 * declarar en el manifiesto antes de conocerlo; Drive sigue por carpeta.
 */
public final class CloudOAuth {
    public static final String DROPBOX = "dropbox";
    public static final String ONEDRIVE = "onedrive";
    private static final String FILE_NAME = "orange-gba-respaldo.zip";

    private CloudOAuth() {}

    public static String redirectUri(String provider) {
        return "orangegba://oauth/" + provider;
    }

    public static boolean connected(Context ctx, String provider) {
        return !new Prefs(ctx).texto(provider + "Refresh", "").isEmpty();
    }

    /** URL de autorización PKCE; guarda el verificador para el retorno. */
    public static String authorizeUrl(Context ctx, String provider, String clientId)
            throws Exception {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        String verifier = Base64.encodeToString(raw,
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        String challenge = Base64.encodeToString(
                md.digest(verifier.getBytes(StandardCharsets.US_ASCII)),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        Prefs prefs = new Prefs(ctx);
        prefs.set(provider + "ClientId", clientId.trim());
        prefs.set(provider + "Verifier", verifier);
        String redirect = URLEncoder.encode(redirectUri(provider), "UTF-8");
        if (DROPBOX.equals(provider)) {
            return "https://www.dropbox.com/oauth2/authorize?client_id="
                    + URLEncoder.encode(clientId.trim(), "UTF-8")
                    + "&response_type=code&redirect_uri=" + redirect
                    + "&code_challenge=" + challenge
                    + "&code_challenge_method=S256&token_access_type=offline"
                    + "&scope=" + URLEncoder.encode(
                            "files.content.write files.content.read", "UTF-8");
        }
        return "https://login.microsoftonline.com/common/oauth2/v2.0/authorize?client_id="
                + URLEncoder.encode(clientId.trim(), "UTF-8")
                + "&response_type=code&redirect_uri=" + redirect
                + "&scope=" + URLEncoder.encode("offline_access Files.ReadWrite", "UTF-8")
                + "&code_challenge=" + challenge
                + "&code_challenge_method=S256&prompt=select_account";
    }

    /** Intercambia el código del retorno orangegba://oauth/... por tokens. */
    public static String handleRedirect(Context ctx, Uri uri) throws Exception {
        String provider = uri.getLastPathSegment();
        if (!DROPBOX.equals(provider) && !ONEDRIVE.equals(provider))
            throw new Exception("proveedor desconocido");
        String error = uri.getQueryParameter("error_description");
        if (error == null) error = uri.getQueryParameter("error");
        if (error != null) throw new Exception(error);
        String code = uri.getQueryParameter("code");
        if (code == null || code.isEmpty()) throw new Exception("sin código OAuth");
        Prefs prefs = new Prefs(ctx);
        String clientId = prefs.texto(provider + "ClientId", "");
        String verifier = prefs.texto(provider + "Verifier", "");
        if (clientId.isEmpty() || verifier.isEmpty())
            throw new Exception("falta Client ID o verificador PKCE; empieza de nuevo");
        String body = "grant_type=authorization_code"
                + "&code=" + URLEncoder.encode(code, "UTF-8")
                + "&client_id=" + URLEncoder.encode(clientId, "UTF-8")
                + "&redirect_uri=" + URLEncoder.encode(redirectUri(provider), "UTF-8")
                + "&code_verifier=" + URLEncoder.encode(verifier, "UTF-8");
        String json = postForm(tokenUrl(provider), body);
        saveTokens(ctx, provider, json);
        prefs.set(provider + "Verifier", "");
        return provider;
    }

    private static String tokenUrl(String provider) {
        return DROPBOX.equals(provider)
                ? "https://api.dropboxapi.com/oauth2/token"
                : "https://login.microsoftonline.com/common/oauth2/v2.0/token";
    }

    private static void saveTokens(Context ctx, String provider, String json) throws Exception {
        String access = jsonString(json, "access_token");
        String refresh = jsonString(json, "refresh_token");
        if (access == null) throw new Exception("respuesta sin access_token: " + trim(json));
        Prefs prefs = new Prefs(ctx);
        prefs.set(provider + "Access", encrypt(access));
        if (refresh != null) prefs.set(provider + "Refresh", encrypt(refresh));
        long expiresIn = 3600;
        Matcher m = Pattern.compile("\"expires_in\"\\s*:\\s*(\\d+)").matcher(json);
        if (m.find()) expiresIn = Long.parseLong(m.group(1));
        prefs.set(provider + "AccessExp",
                String.valueOf(System.currentTimeMillis() + expiresIn * 1000));
    }

    private static String accessToken(Context ctx, String provider) throws Exception {
        Prefs prefs = new Prefs(ctx);
        long exp = 0;
        try { exp = Long.parseLong(prefs.texto(provider + "AccessExp", "0")); }
        catch (Exception ignored) {}
        String stored = prefs.texto(provider + "Access", "");
        if (!stored.isEmpty() && System.currentTimeMillis() < exp - 60_000)
            return decrypt(stored);
        String refreshStored = prefs.texto(provider + "Refresh", "");
        if (refreshStored.isEmpty())
            throw new Exception("conecta primero tu cuenta en Tercera ronda → Nube directa");
        String body = "grant_type=refresh_token"
                + "&refresh_token=" + URLEncoder.encode(decrypt(refreshStored), "UTF-8")
                + "&client_id=" + URLEncoder.encode(
                        prefs.texto(provider + "ClientId", ""), "UTF-8");
        String json = postForm(tokenUrl(provider), body);
        saveTokens(ctx, provider, json);
        return decrypt(prefs.texto(provider + "Access", ""));
    }

    public static void disconnect(Context ctx, String provider) {
        Prefs prefs = new Prefs(ctx);
        prefs.set(provider + "Access", "");
        prefs.set(provider + "Refresh", "");
        prefs.set(provider + "AccessExp", "0");
        prefs.set(provider + "Verifier", "");
    }

    public static void upload(Context ctx, String provider) throws Exception {
        File zip = CloudSync.makeBackupZip(ctx);
        String token = accessToken(ctx, provider);
        if (DROPBOX.equals(provider)) uploadDropbox(zip, token);
        else uploadOneDrive(zip, token);
    }

    public static File download(Context ctx, String provider) throws Exception {
        String token = accessToken(ctx, provider);
        File out = new File(ctx.getCacheDir(), provider + "-bajada.zip");
        if (DROPBOX.equals(provider)) {
            HttpURLConnection c = open("https://content.dropboxapi.com/2/files/download");
            c.setRequestMethod("POST");
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Dropbox-API-Arg", "{\"path\":\"/" + FILE_NAME + "\"}");
            readToFile(c, out);
        } else {
            HttpURLConnection c = open(
                    "https://graph.microsoft.com/v1.0/me/drive/root:/" + FILE_NAME + ":/content");
            c.setRequestProperty("Authorization", "Bearer " + token);
            readToFile(c, out);
        }
        return out;
    }

    private static void uploadDropbox(File zip, String token) throws Exception {
        HttpURLConnection c = open("https://content.dropboxapi.com/2/files/upload");
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("Dropbox-API-Arg",
                "{\"path\":\"/" + FILE_NAME + "\",\"mode\":\"overwrite\","
                        + "\"autorename\":false,\"mute\":true}");
        c.setRequestProperty("Content-Type", "application/octet-stream");
        c.setFixedLengthStreamingMode(zip.length());
        try (OutputStream o = c.getOutputStream(); InputStream in = new FileInputStream(zip)) {
            CloudSync.copy(in, o);
        }
        check(c);
    }

    private static void uploadOneDrive(File zip, String token) throws Exception {
        // Sesión de subida por fragmentos (múltiplo de 320 KiB), sirve
        // también si el respaldo pasa de 4 MB.
        HttpURLConnection session = open("https://graph.microsoft.com/v1.0/me/drive/root:/"
                + FILE_NAME + ":/createUploadSession");
        session.setRequestMethod("POST");
        session.setDoOutput(true);
        session.setRequestProperty("Authorization", "Bearer " + token);
        session.setRequestProperty("Content-Type", "application/json");
        byte[] payload = ("{\"item\":{\"@microsoft.graph.conflictBehavior\":\"replace\","
                + "\"name\":\"" + FILE_NAME + "\"}}").getBytes(StandardCharsets.UTF_8);
        try (OutputStream o = session.getOutputStream()) { o.write(payload); }
        String json = readBody(session);
        String uploadUrl = jsonString(json, "uploadUrl");
        if (uploadUrl == null) throw new Exception("OneDrive sin uploadUrl: " + trim(json));
        long total = zip.length();
        int chunk = 320 * 1024 * 4;
        try (InputStream in = new FileInputStream(zip)) {
            long sent = 0;
            byte[] buf = new byte[chunk];
            while (sent < total) {
                int want = (int) Math.min(chunk, total - sent);
                int read = 0;
                while (read < want) {
                    int n = in.read(buf, read, want - read);
                    if (n < 0) break;
                    read += n;
                }
                HttpURLConnection c = open(uploadUrl);
                c.setRequestMethod("PUT");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Length", String.valueOf(read));
                c.setRequestProperty("Content-Range",
                        "bytes " + sent + "-" + (sent + read - 1) + "/" + total);
                c.setFixedLengthStreamingMode(read);
                try (OutputStream o = c.getOutputStream()) { o.write(buf, 0, read); }
                int code = c.getResponseCode();
                if (code != 200 && code != 201 && code != 202)
                    throw new Exception("OneDrive HTTP " + code + ": " + trim(readError(c)));
                sent += read;
            }
        }
    }

    // ---------- HTTP / JSON mínimo ----------
    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(120000);
        return c;
    }

    private static String postForm(String url, String body) throws Exception {
        HttpURLConnection c = open(url);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream o = c.getOutputStream()) {
            o.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return readBody(c);
    }

    private static String readBody(HttpURLConnection c) throws Exception {
        int code = c.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
        String body = in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
        if (code < 200 || code >= 300)
            throw new Exception("HTTP " + code + ": " + trim(body));
        return body;
    }

    private static void check(HttpURLConnection c) throws Exception { readBody(c); }

    private static String readError(HttpURLConnection c) {
        try {
            InputStream in = c.getErrorStream();
            return in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    private static void readToFile(HttpURLConnection c, File out) throws Exception {
        int code = c.getResponseCode();
        if (code < 200 || code >= 300)
            throw new Exception("HTTP " + code + ": " + trim(readError(c)));
        try (InputStream in = c.getInputStream(); OutputStream o = new FileOutputStream(out)) {
            CloudSync.copy(in, o);
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static String jsonString(String json, String field) {
        Matcher m = Pattern.compile("\"" + field + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return m.find() ? m.group(1).replace("\\/", "/") : null;
    }

    private static String trim(String s) {
        if (s == null) return "";
        return s.length() > 300 ? s.substring(0, 300) : s;
    }

    // ---------- Cifrado de tokens con AndroidKeyStore ----------
    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias("orange-cloud")) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry("orange-cloud", null)).getSecretKey();
        }
        KeyGenerator gen = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder("orange-cloud",
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return gen.generateKey();
    }

    private static String encrypt(String plain) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = cipher.getIV();
        byte[] data = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] joined = new byte[iv.length + data.length];
        System.arraycopy(iv, 0, joined, 0, iv.length);
        System.arraycopy(data, 0, joined, iv.length, data.length);
        return Base64.encodeToString(joined, Base64.NO_WRAP);
    }

    private static String decrypt(String stored) throws Exception {
        byte[] joined = Base64.decode(stored, Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(),
                new GCMParameterSpec(128, joined, 0, 12));
        return new String(cipher.doFinal(joined, 12, joined.length - 12),
                StandardCharsets.UTF_8);
    }
}
