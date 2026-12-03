package com.example.campusevents.platform.data;

import android.content.ContentValues;
import android.database.Cursor;
import com.example.campusevents.contract.common.ResultCode;
import com.example.campusevents.contract.session.Role;
import com.example.campusevents.contract.session.UserSnapshot;
import com.example.campusevents.platform.auth.AccountRules;
import com.example.campusevents.platform.auth.PasswordHasher;

final class AccountStore {
    UserSnapshot register(TxScope tx, String username, String displayName, String password) {
        String name, display;
        try {
            name = AccountRules.username(username);
            display = AccountRules.displayName(displayName);
            AccountRules.password(password);
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(ResultCode.INVALID_INPUT, invalid.getMessage());
        }
        try (Cursor account = tx.db().rawQuery("SELECT 1 FROM accounts WHERE username=?", new String[]{name})) {
            if (account.moveToFirst()) throw new BusinessException(ResultCode.USERNAME_TAKEN, "此账号已注册，请更换账号或直接登录");
        }
        ContentValues user = new ContentValues();
        user.put("displayName", display);
        user.put("role", "STUDENT"); // Public registration never grants administrator rights.
        long id = tx.db().insertOrThrow("users", null, user);
        ContentValues account = new ContentValues();
        account.put("userId", id);
        account.put("username", name);
        account.put("passwordHash", PasswordHasher.hash(password));
        tx.db().insertOrThrow("accounts", null, account);
        return new UserSnapshot(id, display, Role.STUDENT);
    }

    UserSnapshot login(ReadScope scope, String username, String password) {
        String name;
        try { name = AccountRules.username(username); }
        catch (IllegalArgumentException invalid) { throw badCredentials(); }
        if (password == null || password.length() < 8 || password.length() > 64) throw badCredentials();
        try (Cursor row = scope.db().rawQuery("SELECT u.id,u.displayName,u.role,a.passwordHash FROM accounts a JOIN users u ON u.id=a.userId WHERE a.username=?", new String[]{name})) {
            if (!row.moveToFirst() || !PasswordHasher.verify(password, row.getString(3))) throw badCredentials();
            return new UserSnapshot(row.getLong(0), row.getString(1), Role.valueOf(row.getString(2)));
        }
    }

    private BusinessException badCredentials() {
        return new BusinessException(ResultCode.INVALID_CREDENTIALS, "账号或密码错误，请检查后重试");
    }
}
