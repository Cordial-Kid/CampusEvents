package com.example.campusevents.ui;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import com.example.campusevents.R;
import com.example.campusevents.contract.common.*;
import com.example.campusevents.contract.session.*;

/** In-flight authentication survives rotation; passwords are not written to instance state. */
public final class AuthViewModel extends ViewModel {
    final MutableLiveData<Integer> changes = new MutableLiveData<>(0);
    boolean registering, initialized, busy, succeeded;
    String message = "";
    int messageResource;
    private final SessionApi api;
    private CallHandle pending;
    AuthViewModel(SessionApi api) { this.api = api; }

    void switchMode() {
        if (busy) return;
        registering = !registering;
        message = "";
        messageResource = 0;
        signal();
    }

    void submit(String username, String display, String password, String confirmation) {
        if (busy || succeeded) return;
        if (registering && !password.equals(confirmation)) {
            messageResource = R.string.auth_password_mismatch;
            signal();
            return;
        }
        busy = true;
        message = "";
        messageResource = 0;
        signal();
        AsyncCall<SessionSnapshot> call = registering ? api.register(username, display, password) : api.login(username, password);
        pending = call.enqueue(result -> {
            busy = false;
            pending = null;
            succeeded = result.success;
            message = result.success ? "" : result.message;
            signal();
        });
    }
    private void signal() { changes.setValue(changes.getValue() + 1); }
    @Override protected void onCleared() { if (pending != null) pending.cancelDelivery(); }
}
