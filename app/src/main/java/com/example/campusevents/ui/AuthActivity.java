package com.example.campusevents.ui;

import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.*;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.example.campusevents.CampusApplication;
import com.example.campusevents.R;

public final class AuthActivity extends AppCompatActivity {
    public static final String REGISTER = "auth.register";
    private AuthViewModel model;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.shell_auth);
        View root = findViewById(R.id.shell_auth_root);
        WindowInsetsControllerCompat bars = new WindowInsetsControllerCompat(getWindow(), root);
        boolean light = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES;
        bars.setAppearanceLightStatusBars(light); bars.setAppearanceLightNavigationBars(light);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets edges = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            return insets;
        });
        model = new ViewModelProvider(this, new ViewModelProvider.Factory() {
            @Override public <T extends ViewModel> T create(Class<T> type) {
                return type.cast(new AuthViewModel(((CampusApplication) getApplication()).graph().platform.sessionApi()));
            }
        }).get(AuthViewModel.class);
        if (!model.initialized) {
            model.registering = state != null ? state.getBoolean(REGISTER) : getIntent().getBooleanExtra(REGISTER, false);
            model.initialized = true;
        }
        findViewById(R.id.shell_auth_submit).setOnClickListener(v -> model.submit(text(R.id.shell_auth_username),
                text(R.id.shell_auth_display), text(R.id.shell_auth_password), text(R.id.shell_auth_confirm)));
        findViewById(R.id.shell_auth_switch).setOnClickListener(v -> {
            ((EditText) findViewById(R.id.shell_auth_password)).setText("");
            ((EditText) findViewById(R.id.shell_auth_confirm)).setText("");
            model.switchMode();
        });
        findViewById(R.id.shell_auth_back).setOnClickListener(v -> finish());
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { if (!model.busy) finish(); }
        });
        model.changes.observe(this, ignored -> render());
    }

    private String text(int id) { return ((EditText) findViewById(id)).getText().toString(); }
    private void render() {
        if (model.succeeded) { finish(); return; }
        ((TextView) findViewById(R.id.shell_auth_title)).setText(model.registering ? R.string.auth_register_title : R.string.auth_login_title);
        findViewById(R.id.shell_auth_display).setVisibility(model.registering ? View.VISIBLE : View.GONE);
        findViewById(R.id.shell_auth_confirm).setVisibility(model.registering ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.shell_auth_submit)).setText(model.registering ? R.string.auth_submit_register : R.string.auth_submit_login);
        ((TextView) findViewById(R.id.shell_auth_switch)).setText(model.registering ? R.string.auth_switch_login : R.string.auth_switch_register);
        ((TextView) findViewById(R.id.shell_auth_status)).setText(model.busy ? getString(R.string.auth_processing)
                : model.messageResource != 0 ? getString(model.messageResource) : model.message);
        for (int id : new int[]{R.id.shell_auth_username, R.id.shell_auth_display, R.id.shell_auth_password,
                R.id.shell_auth_confirm, R.id.shell_auth_submit, R.id.shell_auth_switch,
                R.id.shell_auth_back}) findViewById(id).setEnabled(!model.busy);
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean(REGISTER, model.registering);
        super.onSaveInstanceState(state);
    }
}
