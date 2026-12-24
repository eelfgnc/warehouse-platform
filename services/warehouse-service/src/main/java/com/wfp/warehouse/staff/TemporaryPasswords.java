package com.wfp.warehouse.staff;

import java.security.SecureRandom;
import org.springframework.stereotype.Component;

/** Strong random one-time passwords (ADR-0017 B3a), without characters that are easily mistaken for others. */
@Component
class TemporaryPasswords {

    private static final String[] CLASSES = {"ABCDEFGHJKLMNPQRSTUVWXYZ", "abcdefghijkmnpqrstuvwxyz", "23456789",
            "!#%+-=?@"};
    private static final String ALL = String.join("", CLASSES);
    static final int LENGTH = 20;

    private final SecureRandom random = new SecureRandom();

    /** At least one character of every class, in a random order. */
    String next() {
        char[] password = new char[LENGTH];
        for (int i = 0; i < LENGTH; i++) {
            password[i] = pick(i < CLASSES.length ? CLASSES[i] : ALL);
        }
        for (int i = LENGTH - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            char swapped = password[i];
            password[i] = password[j];
            password[j] = swapped;
        }
        return new String(password);
    }

    private char pick(String characters) {
        return characters.charAt(random.nextInt(characters.length()));
    }
}
