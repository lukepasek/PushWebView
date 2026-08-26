package pl.net.xtech.launcher.widget;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * App icons and labels, cached in memory and on disk.
 *
 * PackageManager.getApplicationIcon has to open the other app's APK and decode a drawable out
 * of it, and getApplicationInfo is a binder round trip on top; doing both for every shortcut
 * on every launch was the single most expensive part of startup. Two tiers fix two different
 * restarts: the static maps outlive an activity recreation, since the process survives those,
 * and the PNGs under filesDir outlive the process and the device.
 *
 * Nothing on the fast path touches PackageManager, which is the point. That leaves the cache
 * to be invalidated from outside, by whoever is listening for package changes.
 */
public final class IconCache {

    public interface Callback {
        void onLoaded(Bitmap icon, String label);
    }

    /**
     * Stored edge length. Shortcut buttons are around 72dp, so this holds up on a high
     * density screen without keeping a full adaptive icon's worth of pixels per app.
     */
    private static final int ICON_PX = 192;
    private static final String DIR = "icons";
    private static final String LABEL_PREFS = "icon_labels";
    private static final String TAG = "IconCache";
    /** Distinguishes the background-free entry from the plain one, in memory and on disk. */
    private static final String FOREGROUND_SUFFIX = "-fg";
    /**
     * Margin left on each side of the foreground variant, as a fraction of the canvas. An
     * adaptive icon's foreground layer already carries bleed around its safe zone, so this is
     * on top of that: together they render the glyph at roughly half the box it is drawn into,
     * which is the point of the variant.
     */
    private static final float FOREGROUND_INSET = 0.15f;

    private static final Map<String, Bitmap> memoryIcons = new HashMap<>();
    private static final Map<String, String> memoryLabels = new HashMap<>();

    private static final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "icon-cache");
        t.setDaemon(true);
        return t;
    });
    private static final Handler main = new Handler(Looper.getMainLooper());

    private IconCache() {
    }

    /**
     * Delivers the icon and label, synchronously when they are already in memory.
     *
     * The synchronous path matters: it is what makes a relaunch inside a surviving process
     * paint its shortcuts in the first frame instead of filling them in afterwards. Any other
     * path answers on the main thread later, so a caller must tolerate a blank icon briefly.
     */
    public static void load(Context ctx, String pkg, Callback cb) {
        load(ctx, pkg, false, cb);
    }

    /**
     * The icon without its background layer, inset so it reads as a glyph rather than as a
     * full app icon. An adaptive icon is two layers and the background is the coloured slab
     * behind it, so dropping it leaves only the artwork.
     *
     * Cached separately from the plain variant. The background cannot be removed after the
     * fact: the plain entry is already flattened into a single bitmap with the slab drawn in.
     */
    public static void loadForeground(Context ctx, String pkg, Callback cb) {
        load(ctx, pkg, true, cb);
    }

    private static void load(Context ctx, String pkg, boolean foregroundOnly, Callback cb) {
        if (pkg == null || pkg.isEmpty()) return;
        String key = foregroundOnly ? pkg + FOREGROUND_SUFFIX : pkg;
        Bitmap icon;
        String label;
        synchronized (IconCache.class) {
            icon = memoryIcons.get(key);
            label = memoryLabels.get(pkg);
        }
        if (icon != null && label != null) {
            cb.onLoaded(icon, label);
            return;
        }
        Context app = ctx.getApplicationContext();
        io.execute(() -> {
            Bitmap loaded = readFromDisk(app, key);
            String name = app.getSharedPreferences(LABEL_PREFS, Context.MODE_PRIVATE)
                    .getString(pkg, null);
            if (loaded == null || name == null) {
                Object[] fresh = readFromPackageManager(app, pkg, foregroundOnly);
                if (fresh == null) return;
                loaded = (Bitmap) fresh[0];
                name = (String) fresh[1];
                writeToDisk(app, key, pkg, loaded, name);
            }
            final Bitmap result = loaded;
            final String resultName = name;
            synchronized (IconCache.class) {
                memoryIcons.put(key, result);
                memoryLabels.put(pkg, resultName);
            }
            main.post(() -> cb.onLoaded(result, resultName));
        });
    }

    /** Drops a package from every tier, for when it is installed, updated or removed. */
    public static void invalidate(Context ctx, String pkg) {
        if (pkg == null) return;
        synchronized (IconCache.class) {
            memoryIcons.remove(pkg);
            memoryIcons.remove(pkg + FOREGROUND_SUFFIX);
            memoryLabels.remove(pkg);
        }
        Context app = ctx.getApplicationContext();
        io.execute(() -> {
            // Both variants: an app update changes its icon, whichever form is cached.
            for (String key : new String[]{pkg, pkg + FOREGROUND_SUFFIX}) {
                File f = fileFor(app, key);
                if (f.exists() && !f.delete()) Log.w(TAG, "could not delete " + f);
            }
            app.getSharedPreferences(LABEL_PREFS, Context.MODE_PRIVATE)
                    .edit().remove(pkg).apply();
        });
    }

    private static Bitmap readFromDisk(Context ctx, String key) {
        File f = fileFor(ctx, key);
        if (!f.exists()) return null;
        return BitmapFactory.decodeFile(f.getAbsolutePath());
    }

    /** Returns {Bitmap, String} or null when the package is gone. */
    private static Object[] readFromPackageManager(Context ctx, String pkg,
            boolean foregroundOnly) {
        PackageManager pm = ctx.getPackageManager();
        try {
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            Bitmap bitmap = toBitmap(pm.getApplicationIcon(info), foregroundOnly);
            if (bitmap == null) return null;
            return new Object[]{bitmap, pm.getApplicationLabel(info).toString()};
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private static void writeToDisk(Context ctx, String key, String pkg, Bitmap icon,
            String label) {
        File dir = new File(ctx.getFilesDir(), DIR);
        if (!dir.exists() && !dir.mkdirs()) return;
        try (FileOutputStream out = new FileOutputStream(fileFor(ctx, key))) {
            icon.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (IOException e) {
            Log.w(TAG, "could not cache icon for " + key, e);
            return;
        }
        // Keyed on the package, not the variant: the label is the same either way.
        SharedPreferences prefs = ctx.getSharedPreferences(LABEL_PREFS, Context.MODE_PRIVATE);
        prefs.edit().putString(pkg, label).apply();
    }

    private static File fileFor(Context ctx, String key) {
        // A package name needs no escaping to be a file name, and the extension keeps the
        // directory legible when looking at it over adb.
        return new File(new File(ctx.getFilesDir(), DIR), key + ".png");
    }

    private static Bitmap toBitmap(Drawable drawable, boolean foregroundOnly) {
        if (drawable == null) return null;
        if (foregroundOnly) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Drawable foreground = Api26.foregroundOf(drawable);
                if (foreground != null) drawable = foreground;
            }
            return rasterise(drawable, FOREGROUND_INSET);
        }
        // A plain BitmapDrawable can be stored as it is, provided it is not larger than the
        // size everything else is normalised to.
        if (drawable instanceof BitmapDrawable) {
            Bitmap existing = ((BitmapDrawable) drawable).getBitmap();
            if (existing != null && existing.getWidth() <= ICON_PX
                    && existing.getHeight() <= ICON_PX) {
                return existing;
            }
        }
        return rasterise(drawable, 0f);
    }

    /** Draws into a fixed square, leaving a transparent margin of the given fraction. */
    private static Bitmap rasterise(Drawable drawable, float inset) {
        Bitmap out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        int margin = (int) (ICON_PX * inset);
        drawable.setBounds(margin, margin, ICON_PX - margin, ICON_PX - margin);
        drawable.draw(canvas);
        return out;
    }

    /** Isolates the reference to AdaptiveIconDrawable, which arrived in API 26. */
    private static final class Api26 {
        static Drawable foregroundOf(Drawable drawable) {
            if (drawable instanceof android.graphics.drawable.AdaptiveIconDrawable) {
                return ((android.graphics.drawable.AdaptiveIconDrawable) drawable)
                        .getForeground();
            }
            return null;
        }
    }
}
