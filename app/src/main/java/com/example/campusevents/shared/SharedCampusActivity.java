package com.example.campusevents.shared;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.example.campusevents.R;
import com.example.campusevents.CampusApplication;
import com.google.android.material.button.MaterialButton;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.example.campusevents.shared.SharedClient.fields;

public final class SharedCampusActivity extends AppCompatActivity {
    private static final String LOCAL_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final String EVENT = "attendance.event";
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private OnlineCampus campus;
    private SharedClient client;
    private long routeId;
    private LinearLayout body;
    private TextView status;
    private JSONObject user;
    private long selected;
    private boolean reviewing;
    private boolean busy;
    private boolean foreground;
    private boolean destroyed;
    private boolean scanning;
    private int scanRequest;
    private NfcAdapter nfc;
    private File capture;
    private long captureEvent;

    public static void open(Context context, long eventId) {
        context.startActivity(new Intent(context, SharedCampusActivity.class).putExtra(EVENT, eventId));
    }

    private final ActivityResultLauncher<String> localAccess = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) refresh();
                else message("请允许访问局域网，或在服务器设置中使用公网 HTTPS 地址");
            });

    private final ActivityResultLauncher<Uri> camera = registerForActivityResult(
            new ActivityResultContracts.TakePicture() {
                @Override public Intent createIntent(Context context, Uri output) {
                    Intent intent = super.createIntent(context, output);
                    intent.setClipData(ClipData.newRawUri("attendance photo", output));
                    return intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                }
            }, this::photoTaken);

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.shared_campus);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.shared_root), (view, insets) -> {
            androidx.core.graphics.Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        body = findViewById(R.id.shared_body);
        status = findViewById(R.id.shared_status);
        nfc = NfcAdapter.getDefaultAdapter(this);
        campus = ((CampusApplication) getApplication()).graph().online;
        routeId = getIntent().getLongExtra(EVENT, 0);
        if (campus == null || !OnlineCampus.isRemoteEvent(routeId)) {
            finish();
            return;
        }
        selected = OnlineCampus.remoteEventId(routeId);
        client = campus.client();
        if (state != null) {
            reviewing = state.getBoolean("reviewing");
            capture = SharedPhoto.restoredCapture(this, state.getString("capture"));
            captureEvent = state.getLong("captureEvent");
        }
        findViewById(R.id.shared_back).setOnClickListener(view -> back());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        if (capture != null) message("等待相机返回…");
        else {
            page("活动签到");
            button("刷新签到状态", this::refresh);
            findViewById(R.id.shared_root).post(this::refresh);
        }
    }

    private boolean connected() {
        if (destroyed || client.origin.isEmpty()) return false;
        if (Build.VERSION.SDK_INT >= 37 && SharedClient.localHost(URI.create(client.origin).getHost())
                && ContextCompat.checkSelfPermission(this, LOCAL_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            localAccess.launch(LOCAL_PERMISSION);
            return false;
        }
        return true;
    }

    private void refresh() {
        if (!connected()) return;
        stopHardware();
        SharedClient request = client;
        run(() -> request.get("/api/events"), response -> {
            user = response.optJSONObject("user");
            JSONObject event = findEvent(response.getJSONArray("events"));
            if (event == null) {
                page("活动签到");
                text("活动已移除或不可访问");
            } else if (reviewing && admin()) showProofs();
            else showEvent(event);
        });
    }

    private void showEvent(JSONObject event) {
        page(admin() ? "签到管理" : "活动签到");
        boolean cancelled = event.optInt("cancelled") == 1;
        boolean pending = "pending".equals(event.optString("photo_state"));
        LinearLayout information = card();
        label(information, category(event), false);
        label(information, event.optString("title"), true);
        label(information, event.optString("location"), false);
        if (cancelled) text("活动已取消");
        if (admin()) {
            if (!cancelled && event.optBoolean("live")) primary("开启 NFC 签到台", this::startStation);
            button("审核签到照片", this::showProofs);
        } else if (user != null) {
            if (!event.isNull("checked_at")) {
                label(card(), "已签到 · " + ("nfc".equals(event.optString("method")) ? "NFC" : "照片审核")
                        + " · " + format(event, "checked_at"), true);
            } else if (event.optBoolean("registered") && !cancelled) {
                text(pending ? "照片签到待审核" : "rejected".equals(event.optString("photo_state")) ? "照片签到已驳回" : "已报名");
                if (event.optBoolean("can_check_in")) {
                    primary("NFC 签到", this::startScan);
                    if (!pending) button("拍照签到", () -> confirm("拍摄现场照片并提交给管理员审核？", this::takePhoto));
                }
            }
        }
        button("刷新活动状态", this::refresh);
    }

    private void showProofs() {
        stopHardware();
        long event = selected;
        SharedClient request = client;
        run(() -> request.get(eventPath(event, "proofs")), response -> {
            reviewing = true;
            page("审核签到照片");
            JSONArray proofs = response.getJSONArray("proofs");
            if (proofs.length() == 0) text("还没有学生提交照片");
            for (int i = 0; i < proofs.length(); i++) {
                JSONObject proof = proofs.getJSONObject(i);
                String state = proof.getString("state");
                String label = "pending".equals(state) ? "待审核" : "approved".equals(state) ? "已通过"
                        : "rejected".equals(state) ? "已驳回" : "已通过 NFC 签到";
                button(proof.getString("name") + " · " + label + "\n" + format(proof, "submitted_at"),
                        () -> openProof(proof.optLong("id"), "pending".equals(state)));
            }
            button("刷新审核列表", this::showProofs);
        });
    }

    private void openProof(long proof, boolean pending) {
        SharedClient request = client;
        run(() -> SharedPhoto.preview(request.getImage(proof)), photo -> {
            ImageView image = new ImageView(this);
            image.setImageBitmap(photo);
            image.setAdjustViewBounds(true);
            image.setMaxHeight(dp(450));
            image.setContentDescription("学生提交的签到照片");
            AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("签到照片")
                    .setView(image).setNegativeButton("关闭", null);
            if (pending) {
                dialog.setNeutralButton("驳回", (window, button) -> review(proof, false));
                dialog.setPositiveButton("通过", (window, button) -> review(proof, true));
            }
            dialog.show().setOnDismissListener(window -> image.setImageDrawable(null));
        });
    }

    private void review(long proof, boolean approve) {
        post("/api/proofs/" + proof + "/review", fields("approve", approve), response -> showProofs());
    }

    private void takePhoto() {
        if (capture != null) return;
        stopHardware();
        try {
            capture = SharedPhoto.newCapture(this);
            captureEvent = selected;
            camera.launch(FileProvider.getUriForFile(this, getPackageName() + ".shared.photos", capture));
        } catch (IOException | RuntimeException failure) {
            SharedPhoto.delete(capture);
            capture = null;
            message("无法启动相机，请确认手机上有可用的相机应用");
        }
    }

    private void photoTaken(Boolean saved) {
        File photo = capture;
        long eventId = captureEvent;
        capture = null;
        captureEvent = 0;
        if (photo == null || !Boolean.TRUE.equals(saved) || photo.length() == 0) {
            SharedPhoto.delete(photo);
            refresh();
            return;
        }
        if (!connected()) {
            SharedPhoto.delete(photo);
            message("连接共享服务器后，请重新拍照签到");
            return;
        }
        SharedClient request = client;
        run(() -> {
            try {
                return request.request("POST", eventPath(eventId, "photo"), fields("photo", SharedPhoto.encode(photo)));
            } finally { SharedPhoto.delete(photo); }
        }, response -> finishMutation("checked".equals(response.optString("state")) ? "已签到" : "照片已提交，等待审核"));
    }

    private void startStation() {
        if (!nfcAvailable()) return;
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)) {
            message("这台手机不支持 NFC 卡模拟，请换一台管理员手机");
            return;
        }
        stopHardware();
        long event = selected;
        long started = SystemClock.elapsedRealtime();
        post(eventPath(event, "nfc-pass"), fields(), response -> {
            long valid = response.getLong("valid_ms") - (SystemClock.elapsedRealtime() - started);
            if (foreground && event == selected && valid > 0) {
                SharedNfcService.open(event, response.getString("pass"), valid);
                message("签到台已开启，请保持手机解锁，并让学生手机靠近。凭证最长有效 90 秒。");
            }
        });
    }

    private void startScan() {
        if (!nfcAvailable()) return;
        stopHardware();
        int request = ++scanRequest;
        long event = selected;
        try {
            nfc.enableReaderMode(this, tag -> readPass(tag, event, request),
                    NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null);
            scanning = true;
            message("请将手机背面靠近管理员的 NFC 签到台");
        } catch (UnsupportedOperationException | IllegalStateException failure) {
            message("当前无法打开 NFC 读取，请重试或使用拍照签到");
        }
    }

    private void readPass(Tag tag, long event, int request) {
        String[] pass = null;
        try (IsoDep link = IsoDep.get(tag)) {
            if (link != null) {
                link.connect();
                link.setTimeout(3000);
                byte[] response = link.transceive(SharedNfcService.SELECT);
                int length = response.length;
                if (length > 2 && response[length - 2] == (byte) 0x90 && response[length - 1] == 0) {
                    pass = new String(response, 0, length - 2, StandardCharsets.US_ASCII).split(":", 2);
                }
            }
        } catch (IOException | RuntimeException ignored) { }
        String[] result = pass;
        runOnUiThread(() -> {
            if (destroyed || !scanning || !foreground || scanRequest != request || event != selected) return;
            stopHardware();
            if (result == null || result.length != 2 || !Long.toString(event).equals(result[0])
                    || !result[1].matches("[A-Za-z0-9_-]{32}")) {
                message("没有读到本活动的有效签到卡，请重新开启 NFC 签到并靠近签到台");
            } else {
                post(eventPath(event, "nfc-check"), fields("pass", result[1]), response -> finishMutation("NFC 签到成功"));
            }
        });
    }

    private boolean nfcAvailable() {
        if (nfc == null || !nfc.isEnabled()) {
            message("请在支持 NFC 的手机上开启 NFC。学生也可以选择拍照签到。");
            return false;
        }
        return true;
    }

    private void stopHardware() {
        SharedNfcService.close();
        if (scanning && nfc != null) nfc.disableReaderMode(this);
        scanning = false;
        scanRequest++;
    }

    @Override protected void onResume() { super.onResume(); foreground = true; }

    @Override protected void onPause() {
        foreground = false;
        stopHardware();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("reviewing", reviewing);
        if (capture != null) state.putString("capture", capture.getName());
        state.putLong("captureEvent", captureEvent);
    }

    @Override protected void onDestroy() {
        destroyed = true;
        if (isFinishing()) SharedPhoto.delete(capture);
        network.shutdown();
        super.onDestroy();
    }

    private void back() {
        if (busy || capture != null) return;
        stopHardware();
        message("");
        if (reviewing) {
            reviewing = false;
            refresh();
        } else finish();
    }

    private JSONObject findEvent(JSONArray events) {
        for (int i = 0; i < events.length(); i++) {
            JSONObject item = events.optJSONObject(i);
            if (item != null && item.optLong("id") == selected) return item;
        }
        return null;
    }

    private boolean admin() { return user != null && "admin".equals(user.optString("role")); }
    private static String eventPath(long id, String action) { return "/api/events/" + id + "/" + action; }
    private static String format(JSONObject item, String key) { 
        SimpleDateFormat formatter = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
        formatter.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return formatter.format(new Date(item.optLong(key)));
    }
    private static String category(JSONObject event) {
        switch (event.optString("category")) {
            case "TECH": return "科技";
            case "SPORT": return "体育";
            case "ACADEMIC": return "学术";
            default: return "";
        }
    }
    private void finishMutation(String result) {
        campus.attendanceChanged(routeId);
        refresh();
        Toast.makeText(this, result, Toast.LENGTH_SHORT).show();
    }

    private void post(String path, JSONObject data, Delivery<JSONObject> completed) {
        SharedClient request = client;
        run(() -> request.request("POST", path, data), completed);
    }

    private <T> void run(Work<T> work, Delivery<T> completed) {
        if (busy || !connected()) return;
        busy = true;
        message("正在与共享服务器通信…");
        network.execute(() -> {
            try {
                T result = work.get();
                runOnUiThread(() -> {
                    if (destroyed) return;
                    busy = false;
                    message("");
                    try { completed.accept(result); }
                    catch (Exception invalid) { message("服务器返回的数据无法使用"); }
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (destroyed) return;
                    busy = false;
                    if (failure instanceof SharedClient.HttpError) {
                        SharedClient.HttpError http = (SharedClient.HttpError) failure;
                        if (http.code == 401) campus.session().current().enqueue(ignored -> { });
                        message(http.getMessage());
                    } else message("通信失败，请检查服务器地址、网络或照片后重试");
                });
            }
        });
    }

    private void page(String title) {
        ((TextView) findViewById(R.id.shared_title)).setText(title);
        body.removeAllViews();
        ((View) body.getParent()).scrollTo(0, 0);
    }

    private void message(String value) {
        status.setText(value);
        status.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void text(String content) { label(body, content, false); }

    private void heading(String content) { label(body, content, true); }

    private void label(LinearLayout container, String content, boolean heading) {
        TextView label = new TextView(this);
        label.setTextAppearance(heading ? com.example.campusevents.platform.R.style.CampusRowTitle
                : com.example.campusevents.platform.R.style.CampusCaption);
        label.setText(content);
        int padding = dp(heading ? 8 : 4);
        label.setPadding(0, padding, 0, padding);
        if (heading) ViewCompat.setAccessibilityHeading(label, true);
        container.addView(label);
    }

    private LinearLayout card() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundResource(com.example.campusevents.platform.R.drawable.campus_card);
        int padding = dp(14);
        panel.setPadding(padding, padding, padding, padding);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(10);
        body.addView(panel, params);
        return panel;
    }

    private void button(String label, Runnable action) {
        body.addView(actionButton(label, false, action), new LinearLayout.LayoutParams(-1, -2));
    }

    private void primary(String label, Runnable action) {
        body.addView(actionButton(label, true, action), new LinearLayout.LayoutParams(-1, -2));
    }

    private MaterialButton actionButton(String label, boolean primary, Runnable action) {
        MaterialButton button = new MaterialButton(this);
        button.setAllCaps(false);
        button.setText(label);
        button.setCornerRadius(dp(12));
        if (!primary) {
            button.setBackgroundTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(this, com.example.campusevents.platform.R.color.campus_soft)));
            button.setTextColor(ContextCompat.getColor(this, com.example.campusevents.platform.R.color.campus_action));
        }
        button.setOnClickListener(view -> { if (!busy && capture == null) action.run(); });
        return button;
    }

    private void confirm(String title, Runnable action) {
        new AlertDialog.Builder(this).setTitle(title).setNegativeButton("取消", null)
                .setPositiveButton("确认", (dialog, which) -> action.run()).show();
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private interface Work<T> { T get() throws Exception; }
    private interface Delivery<T> { void accept(T value) throws Exception; }
}
