package com.wfp.attachment.attachment;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Sanitises a user-supplied file name (UC-ATTACHMENT-001 step 3). The result is for display and
 * {@code Content-Disposition} only, never part of a storage key.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class FileNames {

    static final int MAX_LENGTH = 255;

    /**
     * Keeps the last path segment and removes control characters, invisible format characters (among them the
     * right-to-left overrides that disguise an extension), line separators and unpaired surrogates, then strips
     * surrounding blanks. May return an empty string; never truncates (TL-14).
     */
    static String sanitise(String original) {
        if (original == null) {
            return "";
        }
        String segment = original.substring(Math.max(original.lastIndexOf('/'), original.lastIndexOf('\\')) + 1);
        StringBuilder clean = new StringBuilder(segment.length());
        segment.codePoints().filter(FileNames::isAllowed).forEach(clean::appendCodePoint);
        String name = clean.toString().strip();
        return name.equals(".") || name.equals("..") ? "" : name;
    }

    /** Length in characters as the database counts them (code points). */
    static boolean hasValidLength(String name) {
        int length = name.codePointCount(0, name.length());
        return length >= 1 && length <= MAX_LENGTH;
    }

    private static boolean isAllowed(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                 Character.SURROGATE -> false;
            default -> true;
        };
    }
}
