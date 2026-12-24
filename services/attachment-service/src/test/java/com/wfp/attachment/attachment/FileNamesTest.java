package com.wfp.attachment.attachment;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** UC-ATTACHMENT-001 step 3, E9 and TL-14. */
class FileNamesTest {

    @Test
    void keepsOnlyTheLastPathSegment() {
        assertThat(FileNames.sanitise("../../etc/passwd")).isEqualTo("passwd");
        assertThat(FileNames.sanitise("C:\\temp\\photo.jpg")).isEqualTo("photo.jpg");
        assertThat(FileNames.sanitise("a/b\\c.pdf")).isEqualTo("c.pdf");
    }

    @Test
    void removesControlCharactersAndDirectionOverrides() {
        assertThat(FileNames.sanitise("pho\r\nto\u0000\t.jpg")).isEqualTo("photo.jpg");
        assertThat(FileNames.sanitise("invoice\u202Efdp.exe")).isEqualTo("invoicefdp.exe");
        assertThat(FileNames.sanitise("\u2066a\u2069\u200Fb\u200B\u2028\uFEFF.png")).isEqualTo("ab.png");
        assertThat(FileNames.sanitise("x\uD800y.png")).isEqualTo("xy.png");
    }

    @Test
    void keepsOrdinaryUnicodeAndStripsSurroundingBlanks() {
        assertThat(FileNames.sanitise("  hasar fotoğrafı 📦.jpg ")).isEqualTo("hasar fotoğrafı 📦.jpg");
    }

    @Test
    void namesThatAreNothingBecomeEmpty() {
        for (String name : new String[] {null, "", "   ", ".", "..", "folder/", "\u202E"}) {
            assertThat(FileNames.sanitise(name)).as(String.valueOf(name)).isEmpty();
        }
    }

    @Test
    void lengthIsCountedInCharactersNotUtf16Units() {
        assertThat(FileNames.hasValidLength("")).isFalse();
        assertThat(FileNames.hasValidLength("a".repeat(255))).isTrue();
        assertThat(FileNames.hasValidLength("📦".repeat(255))).isTrue();
        assertThat(FileNames.hasValidLength("a".repeat(256))).isFalse();
    }
}
