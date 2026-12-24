package com.wfp.attachment.attachment;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** UC-ATTACHMENT-001 BR-1, BR-3: the type is decided from the leading bytes. */
class ContentSnifferTest {

    @Test
    void recognisesTheFourAllowedTypes() {
        assertThat(ContentSniffer.detect(TestFiles.jpeg(12))).contains("image/jpeg");
        assertThat(ContentSniffer.detect(TestFiles.png(12))).contains("image/png");
        assertThat(ContentSniffer.detect(TestFiles.webp(20))).contains("image/webp");
        assertThat(ContentSniffer.detect(TestFiles.pdf(12))).contains("application/pdf");
    }

    @Test
    void rejectsEverythingElse() {
        for (String content : new String[] {"", "GIF89a......", "RIFF....WAVE", "RIFF", " %PDF-1.7",
                "<svg xmlns='x'/>", "<!DOCTYPE html>", "PK\u0003\u0004"}) {
            assertThat(ContentSniffer.detect(content.getBytes(StandardCharsets.ISO_8859_1))).as(content).isEmpty();
        }
        assertThat(ContentSniffer.detect(TestFiles.exe(12))).isEmpty();
        assertThat(ContentSniffer.detect(new byte[] {(byte) 0xFF, (byte) 0xD8})).isEmpty();
    }
}
