package com.example.campusevents.platform.auth;

import org.junit.Test;
import static org.junit.Assert.*;

public class PasswordHasherTest {
    @Test public void hashesAreSaltedAndVerifyOnlyTheCorrectPassword() {
        String first = PasswordHasher.hash("MyPassword123!");
        String second = PasswordHasher.hash("MyPassword123!");
        assertNotEquals(first, second);
        assertFalse(first.contains("MyPassword123!"));
        assertTrue(PasswordHasher.verify("MyPassword123!", first));
        assertFalse(PasswordHasher.verify("mypassword123!", first));
        assertFalse(PasswordHasher.verify("MyPassword123! ", first));
    }
    @Test public void rejectsMalformedHashesWithoutCrashing() {
        for (String encoded : new String[]{"", "plain text", "pbkdf2_sha1$999999999$00$00", "pbkdf2_sha1$600000$zz$ab"}) {
            assertFalse(PasswordHasher.verify("Password123", encoded));
        }
        assertFalse(PasswordHasher.verify(null, null));
    }
}
