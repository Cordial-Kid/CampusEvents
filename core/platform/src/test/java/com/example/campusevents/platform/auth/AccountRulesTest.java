package com.example.campusevents.platform.auth;

import org.junit.Test;
import static org.junit.Assert.*;

public class AccountRulesTest {
    @Test public void normalizesAccountButPreservesDisplayName() {
        assertEquals("student_01", AccountRules.username(" Student_01 "));
        assertEquals("张同学", AccountRules.displayName(" 张同学 "));
    }
    @Test public void rejectsInvalidAccounts() {
        for (String value : new String[]{"abc", "1abcd", "student name", "中文账号", "abcd';--", "a".repeat(25)}) {
            try { AccountRules.username(value); fail(value); } catch (IllegalArgumentException expected) {}
        }
    }
    @Test public void rejectsWeakOrOversizedPasswords() {
        for (String value : new String[]{"12345678", "abcdefgh", "Abc123", "Abc12345".repeat(9)}) {
            try { AccountRules.password(value); fail(value); } catch (IllegalArgumentException expected) {}
        }
        AccountRules.password("Abc12345");
    }
    @Test public void rejectsBlankOrControlCharacterNames() {
        for (String value : new String[]{" ", "A\nB", "字".repeat(25)}) {
            try { AccountRules.displayName(value); fail(value); } catch (IllegalArgumentException expected) {}
        }
    }
}
