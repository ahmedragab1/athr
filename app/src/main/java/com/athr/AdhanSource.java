package com.athr;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaPlayer;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything the adhan picker can offer: the one recording that ships inside the app, the
 * catalog of recordings that can be downloaded, and any file the user drops into the app's
 * own adhan folder.
 *
 * <p>The app bundles exactly one recording. The rest are the property of their owners and are
 * fetched only when the user asks for one, then kept on the phone so a prayer never depends on
 * the network.
 */
final class AdhanSource {

    private static final String TAG = "Athr";

    /** The asset folder that holds the bundled recording and the catalog. */
    static final String ASSET_DIR = "adhan";
    private static final String CATALOG = "adhan/catalog.json";

    /** A catalog entry: the same shape as one row of catalog.json. */
    static final class Entry {
        String id;
        String name;
        String url;
        int seconds;
        long bytes;
        boolean embedded;
        String asset;
    }

    private static List<Entry> catalogCache;

    final String key;
    final String name;
    final String url;
    final int seconds;
    final long bytes;
    final boolean embedded;
    /** The downloaded copy, or a file from the user's own folder. Null for the bundled one. */
    final File file;
    /** The asset path of the bundled recording. Null for everything else. */
    final String asset;
    /** The resource of the default adhan that ships in the APK, or 0. */
    final int rawRes;

    private AdhanSource(String key, String name, String url, int seconds, long bytes,
                        boolean embedded, File file, String asset, int rawRes) {
        this.key = key;
        this.name = name;
        this.url = url;
        this.seconds = seconds;
        this.bytes = bytes;
        this.embedded = embedded;
        this.file = file;
        this.asset = asset;
        this.rawRes = rawRes;
    }

    /**
     * The adhan that ships with the app. It is what sounds when the switch is on and nothing
     * has been chosen or downloaded, so the feature works on a fresh install.
     */
    static AdhanSource bundled(Context context) {
        return new AdhanSource(KEY_DEFAULT, "إسلام صبحي — الأذان الافتراضي", "", 173, 1403421L,
                true, null, null, R.raw.adhan_default);
    }

    /** The key the default adhan is stored under. */
    static final String KEY_DEFAULT = "default:adhan_default";

    /** True when this can be played right now, without a download. */
    boolean ready() {
        if (rawRes != 0 || embedded) {
            return true;
        }
        return file != null && file.isFile() && file.length() > 0;
    }

    /** True when the picker should offer to fetch it. */
    boolean downloadable() {
        return !embedded && url != null && !url.isEmpty() && !ready();
    }

    // ------------------------------------------------------------------ catalog

    /** The published catalog, read once from the assets. */
    static List<Entry> catalog(Context context) {
        if (catalogCache != null) {
            return catalogCache;
        }
        List<Entry> entries = new ArrayList<>();
        try (InputStream in = context.getAssets().open(CATALOG)) {
            byte[] body = new byte[in.available()];
            int read = 0;
            while (read < body.length) {
                int step = in.read(body, read, body.length - read);
                if (step <= 0) {
                    break;
                }
                read += step;
            }
            JSONArray array = new JSONArray(new String(body, "UTF-8"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject row = array.optJSONObject(i);
                if (row == null) {
                    continue;
                }
                Entry entry = new Entry();
                entry.id = row.optString("id");
                entry.name = row.optString("name");
                entry.url = row.optString("url");
                entry.seconds = row.optInt("seconds");
                entry.bytes = row.optLong("bytes");
                entry.embedded = row.optBoolean("embedded");
                entry.asset = row.optString("asset");
                if (!entry.id.isEmpty() && !entry.name.isEmpty()) {
                    entries.add(entry);
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "adhan catalog unreadable: " + e);
        }
        catalogCache = entries;
        return entries;
    }

    /** Where downloaded recordings are kept, inside the app and out of everyone else's reach. */
    static File cacheDir(Context context) {
        File dir = new File(context.getFilesDir(), "adhan");
        if (!dir.exists() && !dir.mkdirs()) {
            Log.d(TAG, "adhan cache folder not created");
        }
        return dir;
    }

    static File cachedFile(Context context, Entry entry) {
        return new File(cacheDir(context), entry.id + ".mp3");
    }

    // ------------------------------------------------------------------ sources

    /** One catalog entry as a pickable source. */
    static AdhanSource fromEntry(Context context, Entry entry) {
        if (entry.embedded) {
            String path = entry.asset == null || entry.asset.isEmpty()
                    ? ASSET_DIR + "/" + entry.id + ".mp3" : entry.asset;
            return new AdhanSource("asset:" + path, entry.name, entry.url, entry.seconds,
                    entry.bytes, true, null, path, 0);
        }
        return new AdhanSource("lib:" + entry.id, entry.name, entry.url, entry.seconds,
                entry.bytes, false, cachedFile(context, entry), null, 0);
    }

    /** A recording the user put in the app's own folder. */
    static AdhanSource fromFile(File file) {
        return new AdhanSource("user:" + file.getName(), file.getName(), "", 0, file.length(),
                false, file, null, 0);
    }

    /**
     * Everything the picker lists, in the order it should be read: the bundled recording, then
     * the catalog, then the user's own files. A downloaded entry is still the same row it was
     * before the download, so it keeps its place in the list.
     */
    static List<AdhanSource> all(Context context) {
        List<AdhanSource> sources = new ArrayList<>();
        sources.add(bundled(context));
        for (Entry entry : catalog(context)) {
            sources.add(fromEntry(context, entry));
        }
        for (File file : AdhanPrefs.recordings(context)) {
            sources.add(fromFile(file));
        }
        return sources;
    }

    /** The source a stored key points at, or null when it is gone. */
    static AdhanSource resolve(Context context, String key) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        if (KEY_DEFAULT.equals(key)) {
            return bundled(context);
        }
        if (key.startsWith("asset:")) {
            for (Entry entry : catalog(context)) {
                if (entry.embedded) {
                    AdhanSource source = fromEntry(context, entry);
                    if (source.key.equals(key)) {
                        return source;
                    }
                }
            }
            return null;
        }
        if (key.startsWith("lib:")) {
            String id = key.substring(4);
            for (Entry entry : catalog(context)) {
                if (entry.id.equals(id)) {
                    AdhanSource source = fromEntry(context, entry);
                    return source.ready() ? source : null;
                }
            }
            return null;
        }
        String name = key.startsWith("user:") ? key.substring(5) : key;
        for (File file : AdhanPrefs.recordings(context)) {
            if (file.getName().equals(name)) {
                return fromFile(file);
            }
        }
        return null;
    }

    /** The first thing that can actually play, for a prayer nobody has chosen for yet. */
    static AdhanSource firstReady(Context context) {
        for (AdhanSource source : all(context)) {
            if (source.ready()) {
                return source;
            }
        }
        return null;
    }

    /** Hands one source to a player: a file when there is one, the bundled asset otherwise. */
    static void applyTo(MediaPlayer player, Context context, AdhanSource source)
            throws IOException {
        if (source.rawRes != 0) {
            player.setDataSource(context, Uri.parse(
                    "android.resource://" + context.getPackageName() + "/" + source.rawRes));
            return;
        }
        if (source.file != null && source.file.isFile()) {
            player.setDataSource(source.file.getAbsolutePath());
            return;
        }
        if (source.asset == null) {
            throw new IOException("لا ملف");
        }
        try (AssetFileDescriptor descriptor = context.getAssets().openFd(source.asset)) {
            player.setDataSource(descriptor.getFileDescriptor(), descriptor.getStartOffset(),
                    descriptor.getLength());
        } catch (IOException compressed) {
            // An asset the packager compressed cannot be seeked; copy it out once and play that.
            player.setDataSource(copyAsset(context, source.asset).getAbsolutePath());
        }
    }

    /** Writes a bundled asset to the cache and returns the file, for players that need a path. */
    static File copyAsset(Context context, String asset) throws IOException {
        File target = new File(context.getCacheDir(), new File(asset).getName());
        if (target.isFile() && target.length() > 0) {
            return target;
        }
        File temp = new File(target.getParentFile(), target.getName() + ".part");
        try (InputStream in = context.getAssets().open(asset);
             OutputStream out = new FileOutputStream(temp)) {
            byte[] buffer = new byte[16384];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        if (!temp.renameTo(target)) {
            throw new IOException("تعذّر نسخ الملف");
        }
        return target;
    }
}
