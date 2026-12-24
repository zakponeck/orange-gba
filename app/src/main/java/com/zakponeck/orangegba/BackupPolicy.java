package com.zakponeck.orangegba;

import java.net.URI;
import java.net.URISyntaxException;

/** Pure policies shared by backup creation and its JVM tests. */
final class BackupPolicy {
    private static final String[] DIRECTORIES = {"saves", "states", "covers", "notes", "lua"};

    private BackupPolicy() {}

    static String[] directories() {
        return DIRECTORIES.clone();
    }

    static void requireHttps(String value) throws Exception {
        if (value == null || value.trim().isEmpty())
            throw new Exception("URL WebDAV inválida");
        final URI uri;
        try {
            uri = new URI(value.trim());
        } catch (URISyntaxException e) {
            throw new Exception("URL WebDAV inválida");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null || uri.getHost().isEmpty()
                || uri.getUserInfo() != null) {
            throw new Exception("WebDAV requiere una URL HTTPS (https://) sin usuario ni contraseña en la URL");
        }
    }
}
