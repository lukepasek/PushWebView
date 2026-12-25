package com.example.launcher.widget;

import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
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

import java.lang.reflect.Method;

public class ShortcutButton extends LinearLayout {

    public static final String TYPE_BLUETOOTH = "bluetooth";
    public static final String TYPE_WIFI = "wifi";
    public static final String TYPE_MOBILE_DATA = "mobile_data";
    public static final String TYPE_HOTSPOT = "hotspot";
    public static final String TYPE_APP = "app";

    private final String type;
    private final String extra;
    private final ImageView iconView;
    private final TextView labelView;
    private BroadcastReceiver stateReceiver;

    public ShortcutButton(Context context, String type, String extra) {
        super(context);
        this.type = type;
        this.extra = extra;

        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        float density = context.getResources().getDisplayMetrics().density;
        int pad = (int) (8 * density);
        setPadding(pad, pad, pad, pad);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(16 * density);
        bg.setColor(0x44FFFFFF);
        setBackground(bg);

        iconView = new ImageView(context);
        int iconSize = (int) (32 * density);
        LayoutParams iconLp = new LayoutParams(iconSize, iconSize);
        iconLp.gravity = Gravity.CENTER_HORIZONTAL;
        iconView.setLayoutParams(iconLp);
        iconView.setColorFilter(Color.WHITE);
        addView(iconView);

        labelView = new TextView(context);
        labelView.setTextColor(Color.WHITE);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        labelView.setGravity(Gravity.CENTER);
        LayoutParams labelLp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = (int) (4 * density);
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
            ctx.startActivity(launch);
        } else {
            Toast.makeText(ctx, "App not found", Toast.LENGTH_SHORT).show();
        }
    }
}
