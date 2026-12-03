package com.example.campusevents.platform.auth;

import java.util.Locale;

/** Shared validation, independent of Android and the database. Passwords are never trimmed. */
public final class AccountRules {
    private AccountRules() {}

    public static String username(String value) {
        if (value == null || !value.trim().matches("[A-Za-z][A-Za-z0-9_]{3,23}")) {
            throw new IllegalArgumentException("账号须为4–24位，以英文字母开头，只能包含字母、数字和下划线");
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    public static String displayName(String value) {
        if (value == null || value.trim().isEmpty() || value.trim().length() > 24
                || value.matches("(?s).*[\\p{Cntrl}].*")) {
            throw new IllegalArgumentException("昵称须为1–24字，不能包含换行等控制字符");
        }
        return value.trim();
    }

    public static void password(String value) {
        if (value == null || value.length() < 8 || value.length() > 64
                || !value.matches("(?s).*[A-Za-z].*") || !value.matches("(?s).*[0-9].*")) {
            throw new IllegalArgumentException("密码须为8–64位，至少包含一个英文字母和一个数字");
        }
    }
}
