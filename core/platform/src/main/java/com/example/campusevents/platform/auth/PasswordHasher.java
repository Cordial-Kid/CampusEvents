package com.example.campusevents.platform.auth;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Salted, iterated password hashing. SHA1-based PBKDF2 also supports the app's Android 24 floor. */
public final class PasswordHasher {
    private static final int ITERATIONS = 600000;
    private static final SecureRandom RANDOM = new SecureRandom();
    private PasswordHasher() {}

    public static String hash(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return "pbkdf2_sha1$" + ITERATIONS + "$" + hex(salt) + "$" + hex(derive(password, salt, ITERATIONS));
    }

    public static boolean verify(String password, String encoded) {
        if (password == null || password.length() > 64 || encoded == null) return false;
        String[] parts = encoded.split("\\$", -1);
        if (parts.length != 4 || !parts[0].equals("pbkdf2_sha1")) return false;
        try {
            int iterations = Integer.parseInt(parts[1]);
            if (iterations < 100000 || iterations > 1000000) return false;
            byte[] salt = bytes(parts[2]);
            byte[] expected = bytes(parts[3]);
            if (salt.length != 16 || expected.length != 32) return false;
            byte[] actual = derive(password, salt, iterations);
            boolean matches = MessageDigest.isEqual(expected, actual);
            Arrays.fill(actual, (byte) 0);
            return matches;
        } catch (IllegalArgumentException malformed) { return false; }
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        char[] chars = password.toCharArray();
        PBEKeySpec spec = new PBEKeySpec(chars, salt, iterations, 256);
        Arrays.fill(chars, '\0');
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded(); }
        catch (GeneralSecurityException failure) { throw new IllegalStateException("Password hashing unavailable", failure); }
        finally { spec.clearPassword(); }
    }

    private static String hex(byte[] bytes) {
        char[] digits = "0123456789abcdef".toCharArray();
        char[] result = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            result[i * 2] = digits[(bytes[i] & 255) >>> 4];
            result[i * 2 + 1] = digits[bytes[i] & 15];
        }
        return new String(result);
    }

    private static byte[] bytes(String hex) {
        if ((hex.length() & 1) != 0 || hex.length() > 128) throw new IllegalArgumentException();
        byte[] result = new byte[hex.length() / 2];
        for (int i = 0; i < result.length; i++) {
            int a = Character.digit(hex.charAt(i * 2), 16), b = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (a < 0 || b < 0) throw new IllegalArgumentException();
            result[i] = (byte) ((a << 4) | b);
        }
        return result;
    }
}
