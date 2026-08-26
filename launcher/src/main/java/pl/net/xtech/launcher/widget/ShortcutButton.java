package pl.net.xtech.launcher.widget;

import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.database.ContentObserver;
import android.net.ConnectivityManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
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
import java.net.NetworkInterface;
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
    public static final String TYPE_LOGCAT = "logcat";
    public static final String TYPE_LOG_DRIVE = "log_drive";
    public static final String TYPE_ACCESSIBILITY = "accessibility";

    /**
     * The icon font every button draws from, custom or not. Swapping icon sets means replacing
     * this asset and the codepoints in defaultGlyph, and nothing else.
     *
     * Material Icons in the Outlined style, which at 339KB is smaller than the FontAwesome
     * solid face it replaces while carrying about 2200 glyphs instead of that face's subset.
     * The current Material Symbols release was the other candidate and was rejected on size:
     * its variable font is 10.6MB, and subsetting it would put a build-time tool between the
     * icon list and the APK.
     */
    public static final String ICON_FONT_ASSET = "MaterialIconsOutlined-Regular.otf";

    /**
     * Bounds for the glyph's auto-sized text, in sp.
     *
     * The glyph used to be pinned at 48sp, a size that suits exactly one button size. Buttons
     * default to 72dp but are resizable, and an app icon scales with the button while a fixed
     * glyph does not: on a button enlarged to around 96dp the app icons drew at roughly 55dp
     * and the glyph beside them still drew its marks at about 32dp, which is the mismatch that
     * reads as bad alignment. Auto-sizing puts the two on the same footing at every size.
     *
     * No padding is applied to the glyph view, unlike the image view: a font glyph's em box
     * already carries ascender and descender slack, so insetting it as well would leave the
     * glyph visibly smaller than an app icon filling the same box.
     */
    private static final int GLYPH_MIN_SP = 8;
    private static final int GLYPH_MAX_SP = 200;

    /**
     * Icon inset as a fraction of the button's shorter edge, applied in onSizeChanged.
     *
     * A fraction rather than the fixed 8dp this used to be, because the buttons are resizable:
     * a constant inset means the icon keeps a constant margin while the button grows around it,
     * so the icon's share of the button rises with its size and swallows it. At the 96dp these
     * are resized to, the old constant left the app icon drawing at about 57dp of a 73dp slot.
     *
     * The glyph gets the smaller inset of the two. A Material icon is drawn on a 24dp grid with
     * a 20dp live area, so about a sixth of its em box is already margin; insetting it as much
     * as a bitmap that fills its own bounds would leave the two visibly different sizes.
     */
    private static final float ICON_INSET_FRACTION = 0.17f;
    private static final float GLYPH_INSET_FRACTION = 0.12f;

    /**
     * Interface name prefixes a WiFi hotspot comes up under. Vendors disagree: ap0 on MediaTek
     * BSPs, softap0 and swlan0 elsewhere, so the common ones are all listed. Any wlan
     * interface other than wlan0 is treated as an AP as well, which is handled in code rather
     * than here because it is an exclusion rather than a prefix.
     *
     * wlan0 is the station interface and is up whenever WiFi is on at all, so matching it
     * would report a hotspot permanently.
     */
    private static final String[] AP_IFACE_PREFIXES = {"ap", "softap", "swlan"};
    private static final String STATION_IFACE = "wlan0";

    /**
     * Loaded once for the process. createFromAsset parses a 400KB face, and with the defaults
     * now coming from the font rather than from framework drawables, doing that per button
     * would put a pile of font loads back into startup right after the icon loads came out.
     */
    private static Typeface iconFont;

    /**
     * Whether the icon font actually contains a glyph for this string.
     *
     * Paint.hasGlyph arrived in API 23. Below that the answer is assumed to be yes: the check
     * exists to retire icons saved against the previous font, and a device old enough to miss
     * the API is one where a wrong icon is a better outcome than dropping every custom one.
     */
    private static boolean hasGlyph(Context ctx, String glyph) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        android.graphics.Paint paint = new android.graphics.Paint();
        paint.setTypeface(iconFont(ctx));
        return paint.hasGlyph(glyph);
    }

    public static synchronized Typeface iconFont(Context ctx) {
        if (iconFont == null) {
            iconFont = Typeface.createFromAsset(ctx.getAssets(), ICON_FONT_ASSET);
        }
        return iconFont;
    }

    /**
     * Default glyph per type, taken from the same font the picker offers, so an untouched
     * button already looks like a customised one instead of like a 2011 framework icon.
     * TYPE_APP has no entry: its default is the application's own icon.
     */
    private static String defaultGlyph(String type) {
        switch (type) {
            case TYPE_BLUETOOTH: return glyph(0xe1a7);      // bluetooth
            case TYPE_WIFI: return glyph(0xe63e);           // wifi
            case TYPE_MOBILE_DATA: return glyph(0xe202);    // signal_cellular_alt
            case TYPE_HOTSPOT: return glyph(0xe1e2);        // wifi_tethering
            case TYPE_REMOTE: return glyph(0xe8c7);         // settings_remote
            case TYPE_ALL_METRICS: return glyph(0xe9e4);    // speed
            case TYPE_VOICE: return glyph(0xe029);          // mic
            case TYPE_REBOOT: return glyph(0xf053);         // restart_alt
            case TYPE_EVENT_LOG: return glyph(0xe0ee);      // list_alt
            case TYPE_LOGCAT: return glyph(0xe6b8);         // ios_share
            case TYPE_LOG_DRIVE: return glyph(0xe2c3);      // cloud_upload
            case TYPE_ACCESSIBILITY: return glyph(0xe92c);  // accessibility_new
            default: return null;
        }
    }

    /**
     * Codepoints are written as hex rather than as string escapes so the source stays plain
     * ASCII: a private use area glyph pasted in literally depends on the file's encoding
     * surviving every tool that touches it, and this does not.
     */
    private static String glyph(int codePoint) {
        return new String(Character.toChars(codePoint));
    }

    private final String type;
    private final String extra;
    private final ImageView iconView;
    private final TextView labelView;
    private TextView faIconView;
    private String customIcon = null;
    private android.graphics.drawable.Drawable defaultBg;
    private BroadcastReceiver stateReceiver;
    private ContentObserver a11yObserver;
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
        // Without this a label wider than the button is hard-clipped at both ends, because the
        // text is centred: an app name long enough to overflow lost characters from both sides
        // and read as though it were sitting off-centre.
        labelView.setEllipsize(android.text.TextUtils.TruncateAt.END);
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

    /**
     * Shows or hides the label under the icon.
     *
     * GONE rather than INVISIBLE, so the row the label occupied is returned to the icon: the
     * icon view carries the layout weight, so removing the label from the layout lets it take
     * the freed height and the icon grows instead of leaving a gap. Hiding a label therefore
     * makes the icon slightly larger, which is the point of turning it off on a small button.
     */
    public void setShowLabel(boolean show) {
        labelView.setVisibility(show ? VISIBLE : GONE);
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
        // A saved icon from before the font changed is a FontAwesome codepoint in the private
        // use area, which the Material face either does not have or fills with something
        // unrelated. Dropping the unknown ones falls back to this type's own default glyph,
        // which is a recognisable icon rather than a tofu box, and needs no migration pass
        // over the stored shortcuts.
        if (unicode != null && !unicode.isEmpty() && !hasGlyph(getContext(), unicode)) {
            unicode = null;
        }
        this.customIcon = unicode;
        if (unicode != null && !unicode.isEmpty()) {
            showGlyph(unicode);
            return;
        }
        // Reset. An app button returns to the application's own icon; every other type has a
        // default glyph, so clearing a custom icon must not leave a blank button behind.
        if (TYPE_APP.equals(type)) {
            if (faIconView != null) faIconView.setVisibility(GONE);
            iconView.setVisibility(VISIBLE);
            setupAppIcon(getContext());
        } else {
            showGlyph(defaultGlyph(type));
        }
    }

    /** Draws a glyph from the icon font in place of the image view. */
    private void showGlyph(String text) {
        if (text == null) return;
        iconView.setVisibility(GONE);
        if (faIconView == null) {
            // AppCompatTextView, not TextView: auto-sizing is a platform feature from API 26,
            // and below that only the AppCompat widget backports it. minSdk here is 21.
            faIconView = new androidx.appcompat.widget.AppCompatTextView(getContext());
            faIconView.setTextColor(Color.WHITE);
            faIconView.setGravity(Gravity.CENTER);
            faIconView.setTypeface(iconFont(getContext()));
            faIconView.setIncludeFontPadding(false);
            LayoutParams faLp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
            faLp.gravity = Gravity.CENTER;
            faIconView.setLayoutParams(faLp);
            // Replaces the fixed text size, which auto-sizing would ignore anyway. Granularity
            // of 1sp rather than the default step, because the slot is only a few tens of dp
            // tall and a coarse step visibly under-fills it.
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    faIconView, GLYPH_MIN_SP, GLYPH_MAX_SP, 1, TypedValue.COMPLEX_UNIT_SP);
            addView(faIconView, 0);
        }
        faIconView.setText(text);
        faIconView.setVisibility(VISIBLE);
        // The picker creates this view long after layout, so onSizeChanged will not fire again.
        applyIconInsets();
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
        } else if (TYPE_HOTSPOT.equals(type)) {
            // The hotspot is turned on from the settings screen this button opens, so without
            // a receiver the indicator would still show the state from whenever the home
            // screen was last built.
            stateReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    updateState();
                }
            };
            IntentFilter filter = new IntentFilter();
            // Both constants are @hide, and both are only strings; a receiver needs nothing
            // but the action name. They are protected system broadcasts, which is what exempts
            // this from the RECEIVER_EXPORTED flag that targeting API 34 otherwise requires.
            filter.addAction("android.net.wifi.WIFI_AP_STATE_CHANGED");
            filter.addAction("android.net.conn.TETHER_STATE_CHANGED");
            try {
                context.registerReceiver(stateReceiver, filter);
            } catch (Exception e) {
                // A ROM that does not treat these as protected would throw rather than just
                // never deliver. The button still works; it just stops updating by itself.
                stateReceiver = null;
            }
        } else if (TYPE_ACCESSIBILITY.equals(type)) {
            // No broadcast announces this one, and it is changed from outside the app
            // entirely, so the setting row is observed directly. Without it the button would
            // keep whatever state it read at construction until the launcher was recreated.
            // The main-looper handler matters: onChange arrives on a binder thread otherwise,
            // and updateState touches views.
            a11yObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    updateState();
                }
            };
            context.getContentResolver().registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                    false, a11yObserver);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        applyIconInsets();
    }

    /**
     * Scales both icon views' padding to the current button size.
     *
     * Cheap to call more than once: setPadding only requests another layout pass when the value
     * actually changes, and at a stable size the second pass computes the same number, so this
     * settles rather than looping.
     */
    private void applyIconInsets() {
        int size = Math.min(getWidth(), getHeight());
        if (size <= 0) return;  // Not laid out yet; onSizeChanged will call back.
        int imagePad = Math.round(size * ICON_INSET_FRACTION);
        if (iconView.getPaddingLeft() != imagePad) {
            iconView.setPadding(imagePad, imagePad, imagePad, imagePad);
        }
        if (faIconView != null) {
            int glyphPad = Math.round(size * GLYPH_INSET_FRACTION);
            if (faIconView.getPaddingLeft() != glyphPad) {
                faIconView.setPadding(glyphPad, glyphPad, glyphPad, glyphPad);
            }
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
        if (a11yObserver != null) {
            getContext().getContentResolver().unregisterContentObserver(a11yObserver);
            a11yObserver = null;
        }
    }

    public void updateState() {
        Context ctx = getContext();
        switch (type) {
            case TYPE_BLUETOOTH:
                BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
                boolean btOn = bt != null && bt.isEnabled();
                labelView.setText(btOn ? "BT On" : "BT Off");
                setAlpha(btOn ? 1f : 0.5f);
                break;
            case TYPE_WIFI:
                WifiManager wifi = (WifiManager) ctx.getApplicationContext()
                        .getSystemService(Context.WIFI_SERVICE);
                boolean wifiOn = wifi != null && wifi.isWifiEnabled();
                labelView.setText(wifiOn ? "WiFi On" : "WiFi Off");
                setAlpha(wifiOn ? 1f : 0.5f);
                break;
            case TYPE_MOBILE_DATA:
                labelView.setText("Data");
                setAlpha(isMobileDataEnabled(ctx) ? 1f : 0.5f);
                break;
            case TYPE_HOTSPOT:
                labelView.setText("Hotspot");
                // Real state, in place of the constant 0.7f that dimmed this button
                // permanently and so said nothing about whether the hotspot was up.
                setAlpha(isHotspotActive() ? 1f : 0.5f);
                break;
            case TYPE_APP:
                setupAppIcon(ctx);
                break;
            case TYPE_REMOTE:
                setupRemoteIcon();
                break;
            case TYPE_ALL_METRICS:
                labelView.setText("Metrics");
                break;
            case TYPE_VOICE:
                labelView.setText("Voice");
                break;
            case TYPE_REBOOT:
                labelView.setText("Reboot");
                break;
            case TYPE_EVENT_LOG:
                labelView.setText("Log");
                break;
            case TYPE_LOGCAT:
                labelView.setText("Logcat");
                break;
            case TYPE_LOG_DRIVE:
                labelView.setText("To Drive");
                break;
            case TYPE_ACCESSIBILITY:
                labelView.setText("Access.");
                setAlpha(isVoiceKeyServiceEnabled(ctx) ? 1f : 0.5f);
                break;
        }
        // Anything without a custom icon gets its type's default glyph. TYPE_APP is excluded:
        // setupAppIcon has already put the application's own icon in the image view.
        if (!TYPE_APP.equals(type) && (customIcon == null || customIcon.isEmpty())) {
            showGlyph(defaultGlyph(type));
        }
    }

    /**
     * Whether this app's accessibility service is in the enabled list. Shown by dimming the
     * button, in the same way the radio shortcuts show their own state: the service is what
     * lets the launcher see keys the platform would otherwise consume, and it is switched off
     * by any reinstall that drops the package, which is easy to miss.
     */
    private boolean isVoiceKeyServiceEnabled(Context ctx) {
        String enabled = Settings.Secure.getString(ctx.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null || enabled.isEmpty()) return false;
        String target = ctx.getPackageName() + "/"
                + pl.net.xtech.launcher.service.VoiceKeyService.class.getName();
        for (String entry : enabled.split(":")) {
            if (entry.equalsIgnoreCase(target)) return true;
        }
        return false;
    }

    private void setupAppIcon(Context ctx) {
        if (extra == null || extra.isEmpty()) {
            labelView.setText("App");
            return;
        }
        // Through the cache rather than PackageManager directly: loading an icon means
        // opening the other app's APK and decoding a drawable out of it, and doing that for
        // every shortcut was the largest single cost in startup. A memory hit lands in this
        // frame; anything else arrives shortly after, so the label stands in meanwhile.
        labelView.setText(extra);
        IconCache.load(ctx, extra, (icon, label) -> {
            iconView.setColorFilter(null);
            iconView.setImageBitmap(icon);
            labelView.setText(label);
        });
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
                // Dialog on the launcher, so the home screen stays in the foreground.
                if (ctx instanceof pl.net.xtech.launcher.HomeActivity) {
                    pl.net.xtech.launcher.metric.EventLogDialog.show(ctx);
                }
                break;
            case TYPE_LOGCAT:
                // Reads logcat on a background thread, then copies and offers the share
                // chooser. Unlike the event log this does leave the home screen while the
                // chooser is up, which is why the clipboard is filled first.
                pl.net.xtech.launcher.metric.LogExport.copyAndShare(ctx);
                break;
            case TYPE_LOG_DRIVE:
                // Writes both logs as timestamped files and hands them to Drive, which is the
                // one route off this device that needs neither a cable nor an app that can
                // display a megabyte of pasted text.
                pl.net.xtech.launcher.metric.LogExport.saveAndShareFiles(ctx);
                break;
            case TYPE_ACCESSIBILITY:
                openAccessibilitySettings(ctx);
                break;
        }
    }

    /**
     * ENABLED_ACCESSIBILITY_SERVICES is a Settings.Secure key, so no app short of a
     * platform-signed one can flip it. The most this button can do is land the user on the
     * screen where they can, which is why it opens settings rather than toggling.
     */
    private void openAccessibilitySettings(Context ctx) {
        try {
            ctx.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Toast.makeText(ctx, "Cannot open accessibility settings",
                    Toast.LENGTH_SHORT).show();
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

    /**
     * Opens the tethering screen, as close to the switch as the platform allows.
     *
     * Not a toggle, because an unprivileged app cannot start tethering on API 34:
     * ConnectivityManager.startTethering and TetheringManager are both @SystemApi and behind
     * the non-SDK blocklist, and the permission that would authorise them is
     * signature|privileged. Reflection at them fails on a normally installed app, so there is
     * nothing here pretending otherwise.
     *
     * The previous version opened the WiFi panel on Android 10 and up, which is the wrong
     * screen: that panel lists networks to join and carries no hotspot control at all.
     */
    private void toggleHotspot(Context ctx) {
        // TETHER_SETTINGS is @hide as a Settings constant, but an action is only a string and
        // AOSP's Settings declares a filter for it. The explicit components behind it cover
        // ROMs that do not, and the wireless page is the last resort.
        Intent[] candidates = {
                new Intent("android.settings.TETHER_SETTINGS"),
                new Intent(Intent.ACTION_MAIN).setClassName("com.android.settings",
                        "com.android.settings.TetherSettings"),
                new Intent(Intent.ACTION_MAIN).setClassName("com.android.settings",
                        "com.android.settings.Settings$TetherSettingsActivity"),
                new Intent(Settings.ACTION_WIRELESS_SETTINGS),
        };
        for (Intent intent : candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (intent.resolveActivity(ctx.getPackageManager()) == null) continue;
            try {
                ctx.startActivity(intent);
                return;
            } catch (Exception ignored) {
                // Resolved but refused to start; try the next one rather than dead-ending.
            }
        }
        Toast.makeText(ctx, "No tethering settings screen found", Toast.LENGTH_SHORT).show();
    }

    /**
     * Whether a WiFi hotspot is up, inferred from the network interfaces.
     *
     * There is no permission-free API for the tethering state -- getWifiApState and
     * getTetheredIfaces are both hidden -- but a hotspot has to bring up an interface and give
     * it an address, and enumerating interfaces needs no permission on any API level. So the
     * state is read from the side effect rather than from the API that is closed off.
     */
    private static boolean isHotspotActive() {
        try {
            java.util.Enumeration<NetworkInterface> ifaces =
                    NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return false;
            while (ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                String name = iface.getName();
                if (name == null || !iface.isUp()) continue;
                if (isApInterface(name)) return true;
            }
        } catch (Exception e) {
            // getNetworkInterfaces throws SocketException on some ROMs. An unknown state is
            // reported as off: a button that reads "off" while the hotspot is on is a smaller
            // problem than one that crashes the home screen.
        }
        return false;
    }

    /**
     * Whether an interface name is a WiFi AP rather than something else in the WiFi family.
     *
     * The numeric suffix is the point. This runs on a MediaTek BSP, where apcli0 is the
     * AP-client interface used in repeater mode: a bare "ap" prefix match would take that for
     * a live hotspot and leave the button reading on permanently. Requiring digits after the
     * prefix accepts ap0 and rejects apcli0.
     */
    private static boolean isApInterface(String name) {
        if (name.startsWith("wlan")) {
            // wlan0 is the station interface; any other numbered wlan is an AP.
            return isDigitsFrom(name, 4) && !name.equals(STATION_IFACE);
        }
        for (String prefix : AP_IFACE_PREFIXES) {
            if (name.startsWith(prefix) && isDigitsFrom(name, prefix.length())) return true;
        }
        return false;
    }

    /** True when everything from the given index to the end is a digit, and there is something. */
    private static boolean isDigitsFrom(String s, int from) {
        if (from >= s.length()) return false;
        for (int i = from; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        }
        return true;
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
                // Cached by now, since this button already drew the same icon, so the splash
                // goes up in this frame rather than after another trip through the APK.
                IconCache.load(ctx, extra, (icon, label) ->
                        ((pl.net.xtech.launcher.HomeActivity) ctx).showAppSplash(
                                new android.graphics.drawable.BitmapDrawable(
                                        ctx.getResources(), icon)));
            }
            ctx.startActivity(launch);
        } else {
            Toast.makeText(ctx, "App not found", Toast.LENGTH_SHORT).show();
        }
    }

    private void setupRemoteIcon() {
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
                    case "ble":
                        // Reports refusal rather than falling through to the "Sent" toast
                        // below: an unconnected sensor is the normal state when the vehicle is
                        // off, and a button that always claims success is worse than useless.
                        boolean queued = pl.net.xtech.launcher.ble.BleSerialClient.get(ctx)
                                .send(body);
                        post(() -> Toast.makeText(ctx,
                                queued ? "Sent over BLE" : "BLE device not connected",
                                Toast.LENGTH_SHORT).show());
                        return;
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
