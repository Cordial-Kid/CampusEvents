package com.example.campusevents.contract.session;

import com.example.campusevents.contract.common.AsyncCall;
import java.util.List;

public interface SessionApi {
    AsyncCall<SessionSnapshot> register(String username, String displayName, String password);
    AsyncCall<SessionSnapshot> login(String username, String password);
    AsyncCall<SessionSnapshot> logout();
    /** Legacy demonstration APIs are disabled; authenticate with login instead. */
    @Deprecated
    AsyncCall<List<UserSnapshot>> listDemoUsers();
    AsyncCall<SessionSnapshot> current();
    @Deprecated
    AsyncCall<SessionSnapshot> switchDemoUser(long userId);
}
