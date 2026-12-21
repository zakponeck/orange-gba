package com.zakponeck.orangegba;

import android.graphics.Bitmap;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Codificador GIF89a mínimo (paleta RGB332) para grabaciones cortas. Código propio. */
final class GifEncoder {
    static void encode(List<Bitmap> frames, int delayMs, OutputStream out) throws IOException {
        int w = frames.get(0).getWidth(), h = frames.get(0).getHeight();
        out.write("GIF89a".getBytes("US-ASCII"));
        writeShort(out, w); writeShort(out, h);
        out.write(0xF7); out.write(0); out.write(0);
        for (int i = 0; i < 256; i++) {
            out.write(((i >> 5) & 7) * 255 / 7);
            out.write(((i >> 2) & 7) * 255 / 7);
            out.write((i & 3) * 255 / 3);
        }
        // NETSCAPE loop
        out.write(0x21); out.write(0xFF); out.write(11);
        out.write("NETSCAPE2.0".getBytes("US-ASCII"));
        out.write(3); out.write(1); writeShort(out, 0); out.write(0);
        int[] pixels = new int[w * h];
        byte[] indexed = new byte[w * h];
        for (Bitmap frame : frames) {
            Bitmap f = frame.getWidth() == w && frame.getHeight() == h ? frame
                    : Bitmap.createScaledBitmap(frame, w, h, false);
            f.getPixels(pixels, 0, w, 0, 0, w, h);
            for (int i = 0; i < pixels.length; i++) {
                int c = pixels[i];
                indexed[i] = (byte) ((((c >> 16) & 0xFF) >> 5) << 5
                        | (((c >> 8) & 0xFF) >> 5) << 2 | ((c & 0xFF) >> 6));
            }
            out.write(0x21); out.write(0xF9); out.write(4); out.write(0);
            writeShort(out, Math.max(2, delayMs / 10)); out.write(0); out.write(0);
            out.write(0x2C); writeShort(out, 0); writeShort(out, 0);
            writeShort(out, w); writeShort(out, h); out.write(0);
            out.write(8);
            writeLzw(out, indexed);
            out.write(0);
        }
        out.write(0x3B);
        out.flush();
    }

    private static void writeShort(OutputStream out, int v) throws IOException {
        out.write(v & 0xFF); out.write((v >> 8) & 0xFF);
    }

    private static void writeLzw(OutputStream out, byte[] data) throws IOException {
        ByteArrayOutputStream block = new ByteArrayOutputStream();
        int clear = 256, eoi = 257, next = 258, codeSize = 9;
        Map<Integer, Integer> dict = new HashMap<>();
        BitWriter bw = new BitWriter(block);
        bw.write(clear, codeSize);
        int prefix = data[0] & 0xFF;
        for (int i = 1; i < data.length; i++) {
            int k = data[i] & 0xFF;
            int key = (prefix << 8) | k;
            Integer code = dict.get(key);
            if (code != null) { prefix = code; continue; }
            bw.write(prefix, codeSize);
            if (next < 4096) {
                dict.put(key, next++);
                if (next > (1 << codeSize) && codeSize < 12) codeSize++;
            } else {
                bw.write(clear, codeSize);
                dict.clear(); next = 258; codeSize = 9;
            }
            prefix = k;
        }
        bw.write(prefix, codeSize);
        bw.write(eoi, codeSize);
        bw.finish();
        byte[] bytes = block.toByteArray();
        for (int i = 0; i < bytes.length; i += 255) {
            int len = Math.min(255, bytes.length - i);
            out.write(len); out.write(bytes, i, len);
        }
    }

    private static final class BitWriter {
        private final ByteArrayOutputStream out;
        private int buffer = 0, bits = 0;
        BitWriter(ByteArrayOutputStream out) { this.out = out; }
        void write(int code, int size) {
            buffer |= code << bits; bits += size;
            while (bits >= 8) { out.write(buffer & 0xFF); buffer >>= 8; bits -= 8; }
        }
        void finish() { if (bits > 0) out.write(buffer & 0xFF); }
    }
}
