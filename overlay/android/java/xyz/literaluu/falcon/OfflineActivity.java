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
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Starting Falcon without an account: the player picks the folder that holds the game's own files, this screen
 * points the client at it and starts it. The client is built without the ownership check (see README), and the
 * data tables the singleplayer world reads come from Falcon's own published data zip, downloaded once.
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
    private static final String TABLES_URL =
            "https://github.com/itarqos5/Falcon/releases/download/v1.2.0/falcon-data-26.3.zip";
    private static final int ASK_STORAGE = 1;

    private TextView pathView;
    private TextView statusView;
    private Button chooseButton;
    private Button playButton;
    private File assets;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad, pad, pad);
        column.setBackgroundColor(0xff0c0708);

        TextView title = new TextView(this);
        title.setText("Falcon — offline");
        title.setTextColor(0xffffffff);
        title.setTextSize(22);
        column.addView(title);

        pathView = new TextView(this);
        pathView.setTextColor(0xffcccccc);
        pathView.setTextSize(13);
        pathView.setPadding(0, pad / 2, 0, pad / 2);
        column.addView(pathView);

        chooseButton = new Button(this);
        chooseButton.setText("Choose Minecraft folder");
        chooseButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickFolder(); }
        });
        column.addView(chooseButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        playButton = new Button(this);
        playButton.setText("Play");
        playButton.setEnabled(false);
        playButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { play(); }
        });
        column.addView(playButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        statusView = new TextView(this);
        statusView.setTextColor(0xffe0c0c0);
        statusView.setTextSize(12);
        statusView.setPadding(0, pad / 2, 0, 0);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(statusView);
        column.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(column);

        // For a scripted run (an emulator check): --es assets <folder> skips the folder browser.
        String fromIntent = getIntent() != null ? getIntent().getStringExtra("assets") : null;
        if (fromIntent != null && !fromIntent.isEmpty() && check(new File(fromIntent)) == null) {
            accept(new File(fromIntent));
            return;
        }

        SharedPreferences prefs = getSharedPreferences("falcon", MODE_PRIVATE);
        String savedPath = prefs.getString("assets", "");
        if (!savedPath.isEmpty()) {
            File dir = new File(savedPath);
            String problem = check(dir);
            if (problem == null) accept(dir);
            else status("Saved folder no longer usable: " + problem);
        } else {
            status("Pick the folder that holds your Minecraft files (the one with assets inside it, or the assets folder itself).");
        }
    }

    private void status(String text) {
        statusView.setText(text);
    }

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
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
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

    private File defaultFolder() {
        File external = Environment.getExternalStorageDirectory();
        if (external != null && external.isDirectory()) return external;
        return getFilesDir();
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
        String problem = check(dir);
        if (problem != null) {
            status("Not usable: " + problem);
            return;
        }
        accept(dir);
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

    private void accept(File dir) {
        File root = resolve(dir);
        if (root == null) root = resolve(new File(dir, "assets"));
        if (root == null) {
            status("Not usable: " + check(dir));
            return;
        }
        assets = root;
        pathView.setText("Game files: " + root.getAbsolutePath());
        playButton.setEnabled(true);
        getSharedPreferences("falcon", MODE_PRIVATE).edit().putString("assets", root.getAbsolutePath()).apply();
        status("Ready. Play starts the game offline.");
    }

    private void play() {
        if (assets == null || busy) return;
        final File data = new File(getFilesDir(), "data");
        if (new File(data, "registries.json").isFile()) {
            startGame(data);
            return;
        }
        busy = true;
        playButton.setEnabled(false);
        status("Downloading the game's data tables (about 2.4 MB, once)…");
        new Thread(new Runnable() {
            @Override public void run() {
                String error = null;
                try {
                    downloadTables(data);
                } catch (Exception e) {
                    error = e.toString();
                }
                final String failure = error;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        if (failure == null && new File(data, "registries.json").isFile()) {
                            startGame(data);
                        } else {
                            status("Could not get the data tables: " + failure);
                            playButton.setEnabled(true);
                        }
                    }
                });
            }
        }).start();
    }

    private void startGame(File data) {
        SharedPreferences prefs = getSharedPreferences("falcon", MODE_PRIVATE);
        String uuid = prefs.getString("uuid", "");
        if (uuid.isEmpty()) {
            uuid = UUID.randomUUID().toString();
            prefs.edit().putString("uuid", uuid).apply();
        }
        String[] arguments = {
            "--assets", assets.getAbsolutePath(),
            "--data", data.getAbsolutePath(),
            "--username", "Player",
            "--uuid", uuid,
        };
        Intent intent = new Intent(this, GameActivity.class);
        intent.putExtra("token", "");
        intent.putExtra("arguments", arguments);
        startActivity(intent);
    }

    /** Falcon's own data tables (registries, worldgen, …): no game assets and no Mojang files in it. */
    private void downloadTables(File data) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(TABLES_URL).openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(60000);
        connection.setRequestProperty("User-Agent", "Falcon-Android-offline");
        InputStream in = connection.getInputStream();
        try {
            ZipInputStream zip = new ZipInputStream(in);
            byte[] buffer = new byte[65536];
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                File out = new File(data, entry.getName());
                if (!out.getCanonicalPath().startsWith(data.getCanonicalPath())) continue;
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
            zip.close();
        } finally {
            in.close();
            connection.disconnect();
        }
        if (!new File(data, "registries.json").isFile()) {
            throw new IOException(String.format(Locale.US, "the zip held no registries.json"));
        }
    }
}
