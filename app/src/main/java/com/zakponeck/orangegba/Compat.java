package com.zakponeck.orangegba;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.View;

/**
 * Puentes de compatibilidad para celulares viejos y nuevos.
 * Orange GBA admite Android 7.0 (API 24) en adelante; las APIs más nuevas
 * se usan solo tras comprobar la versión, con alternativa equivalente.
 */
final class Compat {
    private Compat() {}

    /** Rellena una vista respetando barras del sistema, gestos y notch. */
    static void applyInsets(View view, int left, int top, int right, int bottom) {
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                // Teclado abierto: la búsqueda/última fila no queda tapada.
                android.graphics.Insets ime = insets.getInsets(
                        android.view.WindowInsets.Type.ime());
                l = bars.left; t = bars.top; r = bars.right;
                b = Math.max(bars.bottom, ime.bottom);
            } else {
                // Android 7-10: campos clásicos, sin WindowInsets.Type (API 30).
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                b = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(left + l, top + t, right + r, bottom + b);
            return insets;
        });
        view.requestApplyInsets();
    }

    /** Día local (días desde 1970). java.time.LocalDate es API 26 y la app admite Android 7 (API 24). */
    static long epochDay() {
        long ahora = System.currentTimeMillis();
        return SafeLogic.epochDay(ahora, java.util.TimeZone.getDefault().getOffset(ahora));
    }

    /** String.join es API 26; esto funciona también en Android 7. */
    static String join(String separator, Iterable<?> values) {
        StringBuilder out = new StringBuilder();
        for (Object value : values) {
            if (out.length() > 0) out.append(separator);
            out.append(value);
        }
        return out.toString();
    }

    /** VibrationEffect es API 26; en Android 7 se usa la vibración clásica. */
    static void vibrate(Vibrator vibrator, long millis, int amplitude) {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                int amp = Math.max(1, Math.min(255, amplitude));
                vibrator.vibrate(VibrationEffect.createOneShot(millis, amp));
            } else {
                vibrator.vibrate(millis);
            }
        } catch (Exception ignored) {}
    }

    /**
     * Audio estéreo PCM16. USAGE_GAME y el modo de baja latencia son API 26;
     * en Android 7 se usa USAGE_MEDIA, que suena igual por altavoz,
     * auriculares y Bluetooth.
     */
    static AudioTrack audioTrack(int sampleRate, int bufferBytes, boolean lowLatency) {
        int usage = Build.VERSION.SDK_INT >= 26
                ? AudioAttributes.USAGE_GAME : AudioAttributes.USAGE_MEDIA;
        AudioTrack.Builder builder = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build())
                .setBufferSizeInBytes(Math.max(4096, bufferBytes))
                .setTransferMode(AudioTrack.MODE_STREAM);
        if (Build.VERSION.SDK_INT >= 26) {
            builder.setPerformanceMode(lowLatency
                    ? AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
                    : AudioTrack.PERFORMANCE_MODE_NONE);
        }
        AudioTrack track = builder.build();
        if (track.getState() != AudioTrack.STATE_INITIALIZED) {
            // Algunos celulares baratos rechazan el modo/búfer pedido:
            // reintentar a la misma frecuencia (para no deformar el tono)
            // con USAGE_MEDIA y el búfer mínimo del sistema.
            try { track.release(); } catch (Exception ignored) {}
            int rate = sampleRate;
            int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build())
                    .setBufferSizeInBytes(Math.max(4096, min))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
        }
        return track;
    }
}
