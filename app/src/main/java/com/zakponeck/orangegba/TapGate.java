package com.zakponeck.orangegba;

import java.util.HashMap;
import java.util.Map;

/**
 * Guarda anti doble-toque (v1.42): un doble toque rápido no debe abrir
 * dos veces el mismo menú, el mismo selector de archivos ni dos
 * instancias del emulador. Lógica pura, sin Android, para probarla en
 * JVM. Cada clave es independiente: abrir un diálogo hijo desde otro
 * (clave distinta) nunca queda bloqueado por el padre.
 */
final class TapGate {
    private final Map<String, Long> lastByKey = new HashMap<>();

    /**
     * true si esta acción puede pasar ahora; false si la misma clave ya
     * pasó hace menos de windowMs. El reloj es monótono del llamador
     * (SystemClock.elapsedRealtime en la app, valores fijos en pruebas).
     */
    synchronized boolean tryAcquire(String key, long nowMs, long windowMs) {
        if (key == null || windowMs <= 0) return true;
        Long last = lastByKey.get(key);
        if (last != null && nowMs - last >= 0 && nowMs - last < windowMs)
            return false;
        lastByKey.put(key, nowMs);
        return true;
    }

    /** Olvida una clave (p. ej. al volver a la biblioteca tras jugar). */
    synchronized void reset(String key) {
        if (key != null) lastByKey.remove(key);
    }
}
