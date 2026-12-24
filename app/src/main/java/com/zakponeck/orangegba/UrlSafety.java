package com.zakponeck.orangegba;

import java.net.URL;
import java.util.Locale;

/** Seguridad de URL sin Android: credenciales solo por HTTPS o red local. */
final class UrlSafety {
    private UrlSafety() {}

    static boolean isLocalHost(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.equals("localhost") || h.endsWith(".local") || h.equals("::1")) return true;
        String[] p = h.split("\\.");
        if (p.length != 4) return false;
        int[] o = new int[4];
        for (int i = 0; i < 4; i++) {
            try { o[i] = Integer.parseInt(p[i]); } catch (Exception e) { return false; }
            if (o[i] < 0 || o[i] > 255 || !p[i].equals(String.valueOf(o[i]))) return false;
        }
        return o[0] == 10 || o[0] == 127
                || (o[0] == 192 && o[1] == 168)
                || (o[0] == 172 && o[1] >= 16 && o[1] <= 31)
                || (o[0] == 169 && o[1] == 254);
    }

    /** Lanza si se mandarían credenciales por http fuera de la red local. */
    static void requireSafeForCredentials(String url, boolean hasCredentials) throws Exception {
        URL u;
        try { u = new URL(url); } catch (Exception e) { throw new Exception("URL no válida"); }
        String scheme = u.getProtocol().toLowerCase(Locale.ROOT);
        if (scheme.equals("https")) return;
        if (!scheme.equals("http")) throw new Exception("La URL debe empezar con https://");
        if (hasCredentials && !isLocalHost(u.getHost()))
            throw new Exception("Bloqueado: usuario/contraseña por http:// fuera de tu red local. "
                    + "Usa https:// (o http solo con tu servidor en casa: 192.168.x.x, 10.x.x.x, localhost).");
    }
}
