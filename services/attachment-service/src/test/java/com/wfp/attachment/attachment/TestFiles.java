package com.wfp.attachment.attachment;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** File contents for the tests: a real signature followed by filler bytes. */
final class TestFiles {

    private TestFiles() {
    }

    static byte[] jpeg(int size) {
        return pad(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}, size);
    }

    static byte[] png(int size) {
        return pad(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}, size);
    }

    static byte[] pdf(int size) {
        return pad("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII), size);
    }

    static byte[] webp(int size) {
        return pad("RIFF\u0010\u0000\u0000\u0000WEBPVP8 ".getBytes(StandardCharsets.US_ASCII), size);
    }

    static byte[] exe(int size) {
        return pad(new byte[] {'M', 'Z', (byte) 0x90, 0}, size);
    }

    private static byte[] pad(byte[] head, int size) {
        byte[] bytes = Arrays.copyOf(head, Math.max(size, head.length));
        for (int i = head.length; i < bytes.length; i++) {
            bytes[i] = (byte) (i % 251);
        }
        return bytes;
    }
}
