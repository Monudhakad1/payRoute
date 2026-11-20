package com.payroute.common;

import java.security.SecureRandom;

/** Opaque, unguessable public identifiers. SecureRandom is used only for ids and keys. */
public final class PublicIds {

    private static final char[] ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    private PublicIds() {
    }

    public static String newId(String prefix) {
        var sb = new StringBuilder(prefix.length() + 1 + 24).append(prefix).append('_');
        for (int i = 0; i < 24; i++) {
            sb.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
        }
        return sb.toString();
    }
}
