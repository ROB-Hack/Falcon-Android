package xyz.literaluu.falcon;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Starting Falcon with no account at all, the way Starling and PojavLauncher do it: on first run the app fetches
 * the vanilla client files itself from Mojang's public download endpoints, unpacks the game's assets out of the
 * client jar into the app's own storage, and starts the client offline with a local name.
 *
 * The folder picker stays, for a copy of the game he already has.
 */
public final class OfflineActivity extends Activity {
    /** What the title screen cannot do without; the same list the client checks (src/assets/asset_locator.cpp). */
    private static final String[] REQUIRED = {
        "minecraft/textures/gui/title/minecraft.png",
        "minecraft/textures/gui/title/edition.png",
        "minecraft/textures/gui/title/background/panorama_0.png",
        "minecraft/textures/gui/sprites/widget/button.png",
        "minecraft/textures/font/ascii.png",
        "minecraft/font/default.json",
        "minecraft/lang/en_us.json",
        "minecraft/texts/splashes.txt",
    };
    /** The Minecraft version Falcon's client is made for (launcher/src/app.hpp: gameVersion). */
    private static final String GAME_VERSION = "26.4";
    private static final String VERSION_MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    /** Falcon's own data tables: no Mojang content in it, and the singleplayer world cannot read without it. */
    private static final String TABLES_URL =
            "https://github.com/itarqos5/Falcon/releases/download/v1.2.0/falcon-data-26.3.zip";
    private static final int ASK_STORAGE = 1;
    private static final int ASK_GAME = 7;  // (the game's activity, so an instant return can be seen)
    private long gameStartedAt;

    private LauncherView view;
    private String stageState = "Working";
    private String stageText = "";
    private String progressLabel = "";
    private String progressDetail = "";
    private float fraction = -1f;
    private File assets;
    private volatile boolean busy;
    /** A scripted run (an emulator check): go straight into the game once everything is in place. */
    private boolean autoplay;
    /** Where the assets came from, shown with "Ready" (the download, a jar, an asset index). */
    private String source = "";
    /** The versions found in a folder he picked, when none of them is the one this build expects. */
    private List<String> versionFound;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        view = new LauncherView(this);
        view.setActions(new LauncherView.Actions() {
            @Override public void onPlay() { play(); }
            @Override public void onPrimary() { download(); }
            @Override public void onSecondary() { pickFolder(); }
            @Override public void onMenu() { view.toggleMenu(); }
            @Override public void onMenuItem(int index) {
                view.toggleMenu();
                if (index == 0) openSettings();
                else if (index == 1) pickFolder();
                else if (index == 2) download();
                else if (index == 3) downloadMusic();
            }
            @Override public void onSettingsChanged(String key, int value) {
                if ("scale".equals(key)) {  // the launcher's own scale lives with the launcher, not in the game's options
                    getSharedPreferences("falcon", MODE_PRIVATE).edit().putInt("uiScale", value).apply();
                    return;
                }
                writeOption(key, value);
            }
            @Override public void onPickFolder() { pickFolder(); }
            @Override public void onMusic(boolean on) {
                getSharedPreferences("falcon", MODE_PRIVATE).edit().putBoolean("wantMusic", on).apply();
                if (on && !soundsReady(true)) downloadMusic();
            }
            @Override public void onOpenFolder(String which) { openFolder(which); }
            @Override public void onPageChanged(int page) {
                if (page == 4) openSettings();
                else if (page == 5) refreshRenderMode();
                else if (page == 1) refreshMods();
                else if (page == 2) view.setShaderStatus(shaderNote());
                else if (page == 3) refreshLog();
                else if (page == 0) renderCurrent();
            }
            @Override public void onRenderMode(int mode) { setRenderMode(mode); }
        });
        setContentView(view);
        view.setCapabilities(getPackageName().endsWith(".zink"));  // (the test build can offer shader packs; the ordinary one cannot)
        view.setUserScale(getSharedPreferences("falcon", MODE_PRIVATE).getInt("uiScale", 100));
        view.setMusicWanted(getSharedPreferences("falcon", MODE_PRIVATE).getBoolean("wantMusic", false));
        view.setShaderStatus(shaderNote());  // (the test build can offer shader packs; the ordinary one cannot)

        // For a scripted run (an emulator check): --es assets <folder> runs the same resolution the picker does.
        autoplay = getIntent() != null && getIntent().getBooleanExtra("autoplay", false);
        final boolean autoDownload = getIntent() != null && getIntent().getBooleanExtra("download", false);
        // --es page render opens the Rendering mode page at once, so a screenshot check does not depend on tapping a tile.
        openRequestedPage(getIntent(), 800);
        String fromIntent = getIntent() != null ? getIntent().getStringExtra("assets") : null;
        if (fromIntent != null && !fromIntent.isEmpty()) {
            useFolder(new File(fromIntent));
            if (autoplay) {  // (a scripted run: go into the game by itself, since a drawn screen has no button to press)
                view.postDelayed(new Runnable() {
                    @Override public void run() { play(); }
                }, 1500);
            }
            return;
        }

        // Already downloaded on an earlier run?
        File downloaded = assetsDir();
        if (check(downloaded) == null) {
            source = soundsReady(false) ? "downloaded " + GAME_VERSION + ", sound effects" : "downloaded " + GAME_VERSION;
            accept(downloaded);
            return;
        }
        SharedPreferences prefs = getSharedPreferences("falcon", MODE_PRIVATE);
        String savedPath = prefs.getString("assets", "");
        if (!savedPath.isEmpty() && check(new File(savedPath)) == null) {
            accept(new File(savedPath));
            return;
        }
        if (autoDownload) {  // (a scripted run: press the red button for it)
            view.postDelayed(new Runnable() {
                @Override public void run() { download(); }
            }, 1200);
        }
        view.showEmpty("First run", "No game files yet.",
                "Falcon fetches the game from Mojang's own servers, once. No account, no sign-in. About 133 MB with the sound effects, and it needs that much free.",
                "Download the game files", "Choose a folder you already have");
    }

    /**
     * Falcon's own world data: registries plus the world presets the game-exact terrain generator is built from. Without the
     * presets the game still runs - it falls back to its simple built-in terrain - but the distant LODs have no generator to
     * read and never appear. So this is checked before a world is opened, and repaired if it is short.
     */
    /** Falcon's tables: the file the tables unpack writes first. */
    private static boolean tablesPresent(File data) {
        return new File(data, "registries.json").isFile();
    }

    /** The game's own data: the folder the client-file unpack writes, at the path the game opens. */
    private static boolean worldgenPresent(File data) {
        final File presets = new File(data, "data/minecraft/worldgen/world_preset");
        final String[] files = presets.list();
        return files != null && files.length > 0;
    }

    private boolean worldDataReady() {
        final File data = dataDir();
        return tablesPresent(data) && worldgenPresent(data);
    }

    /** What a first run writes: the client file, its unpacked assets, the data tables and the sound effects, with room to spare. */
    private static final long NEEDED_BYTES = 165L * 1024 * 1024;

    /**
     * The game's folder on the phone: Android/media/<package>, which the player can open in a file manager, drop a
     * shaderpacks folder into, or replace wholesale - instead of the app's private storage, which nothing can reach.
     * Falls back to the private folder when the shared one cannot be made (no "all files access" yet).
     */
    private File storageRoot() {
        final File media = new File(Environment.getExternalStorageDirectory(), "Android/media/" + getPackageName());
        if (media.isDirectory() || media.mkdirs()) return media;
        return getFilesDir();
    }

    /** The game's own folder (options, saves, shaderpacks, resourcepacks): always the shared one when it can be had. */
    private File gameDir() {
        final File folder = new File(storageRoot(), "game");
        if (!folder.isDirectory()) folder.mkdirs();
        // An install from before this change keeps its options and saves in the private folder: bring the small things over
        // once, so the player keeps his settings and worlds (the 133 MB of game files stay where they are, not copied).
        final File oldOptions = new File(getFilesDir(), "game/falcon_options.txt");
        final File newOptions = new File(folder, "falcon_options.txt");
        if (oldOptions.isFile() && !newOptions.isFile()) {
            try {
                copyFile(oldOptions, newOptions);
            } catch (Exception ignored) {
                // (the game then starts on its defaults: not worth failing a launch over)
            }
        }
        final File oldSaves = new File(getFilesDir(), "game/saves");
        final File newSaves = new File(folder, "saves");
        if (oldSaves.isDirectory() && !newSaves.isDirectory()) copyTree(oldSaves, newSaves);
        return folder;
    }

    /** The 133 MB of unpacked game files: the shared folder if it holds them, else the private one from an older install. */
    private File assetsDir() {
        final File shared = new File(storageRoot(), "game/assets");
        if (check(shared) == null) return shared;
        final File internal = new File(getFilesDir(), "game/assets");
        if (check(internal) == null) return internal;  // (already downloaded there: reuse it rather than fetch it again)
        return shared;
    }

    /** Where the jar, the markers and the tables sit: beside the assets. */
    private File assetsParent() { return assetsDir().getParentFile(); }

    /** Falcon's own world data (registries and presets). */
    private File dataDir() {
        final File shared = new File(storageRoot(), "data");
        if (new File(shared, "registries.json").isFile()) return shared;
        final File internal = new File(getFilesDir(), "data");
        if (new File(internal, "registries.json").isFile()) return internal;
        return shared;
    }

    private static void copyFile(File from, File to) throws IOException {
        final File folder = to.getParentFile();
        if (folder != null && !folder.isDirectory() && !folder.mkdirs()) throw new IOException("could not make " + folder);
        InputStream in = new java.io.FileInputStream(from);
        OutputStream out = new FileOutputStream(to);
        try {
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        } finally {
            in.close();
            out.close();
        }
    }

    private static void copyTree(File from, File to) {
        final File[] children = from.listFiles();
        if (children == null) return;
        if (!to.isDirectory() && !to.mkdirs()) return;
        for (File child : children) {
            final File target = new File(to, child.getName());
            if (child.isDirectory()) {
                copyTree(child, target);
            } else {
                try {
                    copyFile(child, target);
                } catch (Exception ignored) {
                    // (a file that cannot be brought over is left behind; the game makes it again if it needs it)
                }
            }
        }
    }

    private long freeBytes() {
        try {
            return new android.os.StatFs(storageRoot().getAbsolutePath()).getAvailableBytes();
        } catch (Exception e) {
            return -1;  // (no answer: the download is tried, and a full disk is still caught below)
        }
    }

    /**
     * Whether a failure was the phone having no room left. The errno text is not proof: an open() that fails because a
     * folder is missing can carry a stale "ENOSPC" (one phone reported 30 GB free beside it), so ENOSPC only counts when
     * the disk really is short.
     */
    private boolean outOfSpace(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            final String message = t.getMessage();
            if (message == null) continue;
            if (message.contains("No space left on device")) return true;
            if (message.contains("ENOSPC")) {
                final long free = freeBytes();
                return free >= 0 && free < NEEDED_BYTES;
            }
        }
        return false;
    }

    /** The sentence a player with a full phone needs: how much to free, in plain words. */
    private void showNoSpace() {
        final long free = Math.max(0, freeBytes());
        final long need = NEEDED_BYTES / (1024 * 1024);
        long short_ = Math.max(1, (NEEDED_BYTES - free) / (1024 * 1024));
        short_ = ((short_ + 9) / 10) * 10;  // (a round number to free, not 87)
        view.showError("No room", "Not enough space.",
                "What to do",
                "The game files need about " + need + " MB and this phone has " + (free / (1024 * 1024)) + " MB free. Free " + short_
                        + " MB, then press Try again. Or choose a folder that already holds the game files and nothing is downloaded.",
                "Try again", "Choose a folder instead");
    }

    /** A failure in words, without the exception's paths and Java class names, and with the room the disk really has. */
    private String plainReason(Throwable failure) {
        if (outOfSpace(failure)) return "This phone ran out of space.";
        final String message = failure.getMessage() != null ? failure.getMessage() : String.valueOf(failure);
        if (message.contains("Unable to resolve host") || message.contains("UnknownHost")) return "No internet connection.";
        if (message.contains("timed out") || message.contains("timeout")) return "The connection timed out.";
        if (message.contains("HTTP ")) return "Mojang's server answered: " + message + ".";
        final long free = freeBytes();
        return "The download did not finish (" + message + "). " + (free >= 0 ? "The phone has " + (free / (1024 * 1024)) + " MB free." : "");
    }

    // ---------------------------------------------------------------- the pre-game settings

    /** The game's own options file (key:value lines), wherever this build's game keeps it. */
    private File optionsFile() {
        final File game = gameDir();
        final File direct = new File(game, "falcon_options.txt");
        if (direct.isFile()) return direct;
        final File[] children = storageRoot().listFiles();
        if (children != null) {
            for (File child : children) {
                final File candidate = new File(child, "falcon_options.txt");
                if (candidate.isFile()) return candidate;
            }
        }
        return direct;
    }

    private java.util.LinkedHashMap<String, String> readOptions() {
        final java.util.LinkedHashMap<String, String> values = new java.util.LinkedHashMap<String, String>();
        final File file = optionsFile();
        if (!file.isFile()) return values;
        try {
            java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(file), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                final int colon = line.indexOf(':');
                if (colon > 0) values.put(line.substring(0, colon), line.substring(colon + 1));
            }
            reader.close();
        } catch (Exception ignored) {
            // (an unreadable file is the game's own defaults: the screen then shows them)
        }
        return values;
    }

    private static final int[] LOD_DISTANCES = {64, 96, 128, 192};
    private static final int[] LOD_REAL = {0, 16, 32, 48, 64};

    /** The nearest value this screen offers, so a setting from elsewhere lands on something a phone can actually draw. */
    private static int nearest(int[] values, int wanted) {
        int best = values[0];
        for (int value : values) if (Math.abs(value - wanted) < Math.abs(best - wanted)) best = value;
        return best;
    }

    private static int parseInt(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Writes one option, keeping every other line of the file exactly as the game left it. */
    private void writeOption(String key, int value) {
        final String name = "lods".equals(key) ? "lodsEnabled" : "distance".equals(key) ? "lodChunkRadius" : "lodRealRadius";
        final String text = "lods".equals(key) ? (value != 0 ? "true" : "false") : Integer.toString(value);
        final File file = optionsFile();
        final java.util.LinkedHashMap<String, String> values = readOptions();
        values.put(name, text);
        final StringBuilder out = new StringBuilder();
        for (java.util.Map.Entry<String, String> entry : values.entrySet()) out.append(entry.getKey()).append(':').append(entry.getValue()).append('\n');
        try {
            final File folder = file.getParentFile();
            if (folder != null && !folder.isDirectory() && !folder.mkdirs()) throw new IOException("could not make the folder " + folder.getAbsolutePath());
            final File temp = new File(file.getPath() + ".new");
            final FileOutputStream stream = new FileOutputStream(temp);
            stream.write(out.toString().getBytes("UTF-8"));
            stream.close();
            if (file.exists() && !file.delete()) throw new IOException("could not replace " + file.getAbsolutePath());
            if (!temp.renameTo(file)) throw new IOException("could not put the options file in place");
        } catch (Exception e) {
            view.showError("Settings", "That did not save.", "What happened", plainReason(e), "Try again", "Close");
        }
    }

    /** Puts the Play page back to what the phone is actually doing, instead of words saved from an earlier moment. */
    private void renderCurrent() {
        if (busy) {
            view.showWorking(stageState, stageText, progressLabel, progressDetail, fraction);
        } else if (assets != null) {
            accept(assets);
        }
    }

    private void openSettings() {
        refreshRenderMode();  // (the Settings tile shows the mode that is written now)
        final java.util.LinkedHashMap<String, String> values = readOptions();
        final boolean lods = !"false".equals(values.get("lodsEnabled"));
        final int writtenDistance = parseInt(values.get("lodChunkRadius"), 64);
        final int writtenReal = parseInt(values.get("lodRealRadius"), 0);
        final int distance = nearest(LOD_DISTANCES, writtenDistance);
        final int real = nearest(LOD_REAL, writtenReal);
        final boolean broughtBack = distance != writtenDistance || real != writtenReal;
        if (distance != writtenDistance) writeOption("distance", distance);
        if (real != writtenReal) writeOption("real", real);
        view.showSettings("Settings", "Before the world starts.",
                broughtBack
                        ? "The switches that decide how far the world is drawn. A reach beyond what the phone can hold was brought back to it; everything else is in the game's own Video Settings."
                        : "The switches that decide how far the world is drawn. Everything else is in the game's own Video Settings.",
                lods, distance, real);
    }

    /** The screen's one line of status: a stage with no bar, unless a download has numbers to show. */
    private void say(final String text) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                stageText = text;
                view.showWorking(stageState, stageText, progressLabel, progressDetail, fraction);
            }
        });
    }

    private void stage(final String state, final String headline, final String label, final String detail, final float value) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                stageState = state;
                stageText = headline;
                progressLabel = label;
                progressDetail = detail;
                fraction = value;
                view.showWorking(stageState, stageText, progressLabel, progressDetail, fraction);
            }
        });
    }

    private void status(final String text) { say(text); }

    // ---------------------------------------------------------------- downloading

    private void download() {
        if (busy) return;
        final long free = freeBytes();
        if (free >= 0 && free < NEEDED_BYTES) {  // (a full phone is not a download problem: say how much to free, do not start)
            showNoSpace();
            return;
        }
        busy = true;
        view.setBusy(true);
        new Thread(new Runnable() {
            @Override public void run() {
                String failure = null;
                try {
                    File game = assetsParent();
                    if (!game.isDirectory() && !game.mkdirs()) throw new IOException("could not make the folder " + game.getAbsolutePath());
                    File jar = new File(game, "client-" + GAME_VERSION + ".jar");
                    JSONObject version = fetchVersionJson();
                    JSONObject client = version.getJSONObject("downloads").getJSONObject("client");
                    String url = client.getString("url");
                    String sha1 = client.getString("sha1");
                    long size = client.getLong("size");

                    if (!jar.isFile() || !sha1(jar).equalsIgnoreCase(sha1)) {
                        status("Downloading the game's client file (" + (size / 1048576) + " MB)…");
                        downloadFile(url, jar, sha1, size);
                    }

                    File assetsDir = new File(game, "assets");
                    File marker = new File(game, "assets-" + sha1 + ".ok");
                    if (!marker.isFile() || check(assetsDir) != null) {
                        status("Unpacking the game's assets…");
                        final int written = extractAssets(jar, assetsDir);
                        marker.createNewFile();
                        source = "downloaded " + GAME_VERSION + ", " + written + " files";
                    } else {
                        source = "downloaded " + GAME_VERSION;
                    }

                    final File data = dataDir();
                    if (!worldDataReady()) ensureWorldData(jar, data, true);

                    // The sound effects are part of a normal first run: the game is silent without them.
                    if (!soundsReady(false)) {
                        status("Downloading the game's sound effects (about 90 MB)…");
                        downloadSounds(false, assetsDir);
                    }
                } catch (Exception e) {
                    failure = outOfSpace(e) ? "ENOSPC" : plainReason(e);
                }
                final String problem = failure;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        view.setBusy(false);
                        if (problem == null) {
                            accept(assetsDir());
                        } else if (problem.equals("ENOSPC")) {
                            showNoSpace();
                        } else {
                            view.showError("Not finished", "The download stopped.",
                                    "What happened", problem + " Press the button again: every file resumes where it stopped.",
                                    "Try again", "Choose a folder instead");
                        }
                    }
                });
            }
        }).start();
    }

    /** The version Falcon is made for, from Mojang's manifest. */
    private JSONObject fetchVersionJson() throws Exception {
        String manifest = readAll(VERSION_MANIFEST);
        org.json.JSONArray versions = new JSONObject(manifest).getJSONArray("versions");
        for (int i = 0; i < versions.length(); ++i) {
            JSONObject v = versions.getJSONObject(i);
            if (GAME_VERSION.equals(v.getString("id"))) {
                return new JSONObject(readAll(v.getString("url")));
            }
        }
        throw new IOException("Mojang's manifest has no version " + GAME_VERSION);
    }

    private String readAll(String url) throws IOException {
        if (url.startsWith("file://")) {
            File file = new File(Uri.parse(url).getPath());
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            InputStream in = new java.io.FileInputStream(file);
            try {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            } finally {
                in.close();
            }
            return out.toString("UTF-8");
        }
        HttpURLConnection c = open(url);
        try {
            InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            in.close();
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    private HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "Falcon-Android-offline/" + GAME_VERSION);
        return c;
    }

    /**
     * Downloads to {@code target}, continuing a file that is already part way (an HTTP range request) and checking
     * the SHA-1 the manifest gives. A phone's connection drops often: each attempt resumes rather than restarting.
     */
    private void downloadFile(String url, File target, String sha1, long size) throws Exception {
        File part = new File(target.getPath() + ".part");
        // The folder the file goes in, made first: on a clean install nothing under files/ exists yet, and an open() into a
        // folder that is not there fails with FileNotFoundException (whose errno text can say anything, ENOSPC included).
        final File folder = part.getParentFile();
        if (folder != null && !folder.isDirectory() && !folder.mkdirs()) throw new IOException("could not make the folder " + folder.getAbsolutePath());
        Exception last = null;
        for (int attempt = 0; attempt < 5; ++attempt) {
            try {
                long have = part.isFile() ? part.length() : 0;
                if (size > 0 && have == size) break;
                HttpURLConnection c = open(url);
                if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
                int code = c.getResponseCode();
                if (code == 200 && have > 0) {
                    have = 0;  // the server ignored the range: start again
                    part.delete();
                } else if (code != 200 && code != 206) {
                    throw new IOException("HTTP " + code + " for " + url);
                }
                InputStream in = c.getInputStream();
                OutputStream out = new FileOutputStream(part, have > 0);
                byte[] buffer = new byte[65536];
                long done = have;
                long lastSaid = 0;
                int n;
                while ((n = in.read(buffer)) > 0) {
                    out.write(buffer, 0, n);
                    done += n;
                    if (done - lastSaid > 2097152) {  // (a line every 2 MB: the screen is redrawn that often, not more)
                        lastSaid = done;
                        say(size > 0
                                ? String.format(Locale.US, "Downloading… %d of %d MB", done / 1048576, size / 1048576)
                                : String.format(Locale.US, "Downloading… %d MB", done / 1048576));
                    }
                }
                out.close();
                in.close();
                c.disconnect();
                if (size > 0 && part.length() < size) throw new IOException("short file (" + part.length() + " of " + size + " bytes)");
                if (sha1 != null && !sha1(part).equalsIgnoreCase(sha1)) {
                    part.delete();
                    throw new IOException("the file did not match its SHA-1");
                }
                if (target.exists()) target.delete();
                if (!part.renameTo(target)) throw new IOException("could not put the file in place");
                return;
            } catch (Exception e) {
                last = e;
                if (outOfSpace(e)) throw e;  // (no room: every attempt fails the same way, and a retry only wastes the player's time)
                status("The connection dropped. Picking it up where it stopped…");
                try { Thread.sleep(2000L * (attempt + 1)); } catch (InterruptedException ignored) { }
            }
        }
        throw last != null ? last : new IOException("download failed");
    }



    // ---------------------------------------------------------------- sounds

    private File assetsDirNow() {
        return assets != null ? assets : assetsDir();
    }

    private boolean soundsReady(boolean withMusic) {
        return new File(assetsParent(), "sounds-" + (withMusic ? "all" : "sfx") + ".ok").isFile();
    }

    private void downloadMusic() {
        if (busy) return;
        busy = true;
        view.setBusy(true);
        new Thread(new Runnable() {
            @Override public void run() {
                String failure = null;
                try {
                    downloadSounds(true, assetsDirNow());
                } catch (Exception e) {
                    failure = outOfSpace(e) ? "ENOSPC" : plainReason(e);
                }
                final String problem = failure;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        view.setBusy(false);
                        if (problem != null && problem.contains("ENOSPC")) {
                            showNoSpace();
                        } else if (problem != null) {
                            view.showError("Not finished", "The music stopped.",
                                    "What happened", problem + " Press Menu, then Add music and discs, to carry on.",
                                    "Try again", "Choose a folder instead");
                        } else {
                            accept(assets);
                        }
                    }
                });
            }
        }).start();
    }

    /**
     * The game's sounds, from the same asset index the client jar names: each entry is an object at
     * resources.download.minecraft.net/<first two characters of its hash>/<hash>. Every file is skipped when it is
     * already on disk at its right size, so a dropped connection resumes where it stopped and a finished file is
     * never fetched twice. The marker is written only when nothing is left missing.
     */
    private void downloadSounds(boolean withMusic, File assetsRoot) throws Exception {
        JSONObject version = fetchVersionJson();
        JSONObject index = version.getJSONObject("assetIndex");
        String indexUrl = index.getString("url");
        String indexSha1 = index.getString("sha1");
        File marker = new File(assetsParent(), "sounds-" + (withMusic ? "all" : "sfx") + ".ok");
        File indexFile = new File(assetsParent(), "assets-index-" + indexSha1 + ".json");
        if (!indexFile.isFile()) {
            status("Fetching the game's asset index…");
            downloadFile(indexUrl, indexFile, indexSha1, index.getLong("size"));
        }
        JSONObject objects = new JSONObject(readAll("file://" + indexFile.getAbsolutePath())).getJSONObject("objects");

        final List<String> names = new ArrayList<String>();
        final List<String> hashes = new ArrayList<String>();
        final List<Long> sizes = new ArrayList<Long>();
        java.util.Iterator<String> keys = objects.keys();
        while (keys.hasNext()) {
            String name = keys.next();
            boolean sound = name.startsWith("minecraft/sounds/") || name.equals("minecraft/sounds.json");
            if (!sound) continue;
            boolean music = name.startsWith("minecraft/sounds/music/") || name.startsWith("minecraft/sounds/records/");
            if (music && !withMusic) continue;
            JSONObject object = objects.getJSONObject(name);
            names.add(name);
            hashes.add(object.getString("hash"));
            sizes.add(object.getLong("size"));
        }

        final java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger done = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger failed = new java.util.concurrent.atomic.AtomicInteger();
        final int total = names.size();
        Runnable worker = new Runnable() {
            @Override public void run() {
                int i;
                while ((i = next.getAndIncrement()) < total) {
                    String name = names.get(i);
                    String hash = hashes.get(i);
                    long size = sizes.get(i);
                    File target = new File(assetsRoot, name);
                    if (target.isFile() && target.length() == size) { done.incrementAndGet(); continue; }
                    File parent = target.getParentFile();
                    if (parent != null) parent.mkdirs();
                    boolean ok = false;
                    for (int attempt = 0; attempt < 3 && !ok; ++attempt) {
                        try {
                            downloadFile("https://resources.download.minecraft.net/" + hash.substring(0, 2) + "/" + hash, target, hash, size);
                            ok = true;
                        } catch (Exception e) {
                            try { Thread.sleep(500L * (attempt + 1)); } catch (InterruptedException ignored) { }
                        }
                    }
                    if (ok) {
                        int n = done.incrementAndGet();
                        if (n % 250 == 0) status("Downloading sounds… " + n + " of " + total + " files");
                    } else {
                        failed.incrementAndGet();
                    }
                }
            }
        };
        Thread[] threads = new Thread[4];
        for (int i = 0; i < threads.length; ++i) {
            threads[i] = new Thread(worker);
            threads[i].start();
        }
        for (Thread thread : threads) thread.join();

        if (failed.get() > 0) {
            throw new IOException((total - failed.get()) + " of " + total + " sound files are in place; "
                    + failed.get() + " failed");
        }
        marker.createNewFile();
        source = (source.isEmpty() ? "" : source + ", ") + (withMusic ? "music and discs" : "sound effects") + " (" + total + " files)";
    }

    private static String sha1(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        InputStream in = new java.io.FileInputStream(file);
        try {
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) > 0) digest.update(buffer, 0, n);
        } finally {
            in.close();
        }
        StringBuilder out = new StringBuilder();
        for (byte b : digest.digest()) out.append(String.format(Locale.US, "%02x", b));
        return out.toString();
    }

    /** The client jar carries the game's assets folder (textures, language files, fonts, splashes): about 6 MB of it. */
    private int extractData(File jar, File outDir) throws IOException {
        ZipInputStream zip = new ZipInputStream(new java.io.FileInputStream(jar));
        try {
            byte[] buffer = new byte[65536];
            ZipEntry entry;
            int written = 0;
            while ((entry = zip.getNextEntry()) != null) {
                final String name = entry.getName();
                if (!name.startsWith("data/") || name.endsWith("/")) continue;
                final File out = new File(outDir, name);   // (the prefix stays: the game opens <data>/data/minecraft/...)
                if (!out.getCanonicalPath().startsWith(outDir.getCanonicalPath())) continue;
                final File parent = out.getParentFile();
                if (parent != null) parent.mkdirs();
                final FileOutputStream stream = new FileOutputStream(out);
                try {
                    int n;
                    while ((n = zip.read(buffer)) > 0) stream.write(buffer, 0, n);
                } finally {
                    stream.close();
                }
                ++written;
            }
            return written;
        } finally {
            zip.close();
        }
    }

    /**
     * What the game-exact world generator reads: Falcon's tables, and the game's own data folder out of the client file. Without
     * the second one the generator cannot be made and the LODs stay at zero - the gate line said exactly that.
     */
    private void ensureWorldData(File jar, File data, boolean mayDownload) throws Exception {
        if (!tablesPresent(data)) {
            if (!mayDownload) throw new IOException("the data tables are not on this phone");
            status("Downloading Falcon's data tables (about 2.4 MB)…");
            final File zip = new File(assetsParent(), "tables.zip");
            zip.getParentFile().mkdirs();
            downloadFile(TABLES_URL, zip, null, -1);
            unzip(zip, data);
            zip.delete();
        }
        if (!worldgenPresent(data)) {
            if (!jar.isFile()) throw new IOException("the game's client file is not on this phone");
            status("Unpacking the game's world generation data…");
            extractData(jar, data);
        }
        // The check is the file the game itself opens, so "ready" here means the generator can actually be made.
        if (!worldgenPresent(data) || !new File(data, "data/minecraft/worldgen/world_preset/normal.json").isFile()) {
            throw new IOException("the world generation data did not unpack into " + data.getAbsolutePath());
        }
    }

    private int extractAssets(File jar, File outDir) throws IOException {
        ZipInputStream zip = new ZipInputStream(new java.io.FileInputStream(jar));
        int expected = 0;
        try {
            java.util.zip.ZipFile count = new java.util.zip.ZipFile(jar);
            try {
                java.util.Enumeration<? extends ZipEntry> all = count.entries();
                while (all.hasMoreElements()) {
                    String n = all.nextElement().getName();
                    if (n.startsWith("assets/") && !n.endsWith("/")) ++expected;
                }
            } finally {
                count.close();
            }
        } catch (IOException e) {
            expected = 0;  // (the count is a check, not a requirement)
        }
        try {
            byte[] buffer = new byte[65536];
            ZipEntry entry;
            int written = 0;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (!name.startsWith("assets/") || name.endsWith("/")) continue;
                File out = new File(outDir, name.substring("assets/".length()));
                if (!out.getCanonicalPath().startsWith(outDir.getCanonicalPath())) continue;
                File parent = out.getParentFile();
                if (parent != null) parent.mkdirs();
                FileOutputStream stream = new FileOutputStream(out);
                try {
                    int n;
                    while ((n = zip.read(buffer)) > 0) stream.write(buffer, 0, n);
                } finally {
                    stream.close();
                }
                if (++written % 2000 == 0) say("Unpacking the game's assets… " + written + " files");
            }
            if (expected > 0 && written != expected) {
                throw new IOException("only " + written + " of " + expected + " files came out of the jar");
            }
            return written;
        } finally {
            zip.close();
        }
    }

    private void unzip(File zipFile, File outDir) throws IOException {
        ZipInputStream zip = new ZipInputStream(new java.io.FileInputStream(zipFile));
        try {
            byte[] buffer = new byte[65536];
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                File out = new File(outDir, entry.getName());
                if (!out.getCanonicalPath().startsWith(outDir.getCanonicalPath())) continue;
                if (entry.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null) parent.mkdirs();
                FileOutputStream stream = new FileOutputStream(out);
                try {
                    int n;
                    while ((n = zip.read(buffer)) > 0) stream.write(buffer, 0, n);
                } finally {
                    stream.close();
                }
            }
        } finally {
            zip.close();
        }
    }

    // ---------------------------------------------------------------- a folder he already has

    private boolean storageGranted() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void pickFolder() {
        if (storageGranted()) {
            browse(defaultFolder());
            return;
        }
        if (Build.VERSION.SDK_INT >= 30) {
            status("Allow \"All files access\" for Falcon, then choose the folder.");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
        } else {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, ASK_STORAGE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code == ASK_STORAGE) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) browse(defaultFolder());
            else status("Falcon needs read access to the folder holding the game files.");
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // (the activity is singleTask: a second start reaches this instance, not onCreate)
        openRequestedPage(intent, 400);
    }

    /** A start that names a page opens it: --es page render, for the screenshot check. */
    private void openRequestedPage(Intent intent, int delayMillis) {
        if (intent == null || !"render".equals(intent.getStringExtra("page"))) return;
        view.postDelayed(new Runnable() {
            @Override public void run() {
                // (read the mode first: setPage does nothing when the page is already open, and the file may have changed)
                refreshRenderMode();
                view.openRenderPage();
            }
        }, delayMillis);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != ASK_GAME) return;
        // The game has a process of its own: when it dies at start-up the activity comes straight back with no result and no
        // dialog, which is exactly the report "it goes back to the launcher". The step file says how far it got.
        final long ran = android.os.SystemClock.elapsedRealtime() - gameStartedAt;
        final String steps = stepTail(12);
        stepLog("0 launcher: the game came back after " + ran + " ms");
        copyStepFileToGameFolder();
        if (steps.contains("9 egl: the first frame") || steps.contains("the game is running")) {
            // (the launch got through: the step file is not evidence of anything, so it does not stay behind)
            deleteQuietly(stepFile());
            deleteQuietly(new File(gameDir(), "startup-steps.log"));
            return;
        }
        view.showError("Settings", "The game stopped before it could draw.",
                "Where it stopped", steps.isEmpty() ? "Nothing was written: the app's own library did not load. " + packaging() : steps,
                "Try again", "Close");
    }

    private File defaultFolder() {
        return storageRoot();  // (the browser opens where the game's own folder is)
    }

    /** A plain folder browser: the native side needs a real path, which a document-tree URI is not. */
    private void browse(final File dir) {
        final List<File> dirs = new ArrayList<File>();
        final List<String> names = new ArrayList<String>();
        File[] children = dir.listFiles();
        if (children != null) {
            Arrays.sort(children);
            for (File child : children) {
                if (child.isDirectory() && !child.getName().startsWith(".")) {
                    dirs.add(child);
                    names.add(child.getName() + "/");
                }
            }
        }
        final List<String> entries = new ArrayList<String>();
        if (dir.getParentFile() != null) entries.add(".. (up)");
        entries.add("Use this folder: " + dir.getAbsolutePath());
        entries.addAll(names);

        new AlertDialog.Builder(this)
                .setTitle(dir.getAbsolutePath())
                .setItems(entries.toArray(new String[0]), new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dialog, int which) {
                        int offset = dir.getParentFile() != null ? 1 : 0;
                        if (offset == 1 && which == 0) {
                            browse(dir.getParentFile());
                        } else if (which == offset) {
                            choose(dir);
                        } else {
                            browse(dirs.get(which - offset - 1));
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void choose(File dir) {
        useFolder(dir);
    }

    /**
     * A folder he picked, from any level: the launcher's root, its assets folder, a version folder, or an
     * already-unpacked assets tree. The assets a launcher keeps are a hash store (objects/ + indexes/), which the
     * client cannot read, so they are turned into a real assets tree in the app's own storage first.
     */
    private void useFolder(final File picked) {
        if (busy) return;
        versionFound = null;
        if (check(picked) == null) {
            accept(picked);  // already an unpacked tree
            return;
        }
        busy = true;
        view.setBusy(true);
        status("Looking for the game's files in " + picked.getAbsolutePath() + " …");
        new Thread(new Runnable() {
            @Override public void run() {
                File found = null;
                String problem = null;
                try {
                    found = resolveInstall(picked);
                    if (found == null) {
                        problem = explainMissing(picked);
                    }
                } catch (Exception e) {
                    problem = e.toString() + " (looked in " + picked.getAbsolutePath() + ")";
                }
                final File root = found;
                final String failure = problem;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        if (root != null) {
                            accept(root);
                        } else if (assets != null) {
                            accept(assets);
                        } else {
                            view.showError("Not ready", "That folder did not work.",
                                    "What was found", failure, "Download the game files", "Choose another folder");
                        }
                    }
                });
            }
        }).start();
    }

    /**
     * What to tell him when a folder did not work: the folders that were searched, and the first file the title
     * screen needs that is still missing from where the assets would have been written.
     */
    private String explainMissing(File picked) {
        StringBuilder text = new StringBuilder();
        if (versionFound != null && !versionFound.isEmpty()) {
            text.append("Found Minecraft ").append(join(versionFound)).append(" in ").append(picked.getAbsolutePath())
                .append(", and this build expects ").append(GAME_VERSION).append(".\n")
                .append("An older version has older sprites and the client stops on the first one it cannot find, so it is not unpacked.\n")
                .append("Press \"Download the game files\" for the exact ").append(GAME_VERSION).append(" files (about 45 MB, once).");
            return text.toString();
        }
        text.append("Nothing usable in ").append(picked.getAbsolutePath()).append(".\n");
        text.append("Looked for: versions/*/*.jar, assets/objects + assets/indexes, assets/minecraft.\n");
        File out = assetsDir();
        if (out.isDirectory() && out.list() != null && out.list().length > 0) {
            String missing = check(out);
            text.append("After unpacking, ").append(out.getAbsolutePath()).append(" is missing: ").append(missing);
        } else {
            text.append("Nothing was unpacked into ").append(out.getAbsolutePath()).append(".");
        }
        text.append("\nPick the launcher's folder (the one with versions and assets inside it), or use the download button.");
        return text.toString();
    }

    private static String join(List<String> values) {
        StringBuilder text = new StringBuilder();
        for (String value : values) {
            if (text.length() > 0) text.append(", ");
            text.append(value);
        }
        return text.toString();
    }

    /** The assets folder to play from, or null when nothing usable was found. */
    private File resolveInstall(File picked) throws Exception {
        // Where to look: what he picked, and up to four folders above it (picking .../assets or a version folder).
        List<File> roots = new ArrayList<File>();
        File at = picked;
        for (int i = 0; i < 5 && at != null; ++i) {
            roots.add(at);
            at = at.getParentFile();
        }

        File out = assetsDir();
        out.mkdirs();

        // 1. A version jar anywhere in those roots: the client jar carries assets/ (textures, language, fonts).
        //    Only the version this build is made for is unpacked: an older jar has older sprites and the client
        //    dies on the first one it cannot find, which is a worse experience than being told the version.
        File exact = null;
        List<String> versions = new ArrayList<String>();
        for (File root : roots) {
            for (File dir : versionDirs(root)) {
                String version = dir.getName();
                if (!versions.contains(version)) versions.add(version);
                File jar = jarIn(dir);
                if (jar != null && version.equals(GAME_VERSION) && exact == null) exact = jar;
            }
        }
        if (exact != null) {
            File marker = new File(assetsParent(), "assets-" + exact.getName() + "-" + exact.length() + ".ok");
            if (!marker.isFile() || check(out) != null) {
                status("Unpacking the game's assets from " + exact.getParentFile().getName() + "/" + exact.getName() + " …");
                final int written = extractAssets(exact, out);
                marker.createNewFile();
                source = exact.getParentFile().getName() + " jar, " + written + " files";
            }
            if (check(out) == null) return out;
        } else if (!versions.isEmpty()) {
            versionFound = versions;
            return null;  // (reported by explainMissing: do not unpack another version)
        }

        // 2. A launcher's asset store: assets/objects (hash names) + assets/indexes (name -> hash).
        for (File root : roots) {
            File store = findAssetStore(root);
            if (store != null) {
                status("Building the assets from the launcher's asset store …");
                materialize(store, out);
                if (check(out) == null) return out;
            }
        }

        // 3. An already-unpacked tree (assets/minecraft/…) somewhere under what he picked.
        File unpacked = findUnpacked(picked);
        if (unpacked != null && check(unpacked) == null) return unpacked;
        return null;
    }

    /** versions/<name>/ folders under a folder he picked (empty when there are none). */
    private List<File> versionDirs(File root) {
        List<File> out = new ArrayList<File>();
        File versions = new File(root, "versions");
        if (!versions.isDirectory()) return out;
        File[] dirs = versions.listFiles();
        if (dirs == null) return out;
        Arrays.sort(dirs);
        for (File dir : dirs) if (dir.isDirectory()) out.add(dir);
        return out;
    }

    private File jarIn(File versionDir) {
        File[] files = versionDir.listFiles();
        if (files == null) return null;
        Arrays.sort(files);
        for (File file : files) if (file.getName().endsWith(".jar")) return file;
        return null;
    }

    /** The folder that holds objects/ and indexes/ (the launcher's assets folder, or what he picked). */
    private File findAssetStore(File root) {
        File[] candidates = {root, new File(root, "assets")};
        for (File c : candidates) {
            if (new File(c, "objects").isDirectory() && new File(c, "indexes").isDirectory()) return c;
        }
        return null;
    }

    private File findUnpacked(File root) {
        File[] candidates = {root, new File(root, "assets"), new File(root, "minecraft")};
        for (File c : candidates) {
            if (resolve(c) != null) return c;
        }
        return null;
    }

    /**
     * Turns an asset index plus its object store into a real assets tree: indexes/<id>.json maps a name such as
     * minecraft/textures/gui/title/minecraft.png to the hash of an object in objects/<first two characters>/.
     * Sounds are skipped (they are the bulk of it and the game runs without them).
     */
    private void materialize(File store, File out) throws Exception {
        File indexes = new File(store, "indexes");
        File[] indexFiles = indexes.listFiles();
        if (indexFiles == null) throw new IOException("no asset index in " + indexes);
        Arrays.sort(indexFiles);
        // The newest index by file time: the one the launcher used last.
        File index = indexFiles[0];
        for (File f : indexFiles) if (f.lastModified() > index.lastModified()) index = f;
        status("Reading the asset index " + index.getName() + " …");

        String text = readAll("file://" + index.getAbsolutePath());
        JSONObject objects = new JSONObject(text).getJSONObject("objects");
        byte[] buffer = new byte[65536];
        int copied = 0, missing = 0;
        java.util.Iterator<String> names = objects.keys();
        while (names.hasNext()) {
            String name = names.next();
            if (name.startsWith("minecraft/sounds/")) continue;  // (the game runs without them)
            JSONObject object = objects.getJSONObject(name);
            String hash = object.getString("hash");
            File objectFile = new File(new File(store, "objects/" + hash.substring(0, 2)), hash);
            File target = new File(out, name);
            if (!objectFile.isFile()) { ++missing; continue; }
            File parent = target.getParentFile();
            if (parent != null) parent.mkdirs();
            InputStream in = new java.io.FileInputStream(objectFile);
            FileOutputStream stream = new FileOutputStream(target);
            try {
                int n;
                while ((n = in.read(buffer)) > 0) stream.write(buffer, 0, n);
            } finally {
                in.close();
                stream.close();
            }
            if (++copied % 500 == 0) status("Building the assets… " + copied + " files");
        }
        source = "asset index " + index.getName() + ", " + copied + " files" + (missing > 0 ? ", " + missing + " missing" : "");
        if (missing > 0) status("Building the assets… done (" + copied + " files, " + missing + " not in the object store)");
    }

    /** Null when this folder (or the assets folder inside it) has what the title screen needs. */
    private String check(File dir) {
        if (resolve(dir) != null) return null;
        if (resolve(new File(dir, "assets")) != null) return null;
        for (String rel : REQUIRED) {
            if (!new File(dir, rel).isFile() && !new File(new File(dir, "assets"), rel).isFile()) {
                return "missing " + rel;
            }
        }
        return "missing the game's files";
    }

    /** The folder that holds minecraft/… and every file the title screen needs, or null. */
    private File resolve(File dir) {
        if (dir == null) return null;
        for (String rel : REQUIRED) {
            if (!new File(dir, rel).isFile()) return null;
        }
        return dir;
    }

    /** What the Files page says about the phone: short, true, and cheap to build. */
    private void refreshFiles() {
        final File root = storageRoot();
        final File game = gameDir();
        final long free = freeBytes();
        final String files = check(assetsDir()) == null ? "downloaded · " + GAME_VERSION : "not downloaded yet";
        final String sounds = soundsReady(false) ? (soundsReady(true) ? "music and discs included" : "downloaded, music and discs can be added") : "not downloaded yet";
        String build = "v1.5.2";
        try {
            final android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            build = info.versionName + " (" + info.versionCode + ")";
        } catch (Exception ignored) {
            // (an unreadable version is not worth a dialog: the label above is enough)
        }
        final String[] rows = {
                "Build", build,
                "Game files", files,
                "Sound effects", sounds,
                "World data", worldDataReady() ? "ready" : "unpacks on Play",
                "Free space", free < 0 ? "unknown" : (free / (1024 * 1024)) + " MB",
                "Folder", root.getAbsolutePath(),
        };
        final String[][] pairs = new String[rows.length / 2][];
        for (int i = 0; i < pairs.length; ++i) pairs[i] = new String[]{rows[i * 2], rows[i * 2 + 1]};
        view.setFiles(pairs);
        game.mkdirs();
    }

    /** Hands a folder to the phone. When no file manager answers, the path itself, so it can still be found by hand. */
    /** The mods folder the game reads, and what is in it: .wasm mods only, which is what Falcon can run. */
    private void refreshMods() {
        final File folder = modsDir();
        folder.mkdirs();
        final String[] names = folder.list();
        final List<String> mods = new ArrayList<String>();
        if (names != null) {
            Arrays.sort(names);
            for (String name : names) {
                if (name.toLowerCase(Locale.US).endsWith(".wasm")) mods.add(name);
            }
        }
        view.setMods(folder.getAbsolutePath(), mods.toArray(new String[0]));
    }

    // ---------------------------------------------------------------- the rendering mode

    /** The rendering mode this launcher has written: 0 is the phone's OpenGL ES, 1 is Falcon's Vulkan renderer. */
    private int writtenRenderMode() {
        return "vulkan".equals(readOptions().get("graphicsBackend")) ? 1 : 0;
    }

    private String renderModeValue() { return writtenRenderMode() == 1 ? "vulkan" : "opengl"; }

    /** Writes the choice where the client reads it before it opens a window; the launch passes it too. */
    private void setRenderMode(int mode) {
        writeOptionText("graphicsBackend", mode == 1 ? "vulkan" : "opengl");
        refreshRenderMode();
    }

    /** What the Rendering mode page shows: the written mode, the GPU line, and what Vulkan said last time. */
    private void refreshRenderMode() {
        view.setRenderState(writtenRenderMode(), gpuLine(), lastVulkanNote());
    }

    /** The GPU and its driver as this phone reports them, read from an offscreen EGL context: never hardcoded. */
    private String gpuLine() {
        String renderer = null;
        String version = null;
        final android.opengl.EGLDisplay display = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY);
        if (display != null && display != android.opengl.EGL14.EGL_NO_DISPLAY) {
            final int[] major = new int[1];
            final int[] minor = new int[1];
            if (android.opengl.EGL14.eglInitialize(display, major, 0, minor, 0)) {
                final int[] wanted = {
                        android.opengl.EGL14.EGL_RENDERABLE_TYPE, android.opengl.EGL14.EGL_OPENGL_ES2_BIT,
                        android.opengl.EGL14.EGL_SURFACE_TYPE, android.opengl.EGL14.EGL_PBUFFER_BIT,
                        android.opengl.EGL14.EGL_RED_SIZE, 8, android.opengl.EGL14.EGL_GREEN_SIZE, 8,
                        android.opengl.EGL14.EGL_BLUE_SIZE, 8, android.opengl.EGL14.EGL_ALPHA_SIZE, 8,
                        android.opengl.EGL14.EGL_DEPTH_SIZE, 0, android.opengl.EGL14.EGL_STENCIL_SIZE, 0,
                        android.opengl.EGL14.EGL_NONE};
                final android.opengl.EGLConfig[] configs = new android.opengl.EGLConfig[1];
                final int[] count = new int[1];
                if (android.opengl.EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0) {
                    final int[] contextWanted = {android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, android.opengl.EGL14.EGL_NONE};
                    final android.opengl.EGLContext context = android.opengl.EGL14.eglCreateContext(display, configs[0],
                            android.opengl.EGL14.EGL_NO_CONTEXT, contextWanted, 0);
                    if (context != null && context != android.opengl.EGL14.EGL_NO_CONTEXT) {
                        final int[] surfaceWanted = {android.opengl.EGL14.EGL_WIDTH, 1, android.opengl.EGL14.EGL_HEIGHT, 1, android.opengl.EGL14.EGL_NONE};
                        final android.opengl.EGLSurface surface = android.opengl.EGL14.eglCreatePbufferSurface(display, configs[0], surfaceWanted, 0);
                        if (surface != null && surface != android.opengl.EGL14.EGL_NO_SURFACE
                                && android.opengl.EGL14.eglMakeCurrent(display, surface, surface, context)) {
                            renderer = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_RENDERER);
                            version = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_VERSION);
                            android.opengl.EGL14.eglMakeCurrent(display, android.opengl.EGL14.EGL_NO_SURFACE,
                                    android.opengl.EGL14.EGL_NO_SURFACE, android.opengl.EGL14.EGL_NO_CONTEXT);
                        }
                        if (surface != null && surface != android.opengl.EGL14.EGL_NO_SURFACE) android.opengl.EGL14.eglDestroySurface(display, surface);
                        android.opengl.EGL14.eglDestroyContext(display, context);
                    }
                }
                android.opengl.EGL14.eglTerminate(display);
            }
        }
        if (renderer == null) return "";
        return "GPU: " + renderer + (version == null || version.isEmpty() ? "" : " / " + version);
    }

    /**
     * What the game said the last time it tried Vulkan: the client logs one "graphics API:" line per start, with the note the
     * fallback wrote ("vulkan could not be started (...): drawing with opengl"). The page shows that rather than a guess.
     */
    private String lastVulkanNote() {
        final File[] candidates = {new File(gameDir(), "logs/latest.log"), new File(gameDir(), "falcon.log")};
        for (File file : candidates) {
            if (!file.isFile()) continue;
            String found = null;
            try {
                final java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(file), "UTF-8"));
                String line;
                while ((line = reader.readLine()) != null) {
                    final int at = line.indexOf("graphics API:");
                    if (at < 0 || line.toLowerCase(Locale.US).indexOf("vulkan") < 0) continue;
                    found = line.substring(at + "graphics API:".length()).trim();
                }
                reader.close();
            } catch (Exception ignored) {
                continue;
            }
            if (found == null || found.isEmpty()) continue;
            final int dash = found.indexOf(" - ");
            String why = dash >= 0 ? found.substring(dash + 3).trim() : found;
            if (why.startsWith("vulkan ")) why = why.substring("vulkan ".length());
            final int drawing = why.indexOf(": drawing with");
            if (drawing > 0) why = why.substring(0, drawing);
            if (!why.isEmpty()) return "Last launch: Vulkan " + why + ".";
        }
        return "";
    }

    /** Writes one option by its own name, keeping every other line of the file exactly as the game left it. */
    private void writeOptionText(String name, String value) {
        final File file = optionsFile();
        final java.util.LinkedHashMap<String, String> values = readOptions();
        values.put(name, value);
        final StringBuilder out = new StringBuilder();
        for (java.util.Map.Entry<String, String> entry : values.entrySet()) out.append(entry.getKey()).append(':').append(entry.getValue()).append('\n');
        try {
            final File folder = file.getParentFile();
            if (folder != null && !folder.isDirectory() && !folder.mkdirs()) throw new IOException("could not make the folder " + folder.getAbsolutePath());
            final File temp = new File(file.getPath() + ".new");
            final FileOutputStream stream = new FileOutputStream(temp);
            stream.write(out.toString().getBytes("UTF-8"));
            stream.close();
            if (file.exists() && !file.delete()) throw new IOException("could not replace " + file.getAbsolutePath());
            if (!temp.renameTo(file)) throw new IOException("could not put the options file in place");
        } catch (Exception e) {
            view.showError("Settings", "That did not save.", "What happened", plainReason(e), "Try again", "Close");
        }
    }

    // ---------------------------------------------------------------- the start-up step file

    /** Where the app writes what it is doing: the app's own files folder, which is the game process's $HOME too. */
    private File stepFile() { return new File(getFilesDir(), "startup-steps.log"); }

    /** One line, written to the disk before the next step: if the process dies, the last line is where it stopped. */
    private void stepLog(String line) {
        try {
            final FileOutputStream stream = new FileOutputStream(stepFile(), true);
            stream.write((line + "\n").getBytes("UTF-8"));
            stream.flush();
            stream.getFD().sync();
            stream.close();
        } catch (Exception ignored) {
            // (a step file that cannot be written must not stop the app)
        }
    }

    /** Removes a file and says nothing about it: these are diagnostics, not state. */
    private void deleteQuietly(File file) {
        try {
            if (file != null && file.isFile()) file.delete();
        } catch (Exception ignored) {
            // (nothing to do: a file that will not go is not worth a dialog)
        }
    }

    /** The last `lines` lines of the step file, for the dialog and the Logs page. */
    private String stepTail(int lines) {
        final File file = stepFile();
        if (!file.isFile()) return "";
        final java.util.ArrayDeque<String> tail = new java.util.ArrayDeque<String>();
        try {
            final java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(file), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                tail.addLast(line);
                if (tail.size() > lines) tail.removeFirst();
            }
            reader.close();
        } catch (Exception ignored) {
            return "";
        }
        final StringBuilder text = new StringBuilder();
        for (String kept : tail) text.append(kept).append('\n');
        return text.toString().trim();
    }

    /** Puts a copy of the step file where the player can reach it: the game folder, beside the log and the saves. */
    private void copyStepFileToGameFolder() {
        final File from = stepFile();
        if (!from.isFile()) return;
        final File folder = gameDir();
        if (!folder.isDirectory() && !folder.mkdirs()) return;
        try {
            final FileInputStream in = new FileInputStream(from);
            final FileOutputStream out = new FileOutputStream(new File(folder, "startup-steps.log"));
            final byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            out.flush();
            out.close();
            in.close();
        } catch (Exception ignored) {
            // (the copy is a convenience: the file is still in the app's own folder)
        }
    }

    /**
     * The packaging answers a silent death usually comes down to, in one line: whether the native libraries are extracted
     * from the APK at all, where the loader looks for them, and whether the ones this build needs are there.
     */
    private String packaging() {
        final StringBuilder text = new StringBuilder();
        try {
            final android.content.pm.ApplicationInfo info = getApplicationInfo();
            final boolean extracted = (info.flags & android.content.pm.ApplicationInfo.FLAG_EXTRACT_NATIVE_LIBS) != 0;
            final String dir = info.nativeLibraryDir == null ? "(none)" : info.nativeLibraryDir;
            text.append("native libraries extracted: ").append(extracted).append(", from ").append(dir);
            final String[] wanted = {"libfalcon_game.so", "libEGL_mesa.so", "libgallium_dri.so", "libglapi.so", "libcutils.so", "libc++_shared.so"};
            for (String library : wanted) {
                final File file = new File(dir, library);
                if (!file.isFile() && ("libEGL_mesa.so".equals(library) || "libgallium_dri.so".equals(library) || "libglapi.so".equals(library))) continue;
                text.append("; ").append(library).append(' ').append(file.isFile() ? "present" : "MISSING");
            }
            text.append("; abi ").append(Arrays.toString(android.os.Build.SUPPORTED_ABIS));
        } catch (Exception e) {
            text.append("packaging unreadable: ").append(plainReason(e));
        }
        return text.toString();
    }

    /** The game's own log, last lines first for the screen to draw. */
    private void refreshLog() {
        final File[] candidates = {new File(gameDir(), "logs/latest.log"), new File(gameDir(), "falcon.log"),
                new File(storageRoot(), "logs/latest.log")};
        for (File file : candidates) {
            if (!file.isFile()) continue;
            try {
                final java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(file), "UTF-8"));
                final StringBuilder text = new StringBuilder();
                final java.util.ArrayDeque<String> tail = new java.util.ArrayDeque<String>();
                String line;
                while ((line = reader.readLine()) != null) {
                    tail.addLast(line);
                    if (tail.size() > 400) tail.removeFirst();
                }
                reader.close();
                for (String kept : tail) text.append(kept).append('\n');
                final String steps = stepTail(40);
                final String report = fileTail(new File(gameDir(), "shaderpack-report.txt"), 40);
                view.setLog((steps.isEmpty() ? "" : "-- start-up steps --\n" + steps + "\n")
                        + (report.isEmpty() ? "" : "-- shader pack report --\n" + report + "\n")
                        + "-- game log --\n" + text);
                return;
            } catch (Exception ignored) {
                // (an unreadable log is not a failure worth a dialog: the screen says there is none)
            }
        }
        final String steps = stepTail(40);
        final String report = fileTail(new File(gameDir(), "shaderpack-report.txt"), 40);
        view.setLog((steps.isEmpty() ? "" : "-- start-up steps --\n" + steps + "\n")
                + (report.isEmpty() ? "" : "-- shader pack report --\n" + report));
    }

    /** The last `lines` lines of a text file in the game folder (the pack report), or empty when it is not there. */
    private String fileTail(File file, int lines) {
        if (!file.isFile()) return "";
        final java.util.ArrayDeque<String> tail = new java.util.ArrayDeque<String>();
        try {
            final java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(file), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                tail.addLast(line);
                if (tail.size() > lines) tail.removeFirst();
            }
            reader.close();
        } catch (Exception ignored) {
            return "";
        }
        final StringBuilder text = new StringBuilder();
        for (String kept : tail) text.append(kept).append('\n');
        return text.toString().trim();
    }

    private File modsDir() { return new File(gameDir(), "mods"); }

    private void openFolder(String which) {
        final File folder = "shaders".equals(which) ? new File(gameDir(), "shaderpacks")
                : "mods".equals(which) ? modsDir() : storageRoot();
        folder.mkdirs();
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.parse("file://" + folder.getAbsolutePath()), "resource/folder");
            startActivity(intent);
            return;
        } catch (Exception first) {
            // most phones have no handler for a folder: say where it is
        }
        new AlertDialog.Builder(this)
                .setTitle("Folder")
                .setMessage(folder.getAbsolutePath())
                .setPositiveButton("OK", null)
                .show();
    }

    private String shaderNote() {
        // What the Vulkan renderer made of the selected pack: the game writes it on every start that has a pack on, so this
        // is the pack's real compile result on this phone, not a promise.
        final File report = new File(gameDir(), "shaderpack-report.txt");
        if (report.isFile()) {
            try {
                final java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(report), "UTF-8"));
                String pack = "", summary = "", firstFailure = "";
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("pack: ")) pack = line.substring(6);
                    else if (line.startsWith("Vulkan: ")) summary = line;
                    else if (line.startsWith("FAIL ") && firstFailure.isEmpty()) firstFailure = line.substring(5);
                }
                reader.close();
                if (!summary.isEmpty()) {
                    return summary + (pack.isEmpty() ? "" : "  (" + pack + ")")
                            + (firstFailure.isEmpty() ? "" : "\nFirst that does not: " + firstFailure);
                }
            } catch (Exception ignored) {
                // (no readable report: the note below still says what this build can do)
            }
        }
        return getPackageName().endsWith(".zink")
                ? "This test build asks the phone for desktop OpenGL through Zink. If the graphics driver takes it, Iris and OptiFine packs run; if it does not, the game falls back to the phone's own OpenGL ES."
                : "Shader packs need desktop OpenGL, and this phone offers OpenGL ES only. Iris and OptiFine packs cannot run here; the folder is still there for the day that changes.";
    }

    private void accept(File dir) {
        File root = resolve(dir);
        if (root == null) root = resolve(new File(dir, "assets"));
        if (root == null) {
            status("Not usable: " + check(dir));
            return;
        }
        assets = root;
        runOnUiThread(new Runnable() {
            @Override public void run() {
                final boolean sounds = soundsReady(false);
                final boolean music = soundsReady(true);
                view.setMusicAvailable(!music);
                refreshFiles();
                if (!music && getSharedPreferences("falcon", MODE_PRIVATE).getBoolean("wantMusic", false)) downloadMusic();
                view.showReady("Ready", "Everything is in place.",
                        "Starts Falcon offline. No account, no sign-in.",
                        "v1.5.2 · OpenGL ES 3.2 · " + GAME_VERSION + (worldDataReady() ? "" : " · world data unpacks on Play"),
                        new String[]{
                                "PLAYER Player",
                                "FILES " + (sounds ? "assets · sounds" : "assets only"),
                                "SOURCE " + (source.isEmpty() ? "local folder" : source),
                        });
                if (autoplay) {  // (a scripted run: no finger on the screen to press PLAY)
                    autoplay = false;
                    view.postDelayed(new Runnable() {
                        @Override public void run() { play(); }
                    }, 3000);
                }
            }
        });
        getSharedPreferences("falcon", MODE_PRIVATE).edit().putString("assets", root.getAbsolutePath()).apply();
    }

    // ---------------------------------------------------------------- playing

    private void play() {
        if (assets == null || busy) return;
        final File data = dataDir();
        if (worldDataReady()) {
            startGame(data);
            return;
        }
        busy = true;
        view.setBusy(true);
        status("Getting the world generation data ready…");
        new Thread(new Runnable() {
            @Override public void run() {
                String error = null;
                try {
                    ensureWorldData(new File(assetsParent(), "client-" + GAME_VERSION + ".jar"), data, true);
                } catch (Exception e) {
                    error = e.toString();
                }
                final String failure = error;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        view.setBusy(false);
                        if (failure == null && new File(data, "registries.json").isFile()) {
                            startGame(data);
                        } else {
                            view.showError("Not ready", "The data tables are missing.",
                                    "What happened", String.valueOf(failure), "Try again", "Choose a folder instead");
                        }
                    }
                });
            }
        }).start();
    }

    private void startGame(File data) {
        // The step file is what a silent death leaves behind: start it fresh, with the packaging answers first.
        deleteQuietly(new File(gameDir(), "zink-startup.log"));  // (an earlier build's file, named after a renderer this one does not have)
        stepLog("0 launcher: start, package " + getPackageName());
        stepLog("0 launcher: " + packaging());
        SharedPreferences prefs = getSharedPreferences("falcon", MODE_PRIVATE);
        String uuid = prefs.getString("uuid", "");
        if (uuid.isEmpty()) {
            uuid = UUID.randomUUID().toString();
            prefs.edit().putString("uuid", uuid).apply();
        }
        String[] arguments = {
            "--assets", assets.getAbsolutePath(),
            "--data", data.getAbsolutePath(),
            "--game-dir", gameDir().getAbsolutePath(),
            "--username", "Player",
            "--uuid", uuid,
            // (the rendering mode this launcher wrote: the client reads the flag before its own options file, so the choice
            // the player made on the Rendering mode page is the one this launch uses)
            "--graphics-api", renderModeValue(),
        };
        Intent intent = new Intent(this, GameActivity.class);
        intent.putExtra("token", "");
        intent.putExtra("arguments", arguments);
        gameStartedAt = android.os.SystemClock.elapsedRealtime();
        startActivityForResult(intent, ASK_GAME);
    }
}
