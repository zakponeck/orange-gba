package com.zakponeck.orangegba;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Lee solo el directorio central del ZIP (nombres, tamaños y CRC) sin
 * descomprimir ningún juego: agregar/escanear ZIPs es instantáneo y no
 * gasta almacenamiento, igual que los emuladores que leen el ZIP en sitio.
 */
final class ZipIndex {
    static final class Entry {
        final String name;
        final long size;
        final long crc;
        final int method;

        Entry(String name, long size, long crc, int method) {
            this.name = name;
            this.size = size;
            this.crc = crc;
            this.method = method;
        }
    }

    private ZipIndex() {}

    static List<Entry> read(FileChannel channel) throws IOException {
        long length = channel.size();
        if (length < 22) throw new IOException("ZIP demasiado pequeño");
        int tailLen = (int) Math.min(length, 65557);
        ByteBuffer tail = readAt(channel, length - tailLen, tailLen);
        int eocd = -1;
        for (int i = tailLen - 22; i >= 0; i--) {
            if (u32(tail, i) == 0x06054b50L) {
                int comment = u16(tail, i + 20);
                if (i + 22 + comment == tailLen) { eocd = i; break; }
            }
        }
        if (eocd < 0) throw new IOException("ZIP sin directorio central");
        int count = u16(tail, eocd + 10);
        long centralSize = u32(tail, eocd + 12);
        long centralOffset = u32(tail, eocd + 16);
        if (count == 0xFFFF || centralSize == 0xFFFFFFFFL
                || centralOffset == 0xFFFFFFFFL
                || centralOffset + centralSize > length) {
            throw new IOException("ZIP64 no soportado en índice rápido");
        }
        ByteBuffer central = readAt(channel, centralOffset, (int) centralSize);
        List<Entry> entries = new ArrayList<>();
        int pos = 0;
        for (int i = 0; i < count; i++) {
            if (pos + 46 > central.capacity() || u32(central, pos) != 0x02014b50L)
                throw new IOException("Directorio central ZIP dañado");
            int flags = u16(central, pos + 8);
            int method = u16(central, pos + 10);
            long crc = u32(central, pos + 16);
            long size = u32(central, pos + 24);
            int nameLen = u16(central, pos + 28);
            int extraLen = u16(central, pos + 30);
            int commentLen = u16(central, pos + 32);
            if (pos + 46 + nameLen > central.capacity())
                throw new IOException("Nombre ZIP dañado");
            byte[] nameBytes = new byte[nameLen];
            central.position(pos + 46);
            central.get(nameBytes);
            Charset charset = (flags & 0x800) != 0
                    ? StandardCharsets.UTF_8 : Charset.forName("Cp437");
            entries.add(new Entry(new String(nameBytes, charset), size, crc, method));
            pos += 46 + nameLen + extraLen + commentLen;
        }
        return entries;
    }

    private static ByteBuffer readAt(FileChannel channel, long pos, int len)
            throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN);
        long at = pos;
        while (buf.hasRemaining()) {
            int n = channel.read(buf, at);
            if (n < 0) throw new IOException("ZIP truncado");
            at += n;
        }
        buf.flip();
        return buf;
    }

    private static int u16(ByteBuffer b, int pos) {
        return b.getShort(pos) & 0xFFFF;
    }

    private static long u32(ByteBuffer b, int pos) {
        return b.getInt(pos) & 0xFFFFFFFFL;
    }
}
