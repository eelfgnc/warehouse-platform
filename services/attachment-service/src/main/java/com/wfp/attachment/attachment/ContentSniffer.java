package com.wfp.attachment.attachment;

import java.util.Arrays;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Decides the content type from the leading bytes (UC-ATTACHMENT-001 BR-1, BR-3). It recognises the signature only;
 * it does not parse or verify the rest of the file, so a download must send the stored type with {@code nosniff}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ContentSniffer {

    /** Bytes needed to recognise every allowed type. */
    static final int HEAD_LENGTH = 12;

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] PDF = {'%', 'P', 'D', 'F', '-'};
    private static final byte[] RIFF = {'R', 'I', 'F', 'F'};
    private static final byte[] WEBP = {'W', 'E', 'B', 'P'};

    static Optional<String> detect(byte[] head) {
        if (matches(head, 0, JPEG)) {
            return Optional.of("image/jpeg");
        }
        if (matches(head, 0, PNG)) {
            return Optional.of("image/png");
        }
        if (matches(head, 0, PDF)) {
            return Optional.of("application/pdf");
        }
        // RIFF <4 bytes length> WEBP
        if (matches(head, 0, RIFF) && matches(head, 8, WEBP)) {
            return Optional.of("image/webp");
        }
        return Optional.empty();
    }

    private static boolean matches(byte[] head, int offset, byte[] signature) {
        return head.length >= offset + signature.length
                && Arrays.equals(head, offset, offset + signature.length, signature, 0, signature.length);
    }
}
