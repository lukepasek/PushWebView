package pl.net.xtech.launcher.widget;

import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ShortcutButton extends LinearLayout {

    public static final String TYPE_BLUETOOTH = "bluetooth";
    public static final String TYPE_WIFI = "wifi";
    public static final String TYPE_MOBILE_DATA = "mobile_data";
    public static final String TYPE_HOTSPOT = "hotspot";
    public static final String TYPE_APP = "app";
    public static final String TYPE_REMOTE = "remote";
    public static final String TYPE_ALL_METRICS = "all_metrics";
    public static final String TYPE_VOICE = "voice";
    public static final String TYPE_REBOOT = "reboot";
    public static final String TYPE_EVENT_LOG = "event_log";

    private final String type;
    private final String extra;
    private final ImageView iconView;
    private final TextView labelView;
    private TextView faIconView;
    private String customIcon = null;
    private android.graphics.drawable.Drawable defaultBg;
    private BroadcastReceiver stateReceiver;
    private final ExecutorService netExecutor = Executors.newSingleThreadExecutor();

    public ShortcutButton(Context context, String type, String extra) {
        super(context);
        this.type = type;
        this.extra = extra;

        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        float density = context.getResources().getDisplayMetrics().density;
        int pad = (int) (4 * density);
        setPadding(pad, pad, pad, pad);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(16 * density);
        bg.setColor(0x44FFFFFF);
        defaultBg = bg;
        setBackground(bg);

        iconView = new ImageView(context);
        int iconPad = (int) (8 * density);
        LayoutParams iconLp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        iconLp.gravity = Gravity.CENTER_HORIZONTAL;
        iconView.setLayoutParams(iconLp);
        iconView.setPadding(iconPad, iconPad, iconPad, iconPad);
        iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iconView.setColorFilter(Color.WHITE);
        addView(iconView);

        labelView = new TextView(context);
        labelView.setTextColor(Color.WHITE);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        labelView.setGravity(Gravity.CENTER);
        labelView.setSingleLine(true);
        LayoutParams labelLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = (int) (2 * density);
        labelView.setLayoutParams(labelLp);
        addView(labelView);

        updateState();
        setOnClickListener(v -> toggle());
        registerStateReceiver(context);
    }

    public String getType() {
        return type;
    }

    public String getExtra() {
        return extra;
    }

    public String getCustomIcon() {
        return customIcon;
    }

    public void setShowBackground(boolean show) {
        setBackground(show ? defaultBg : null);
        if (!TYPE_APP.equals(type)) {
            if (show) {
                iconView.setColorFilter(Color.WHITE);
            } else {
                iconView.setColorFilter(null);
                iconView.setImageTintList(null);
            }
        }
        labelView.setTextColor(Color.WHITE);
        labelView.setShadowLayer(show ? 0 : 4, 0, 1, 0xAA000000);
        if (faIconView != null) {
            faIconView.setTextColor(Color.WHITE);
            faIconView.setShadowLayer(show ? 0 : 4, 0, 1, 0xAA000000);
        }
    }

    public void setCustomIcon(String unicode) {
        this.customIcon = unicode;
        if (unicode != null && !unicode.isEmpty()) {
            iconView.setVisibility(GONE);
            if (faIconView == null) {
                faIconView = new TextView(getContext());
                faIconView.setTextColor(Color.WHITE);
                faIconView.setGravity(Gravity.CENTER);
                Typeface fa = Typeface.createFromAsset(getContext().getAssets(), "fa-solid-900.ttf");
                faIconView.setTypeface(fa);
                faIconView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 48);
                faIconView.setIncludeFontPadding(false);
                LayoutParams faLp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
                faLp.gravity = Gravity.CENTER;
                faIconView.setLayoutParams(faLp);
                addView(faIconView, 0);
            }
            faIconView.setText(unicode);
            faIconView.setVisibility(VISIBLE);
        } else {
            if (faIconView != null) faIconView.setVisibility(GONE);
            iconView.setVisibility(VISIBLE);
        }
    }

    private void registerStateReceiver(Context context) {
        if (TYPE_BLUETOOTH.equals(type)) {
            stateReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    updateState();
                }
            };
            context.registerReceiver(stateReceiver,
                    new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED));
        } else if (TYPE_WIFI.equals(type)) {
            stateReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    updateState();
                }
            };
            context.registerReceiver(stateReceiver,
                    new IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION));
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (stateReceiver != null) {
            try {
                getContext().unregisterReceiver(stateReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            stateReceiver = null;
        }
    }

    public void updateState() {
        Context ctx = getContext();
        switch (type) {
            case TYPE_BLUETOOTH:
                iconView.setImageResource(android.R.drawable.stat_sys_data_bluetooth);
                BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
                boolean btOn = bt != null && bt.isEnabled();
                labelView.setText(btOn ? "BT On" : "BT Off");
                setAlpha(btOn ? 1f : 0.5f);
                break;
            case TYPE_WIFI:
                iconView.setImageResource(android.R.drawable.ic_menu_manage);
                WifiManager wifi = (WifiManager) ctx.getApplicationContext()
                        .getSystemService(Context.WIFI_SERVICE);
                boolean wifiOn = wifi != null && wifi.isWifiEnabled();
                labelView.setText(wifiOn ? "WiFi On" : "WiFi Off");
                setAlpha(wifiOn ? 1f : 0.5f);
                break;
            case TYPE_MOBILE_DATA:
                iconView.setImageResource(android.R.drawable.stat_sys_download);
                labelView.setText("Data");
                setAlpha(isMobileDataEnabled(ctx) ? 1f : 0.5f);
                break;
            case TYPE_HOTSPOT:
                iconView.setImageResource(android.R.drawable.ic_menu_share);
                labelView.setText("Hotspot");
                setAlpha(0.7f);
                break;
            case TYPE_APP:
                setupAppIcon(ctx);
                break;
            case TYPE_REMOTE:
                setupRemoteIcon();
                break;
            case TYPE_ALL_METRICS:
                iconView.setImageResource(android.R.drawable.ic_menu_agenda);
                labelView.setText("Metrics");
                break;
            case TYPE_VOICE:
                iconView.setImageResource(android.R.drawable.ic_btn_speak_now);
                labelView.setText("Voice");
                break;
            case TYPE_REBOOT:
                iconView.setImageResource(android.R.drawable.ic_popup_sync);
                labelView.setText("Reboot");
                break;
            case TYPE_EVENT_LOG:
                iconView.setImageResource(android.R.drawable.ic_menu_recent_history);
                labelView.setText("Log");
                break;
        }
    }

    private void setupAppIcon(Context ctx) {
        if (extra == null || extra.isEmpty()) {
            labelView.setText("App");
            return;
        }
        PackageManager pm = ctx.getPackageManager();
        try {
            ApplicationInfo appInfo = pm.getApplicationInfo(extra, 0);
            Drawable appIcon = pm.getApplicationIcon(appInfo);
            iconView.setColorFilter(null);
            iconView.setImageDrawable(appIcon);
            CharSequence label = pm.getApplicationLabel(appInfo);
            labelView.setText(label);
        } catch (PackageManager.NameNotFoundException e) {
            labelView.setText(extra);
        }
    }

    private void toggle() {
        if (getParent() instanceof WidgetFrame && !((WidgetFrame) getParent()).isLocked()) return;
        Context ctx = getContext();
        switch (type) {
            case TYPE_BLUETOOTH:
                toggleBluetooth();
                break;
            case TYPE_WIFI:
                toggleWifi(ctx);
                break;
            case TYPE_MOBILE_DATA:
                ctx.startActivity(new Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                break;
            case TYPE_HOTSPOT:
                toggleHotspot(ctx);
                break;
            case TYPE_APP:
                launchApp(ctx);
                break;
            case TYPE_REMOTE:
                executeRemote(ctx);
                break;
            case TYPE_ALL_METRICS:
                ctx.startActivity(new Intent(ctx,
                        pl.net.xtech.launcher.metric.MetricsActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                break;
            case TYPE_VOICE:
                if (ctx instanceof pl.net.xtech.launcher.HomeActivity) {
                    ((pl.net.xtech.launcher.HomeActivity) ctx).startVoiceRecognition();
                }
                break;
            case TYPE_REBOOT:
                rebootDevice(ctx);
                break;
            case TYPE_EVENT_LOG:
                ctx.startActivity(new Intent(ctx,
                        pl.net.xtech.launcher.metric.EventLogActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                break;
        }
    }

    @SuppressWarnings({"MissingPermission", "deprecation"})
    private void toggleBluetooth() {
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt == null) return;
        if (bt.isEnabled()) {
            bt.disable();
        } else {
            bt.enable();
        }
    }

    @SuppressWarnings("deprecation")
    private void toggleWifi(Context ctx) {
        WifiManager wifi = (WifiManager) ctx.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
        if (wifi == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+: use settings panel, direct toggle not allowed
            ctx.startActivity(new Intent(Settings.Panel.ACTION_WIFI)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else {
            wifi.setWifiEnabled(!wifi.isWifiEnabled());
        }
    }

    private void toggleHotspot(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ctx.startActivity(new Intent(Settings.Panel.ACTION_WIFI)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else {
            ctx.startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    private boolean isMobileDataEnabled(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            Method method = cm.getClass().getDeclaredMethod("getMobileDataEnabled");
            method.setAccessible(true);
            return (Boolean) method.invoke(cm);
        } catch (Exception e) {
            return false;
        }
    }

    private void launchApp(Context ctx) {
        if (extra == null || extra.isEmpty()) return;
        Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(extra);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (ctx instanceof pl.net.xtech.launcher.HomeActivity) {
                Drawable icon = null;
                try {
                    icon = ctx.getPackageManager().getApplicationIcon(extra);
                } catch (PackageManager.NameNotFoundException ignored) {}
                ((pl.net.xtech.launcher.HomeActivity) ctx).showAppSplash(icon);
            }
            ctx.startActivity(launch);
        } else {
            Toast.makeText(ctx, "App not found", Toast.LENGTH_SHORT).show();
        }
    }

    private void setupRemoteIcon() {
        iconView.setImageResource(android.R.drawable.ic_menu_send);
        String name = "Remote";
        if (extra != null && !extra.isEmpty()) {
            try {
                JSONObject cfg = new JSONObject(extra);
                name = cfg.optString("name", "Remote");
            } catch (Exception ignored) {
            }
        }
        labelView.setText(name);
    }

    private void executeRemote(Context ctx) {
        if (extra == null || extra.isEmpty()) return;
        netExecutor.execute(() -> {
            try {
                JSONObject cfg = new JSONObject(extra);
                String protocol = cfg.optString("protocol", "http");
                String body = cfg.optString("body", "");

                switch (protocol) {
                    case "http":
                        executeHttp(cfg, body);
                        break;
                    case "tcp":
                        executeTcp(cfg, body);
                        break;
                    case "udp":
                        executeUdp(cfg, body);
                        break;
                }
                post(() -> Toast.makeText(ctx, "Sent", Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                post(() -> Toast.makeText(ctx, "Error: " + e.getMessage(),
                        Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void executeHttp(JSONObject cfg, String body) throws Exception {
        String urlStr = cfg.getString("url");
        String method = cfg.optString("method", "GET");
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(5000);
        String contentType = cfg.optString("content_type", "");
        if (!contentType.isEmpty()) {
            conn.setRequestProperty("Content-Type", contentType);
        }
        if (("POST".equals(method) || "PUT".equals(method)) && !body.isEmpty()) {
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        conn.getResponseCode();
        conn.disconnect();
    }

    private void executeTcp(JSONObject cfg, String body) throws Exception {
        String host = cfg.getString("host");
        int port = cfg.getInt("port");
        try (Socket socket = new Socket(host, port)) {
            socket.setSoTimeout(5000);
            OutputStream os = socket.getOutputStream();
            os.write(body.getBytes(StandardCharsets.UTF_8));
            os.flush();
        }
    }

    private void executeUdp(JSONObject cfg, String body) throws Exception {
        String host = cfg.getString("host");
        int port = cfg.getInt("port");
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        InetAddress addr = InetAddress.getByName(host);
        DatagramPacket packet = new DatagramPacket(data, data.length, addr, port);
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.send(packet);
        }
    }

    private void rebootDevice(Context ctx) {
        // Show system power menu via media key simulation
        try {
            // Simulate long power press via input command
            Runtime.getRuntime().exec(new String[]{"input", "keyevent", "--longpress", "26"});
        } catch (Exception e) {
            // Fallback: open system power dialog intent
            try {
                Intent intent = new Intent("android.intent.action.ACTION_REQUEST_SHUTDOWN");
                intent.putExtra("android.intent.extra.KEY_CONFIRM", true);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
            } catch (Exception e2) {
                Toast.makeText(ctx, "Cannot open power menu", Toast.LENGTH_SHORT).show();
            }
        }
    }
}
