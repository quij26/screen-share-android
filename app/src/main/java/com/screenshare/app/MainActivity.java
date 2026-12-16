package com.screenshare.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private LinearLayout list;
    private TextView status;
    private TextView match;
    private String selectedId = "";
    private String selectedName = "";
    private String approvedCode = "";
    private int hostW = 1920;
    private int hostH = 1080;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(20);
        root.setPadding(p, p, p, p);
        root.setBackgroundColor(0xFF05070D);
        root.addView(text("Screen Share", 34, true));
        root.addView(text("Mobile is the main connector. Same Wi-Fi / tether only. Tap the PC casting device, match the number on both screens, approve Allow Yes on PC, then share the whole Android screen and every app. Allow notifications and background battery.", 17, false));
        root.addView(text("Connected casting devices", 22, true));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);
        Button refresh = button("Refresh devices");
        refresh.setOnClickListener(v -> refreshDevices());
        root.addView(refresh);
        Button allow = button("Allow notifications + background");
        allow.setOnClickListener(v -> allowAll());
        root.addView(allow);
        match = text("", 44, true);
        match.setGravity(17);
        root.addView(match);
        status = text("Looking for PC casting devices on Wi-Fi...", 18, false);
        root.addView(status);
        Button startBtn = button("START WHOLE SCREEN");
        startBtn.setBackgroundColor(0xFF00A35C);
        startBtn.setTextColor(0xFFFFFFFF);
        startBtn.setOnClickListener(v -> startShare());
        root.addView(startBtn);
        Button stop = button("STOP SHARING");
        stop.setBackgroundColor(0xFFD93025);
        stop.setTextColor(0xFFFFFFFF);
        stop.setOnClickListener(v -> {
            Intent i = new Intent(this, CaptureService.class);
            i.setAction("STOP");
            startService(i);
            status.setText("Sharing stopped.");
        });
        root.addView(stop);
        scroll.addView(root);
        setContentView(scroll);
        allowAll();
        refreshDevices();
    }

    private void allowAll() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
        }
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
        } catch (Exception ignored) {}
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView text(String s, int size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(0xFFFFFFFF);
        t.setPadding(0, dp(8), 0, dp(8));
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(19);
        b.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(64));
        lp.setMargins(0, dp(6), 0, dp(6));
        b.setLayoutParams(lp);
        return b;
    }

    private void refreshDevices() {
        new Thread(() -> {
            try {
                JSONObject r = Api.get("/api/devices");
                JSONArray a = r.optJSONArray("devices");
                handler.post(() -> {
                    list.removeAllViews();
                    if (a == null || a.length() == 0) {
                        status.setText("No PC casting device found. Open Screen Share on the PC, same Wi-Fi / tether, allow notifications/firewall private network, then Refresh.");
                        return;
                    }
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject d = a.optJSONObject(i);
                        Button b = button(d.optString("name") + "  -  " + d.optInt("w") + " x " + d.optInt("h") + "  -  online");
                        b.setOnClickListener(v -> sendPair(d));
                        list.addView(b);
                    }
                    status.setText("Tap the PC casting device to pair.");
                });
            } catch (Exception e) {
                handler.post(() -> status.setText("Device list error: " + e.getMessage()));
            }
        }).start();
    }

    private void sendPair(JSONObject d) {
        selectedId = d.optString("id");
        selectedName = d.optString("name");
        hostW = d.optInt("w", 1920);
        hostH = d.optInt("h", 1080);
        approvedCode = "";
        status.setText("Sending pairing to " + selectedName + "...");
        new Thread(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("device", selectedId);
                JSONObject r = Api.post("/api/pair", body);
                if (!r.optBoolean("ok")) {
                    handler.post(() -> status.setText(r.optString("error", "Pairing failed")));
                    return;
                }
                String number = r.optString("number");
                String pairId = r.optString("pair_id");
                handler.post(() -> {
                    match.setText(number);
                    status.setText("Match number " + number + " on phone and PC. Approve Allow Yes on " + selectedName + ".");
                });
                pollPair(pairId);
            } catch (Exception e) {
                handler.post(() -> status.setText("Pairing error: " + e.getMessage()));
            }
        }).start();
    }

    private void pollPair(String pairId) {
        new Thread(() -> {
            for (int i = 0; i < 100; i++) {
                try {
                    JSONObject s = Api.get("/api/pair/status?pair=" + pairId);
                    String st = s.optString("status");
                    if ("approved".equals(st)) {
                        approvedCode = s.optString("code");
                        handler.post(() -> status.setText("Matched and approved on " + selectedName + ". Tap START WHOLE SCREEN and allow Entire screen."));
                        return;
                    }
                    if ("rejected".equals(st) || "expired".equals(st)) {
                        handler.post(() -> status.setText("Pairing " + st + ". Tap the PC device to try again."));
                        return;
                    }
                    Thread.sleep(1200);
                } catch (Exception e) {
                    try { Thread.sleep(1200); } catch (Exception ignored) {}
                }
            }
        }).start();
    }

    private void startShare() {
        if (selectedId.isEmpty() || approvedCode.isEmpty()) {
            status.setText("First tap the PC casting device, match the number on both screens, and approve Allow Yes on PC. No match, no connect.");
            return;
        }
        MediaProjectionManager m = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        Intent intent;
        if (Build.VERSION.SDK_INT >= 34) {
            intent = m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay());
        } else {
            intent = m.createScreenCaptureIntent();
        }
        startActivityForResult(intent, 1001);
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == 1001 && result == RESULT_OK && data != null) {
            Intent i = new Intent(this, CaptureService.class);
            i.putExtra("device", selectedId);
            i.putExtra("code", approvedCode);
            i.putExtra("hostW", hostW);
            i.putExtra("hostH", hostH);
            i.putExtra("resultCode", result);
            i.putExtra("data", data);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
            status.setText("Sharing whole Android screen to " + selectedName + ". Switch to any app. Use STOP SHARING to turn off.");
        } else if (req == 1001) {
            status.setText("Screen-share permission was not allowed. Choose Entire screen and Start now.");
        }
    }
}
