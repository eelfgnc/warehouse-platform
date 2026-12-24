package com.wfp.attachment.attachment;

import com.wfp.attachment.common.error.ApiException;
import com.wfp.attachment.common.error.FieldViolation;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.web.multipart.MultipartFile;

/**
 * A received file that passed every check of UC-ATTACHMENT-001 (size, sniffed type, file name). The file is read
 * as a stream from where the container keeps it (on disk), never as one byte array.
 */
record UploadFile(MultipartFile source, String fileName, String contentType, long sizeBytes, String checksumSha256) {

    static final long MAX_SIZE_BYTES = 10_485_760;

    static UploadFile check(MultipartFile file) {
        if (file == null) {
            throw invalid("REQUIRED", "is required");
        }
        long size = file.getSize();
        if (size == 0) {
            throw invalid("EMPTY", "must not be empty");
        }
        if (size > MAX_SIZE_BYTES) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE",
                    "The file exceeds the maximum size of " + MAX_SIZE_BYTES + " bytes.");
        }
        MessageDigest digest = sha256();
        byte[] head;
        try (InputStream in = new DigestInputStream(file.getInputStream(), digest)) {
            head = in.readNBytes(ContentSniffer.HEAD_LENGTH);
            in.transferTo(java.io.OutputStream.nullOutputStream());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String detected = ContentSniffer.detect(head)
                .filter(type -> declaredIs(file.getContentType(), type))
                .orElseThrow(() -> new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                        "Only JPEG, PNG, WebP and PDF files whose content matches the declared type are accepted."));
        String name = FileNames.sanitise(file.getOriginalFilename());
        if (!FileNames.hasValidLength(name)) {
            throw invalid("SIZE", "file name must have 1 to " + FileNames.MAX_LENGTH + " characters");
        }
        return new UploadFile(file, name, detected, size, HexFormat.of().formatHex(digest.digest()));
    }

    private static boolean declaredIs(String declared, String detected) {
        if (declared == null) {
            return false;
        }
        try {
            return MediaType.parseMediaType(declared).equalsTypeAndSubtype(MediaType.parseMediaType(detected));
        } catch (InvalidMediaTypeException e) {
            return false;
        }
    }

    private static ApiException invalid(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                List.of(new FieldViolation("file", code, message)));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
