package xyz.literaluu.falcon;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The launcher, drawn in the original launcher's own colours and metrics: the palette and the row figures come from
 * launcher/src/ui/views.cpp (kBg 0x120809, kRail 0x0c0506, kPanel 0x1c0d10, kPanel2 0x2a1417, kPanel3 0x371b1f,
 * kText 0xf7eeee, kMuted 0xc2abad, kBrand 0xe8111f with the dark lip under it, hairlines at rgba(255,122,132,0.10)).
 *
 * A wide screen gets the sidebar exactly as the desktop launcher has it - mark, five rows, the account block at its
 * foot - and the content beside it: the wordmark, the stepped red mountain and the bottom bar with PLAY. A narrow
 * screen gets the same sidebar as a drawer over the content. The pages behind the rows are ours: Play, Mods, Shaders,
 * Logs, Settings.
 */
final class LauncherView extends View {
    interface Actions {
        void onPlay();
        void onPrimary();    // the red button when the state is not ready (download, retry)
        void onSecondary();  // the quiet way out under it (choose a folder, or the other way out)
        void onMenu();
        void onMenuItem(int index);
        void onPickFolder();
        void onMusic(boolean on);
        void onOpenFolder(String which);  // "game", "shaders" or "mods"
        void onPageChanged(int page);
        void onSettingsChanged(String key, int value);  // "lods" 0/1, "distance", "real", "scale"
        void onRenderMode(int mode);  // 0: the phone's OpenGL ES, 1: Vulkan. Written before the next launch.
    }

    static final int EMPTY = 0;
    static final int WORKING = 1;
    static final int READY = 2;
    static final int ERROR = 3;

    // the original launcher's palette, by name
    private static final int kBg = 0xFF120809;
    private static final int kRail = 0xFF0C0506;
    private static final int kPanel = 0xFF1C0D10;
    private static final int kPanel2 = 0xFF2A1417;
    private static final int kPanel3 = 0xFF371B1F;
    private static final int kOff = 0xFF4A2A2E;
    private static final int kText = 0xFFF7EEEE;
    private static final int kText2 = 0xFFDED0D2;
    private static final int kMuted = 0xFFC2ABAD;
    private static final int kBrand = 0xFFE8111F;
    private static final int kBrandHover = 0xFFFA2431;
    private static final int kBrandDark = 0xFF8F0A13;
    private static final int kGreen = 0xFF6FE0A5;
    private static final int kAmber = 0xFFF3B866;
    private static final int kRed = 0xFFFF8894;
    private static final int kLine = 0x1AFF7A84;
    private static final int kLine2 = 0x2EFF7A84;

    private static final int PAGE_PLAY = 0, PAGE_MODS = 1, PAGE_SHADERS = 2, PAGE_LOGS = 3, PAGE_SETTINGS = 4, PAGE_RENDER = 5;
    private static final String[] NAV = {"Play", "Mods", "Shaders", "Logs", "Settings"};
    private static final int[] LOD_DISTANCES = {64, 96, 128, 192};
    private static final int[] LOD_REAL = {0, 16, 32, 48, 64};
    private static final int[] USER_SCALES = {85, 100, 115, 130};

    private static final float RAIL_FRACTION = 0.206f;   // measured: the sidebar is 0.206 of the window's width
    private static final float ROW_FRACTION = 0.082f;    // and a row is 0.082 of its height

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface sans = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface sansBold = Typeface.create("sans-serif", Typeface.BOLD);
    private final Typeface mono = Typeface.create("monospace", Typeface.NORMAL);
    private Bitmap mark;

    private float density = 2f;
    private float scale = 1f;
    private boolean wide;
    private float railW, contentX, contentRight, contentW;
    private float rowH;
    private float bottomBarTop;
    private float navTop;
    private final RectF[] navRects = {new RectF(), new RectF(), new RectF(), new RectF(), new RectF()};
    private final RectF accountRect = new RectF();
    private final RectF playRect = new RectF();
    private final RectF primaryRect = new RectF();
    private final RectF secondaryRect = new RectF();
    private final RectF drawerRect = new RectF();
    private final RectF openFolderRect = new RectF();
    private final RectF pickFolderRect = new RectF();
    private final RectF musicRect = new RectF();
    private final RectF shaderFolderRect = new RectF();
    private final RectF modsFolderRect = new RectF();
    private final List<RectF> settingRects = new ArrayList<RectF>();
    private final List<RectF> renderCards = new ArrayList<RectF>();
    private final List<List<String>> renderLines = new ArrayList<List<String>>();
    private final RectF cancelRect = new RectF();

    private int mode = EMPTY;
    private String state = "First run";
    private String headline = "No game files yet.";
    private String note = "Falcon fetches the game from Mojang's own servers. No account, no sign-in.";
    private String detail = "";
    private String progressLabel = "";
    private String progressDetail = "";
    private float progress = -1f;
    private String errorTitle = "";
    private String errorBody = "";
    private String primary = "Download the game files";
    private String secondary = "Choose a folder you already have";
    private String[] rail = {"PLAYER Player", "FILES none yet", "SOURCE -"};
    private boolean busy;
    private boolean soundsReadyHint = true;
    private boolean desktopGl;
    private boolean settingsOpen;
    private boolean musicOn;
    private boolean drawerOpen;
    private boolean menuOpen;
    private int modeBeforeSettings = EMPTY;
    /** The rendering mode written before a launch (0: the phone's OpenGL ES, 1: Vulkan), the GPU line, and why Vulkan last failed. */
    private int renderMode;
    private String gpuText = "";
    private String vulkanNote = "";
    private boolean lodsOn = true;
    private int lodDistance = 64;
    private int lodReal;
    private int userScale = 100;
    private int page = PAGE_PLAY, pageFrom = PAGE_PLAY;
    private String[][] fileRows = new String[0][];
    private String modsFolder = "";
    private String[] modFiles = new String[0];
    private String logText = "";
    private String shaderState = "Not available on this driver.";
    private Actions actions;

    private long transitionStart = -100000L;
    private long pageStart = -100000L;
    private long pressStart = -100000L;
    private int pressedId;
    private float shownProgress = -1f;
    private float enterAmount = 1f;

    LauncherView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        try {
            InputStream in = context.getAssets().open("falcon-mark.png");
            mark = BitmapFactory.decodeStream(in);
            in.close();
        } catch (IOException e) {
            mark = null;  // (no mark: the wordmark carries the identity on its own)
        }
        setBackgroundColor(kBg);
    }

    private float dp(float value) { return value * density * scale; }

    // ------------------------------------------------------------------ what the app tells the screen

    void setActions(Actions actions) { this.actions = actions; }
    void setBusy(boolean busy) { this.busy = busy; invalidate(); }
    void setCapabilities(boolean desktopGl) { this.desktopGl = desktopGl; invalidate(); }
    void setMusicAvailable(boolean available) { soundsReadyHint = available; invalidate(); }
    void setMusicWanted(boolean on) { musicOn = on; invalidate(); }
    void setUserScale(int percent) { userScale = Math.max(70, Math.min(150, percent)); invalidate(); }
    int userScale() { return userScale; }
    void setRail(String[] rail) { if (rail != null) this.rail = rail; invalidate(); }
    void setFiles(String[][] rows) { fileRows = rows == null ? new String[0][] : rows; invalidate(); }
    void setShaderStatus(String text) { if (text != null) shaderState = text; invalidate(); }
    void setMods(String folder, String[] files) {
        modsFolder = folder == null ? "" : folder;
        modFiles = files == null ? new String[0] : files;
        invalidate();
    }
    void setLog(String text) { logText = text == null ? "" : text; invalidate(); }
    void toggleMenu() { drawerOpen = !drawerOpen; invalidate(); }
    boolean menuOpen() { return drawerOpen; }

    void showWorking(String state, String headline, String progressLabel, String progressDetail, float fraction) {
        enter(WORKING, state, headline);
        this.progressLabel = progressLabel;
        this.progressDetail = progressDetail;
        setProgress(fraction);
        invalidate();
    }

    void showReady(String state, String headline, String note, String detail, String[] rail) {
        enter(READY, state, headline);
        this.note = note;
        this.detail = detail;
        if (rail != null) this.rail = rail;
        setProgress(-1f);
        invalidate();
    }

    void showEmpty(String state, String headline, String note, String primary, String secondary) {
        enter(EMPTY, state, headline);
        this.note = note;
        this.primary = primary;
        this.secondary = secondary;
        setProgress(-1f);
        invalidate();
    }

    void showError(String state, String headline, String errorTitle, String errorBody, String primary, String secondary) {
        enter(ERROR, state, headline);
        this.errorTitle = errorTitle;
        this.errorBody = errorBody;
        this.primary = primary;
        this.secondary = secondary;
        setProgress(-1f);
        invalidate();
    }

    /** What the Rendering mode page draws: the mode written now, the GPU as the driver reports it, and Vulkan's last refusal. */
    void openRenderPage() {
        setPage(PAGE_RENDER);
    }

    void setRenderState(int mode, String gpu, String note) {
        this.renderMode = mode;
        this.gpuText = gpu == null ? "" : gpu;
        this.vulkanNote = note == null ? "" : note;
        invalidate();
    }

    void showSettings(String state, String headline, String note, boolean lodsOn, int lodDistance, int lodReal) {
        this.state = state;
        this.headline = headline;
        this.note = note;
        this.lodsOn = lodsOn;
        this.lodDistance = lodDistance;
        this.lodReal = lodReal;
        settingsOpen = true;
        setPage(PAGE_SETTINGS);
        transitionStart = SystemClock.uptimeMillis();
        invalidate();
    }

    private void enter(int newMode, String newState, String newHeadline) {
        mode = newMode;
        state = newState;
        headline = newHeadline;
        transitionStart = SystemClock.uptimeMillis();
    }

    private void setProgress(float fraction) {
        progress = fraction;
        if (fraction < 0f) shownProgress = -1f;
    }

    private void setPage(int next) {
        if (next == page) return;
        pageFrom = page;
        page = next;
        settingsOpen = page == PAGE_SETTINGS;
        pageStart = SystemClock.uptimeMillis();
        drawerOpen = false;
        invalidate();
        if (actions != null) actions.onPageChanged(page);
    }

    // ------------------------------------------------------------------ geometry

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        layout(w, h);
        final float enter = ease(since(transitionStart, 220));
        enterAmount = enter;
        canvas.drawColor(kBg);
        drawContent(canvas, w, h);
        if (wide) drawRail(canvas, h);
        else if (drawerOpen) drawDrawer(canvas, h);
        else drawDrawerButton(canvas);
        if (moving()) postInvalidateOnAnimation();
    }

    private void layout(int w, int h) {
        final float hDp = h / density;
        scale = Math.max(0.72f, Math.min(1.15f, hDp / 380f)) * (userScale / 100f);
        wide = w >= h * 1.15f;
        railW = wide ? Math.round(w * RAIL_FRACTION) : Math.round(w * 0.78f);
        rowH = Math.max(dp(40), h * ROW_FRACTION);
        navTop = dp(74);
        for (int i = 0; i < NAV.length; ++i) {
            navRects[i].set(0, navTop + i * rowH, railW, navTop + (i + 1) * rowH);
        }
        final float accountH = Math.max(dp(52), h * 0.127f);
        accountRect.set(0, h - accountH, railW, h);
        final float pad = wide ? Math.round(w * 0.055f) : dp(18);
        contentX = wide ? railW + pad : pad;
        contentRight = w - pad;
        contentW = contentRight - contentX;
        bottomBarTop = h - Math.max(dp(64), h * 0.145f);
        final float buttonW = Math.max(dp(150), contentW * 0.32f);
        final float buttonH = Math.max(dp(46), (h - bottomBarTop) * 0.62f);
        playRect.set(contentRight - buttonW, bottomBarTop + ((h - bottomBarTop) - buttonH) / 2f, contentRight,
                bottomBarTop + ((h - bottomBarTop) - buttonH) / 2f + buttonH);
        drawerRect.set(dp(14), dp(12), dp(14) + dp(40), dp(12) + dp(40));

        // the buttons of the pages, placed once per layout
        final float listTop = navTop + dp(40);
        primaryRect.set(contentX, bottomBarTop - dp(120), contentX + Math.min(contentW, dp(360)), bottomBarTop - dp(64));
        secondaryRect.set(contentX, bottomBarTop - dp(56), contentRight, bottomBarTop - dp(16));
        final float half = (contentW - dp(10)) / 2f;
        openFolderRect.set(contentX, listTop, contentX + half, listTop + dp(46));
        pickFolderRect.set(contentX + half + dp(10), listTop, contentRight, listTop + dp(46));
        musicRect.set(contentX, listTop + dp(56), contentRight, listTop + dp(90));
        shaderFolderRect.set(contentX, bottomBarTop - dp(70), contentX + Math.min(contentW, dp(360)), bottomBarTop - dp(24));
        modsFolderRect.set(contentX, bottomBarTop - dp(70), contentX + Math.min(contentW, dp(360)), bottomBarTop - dp(24));
        settingRects.clear();
        final float tileW = (contentW - dp(10)) / 2f;
        for (int i = 0; i < 6; ++i) {
            final float left = contentX + (i % 2) * (tileW + dp(10));
            final float top = navTop + dp(24) + (i / 2) * dp(72);
            settingRects.add(new RectF(left, top, left + tileW, top + dp(66)));
        }

        // The Rendering mode page: one card per mode, full width, each as tall as its own description needs. Two lines
        // where the room allows, one where it does not, so nothing overlaps and nothing is cut in the middle of a word.
        renderCards.clear();
        renderLines.clear();
        final String[] notes = renderNotes();
        final float descWidth = contentW - dp(62);
        final float cardsTop = renderTop();
        final float room = Math.max(dp(40), bottomBarTop - dp(58) - cardsTop);
        for (int pass = 2; pass >= 1; --pass) {
            final List<List<String>> lines = new ArrayList<List<String>>();
            float total = 0f;
            for (String note : notes) {
                final List<String> wrapped = wrap(note, 10, sans, 0f, descWidth);
                final List<String> kept = new ArrayList<String>(wrapped.subList(0, Math.min(wrapped.size(), pass)));
                if (wrapped.size() > kept.size()) {  // (the rest of the sentence, cut at a character with an ellipsis)
                    final StringBuilder rest = new StringBuilder();
                    for (int i = pass - 1; i < wrapped.size(); ++i) rest.append(i > pass - 1 ? " " : "").append(wrapped.get(i));
                    kept.set(pass - 1, ellipsis(rest.toString(), 10, descWidth));
                }
                lines.add(kept);
                total += cardHeight(kept.size()) + dp(8);
            }
            if (total > room && pass > 1) continue;
            float y = cardsTop;
            for (List<String> kept : lines) {
                final float height = cardHeight(kept.size());
                renderCards.add(new RectF(contentX, y, contentRight, y + height));
                renderLines.add(kept);
                y += height + dp(8);
            }
            final float cancelTop = Math.min(y + dp(2), bottomBarTop - dp(48));
            cancelRect.set(contentX, cancelTop, contentX + Math.min(contentW, dp(150)), cancelTop + dp(40));
            break;
        }
    }

    /** A card's height for the number of description lines it carries. */
    private float cardHeight(int lines) { return dp(9) + dp(15) + dp(3) + lines * dp(12) + dp(9); }

    /** Where the Rendering mode cards start: under the page's own title, its line, and the GPU line. */
    private float renderTop() { return dp(80); }

    /** The three modes this build knows, and the one line each that says what it is. */
    private String[] renderNotes() {
        return new String[]{
                "The phone's own OpenGL ES driver. Shader packs need desktop GL, so they stay off here.",
                vulkanNote.isEmpty()
                        ? "Falcon's own Vulkan renderer. If it cannot start, the game says why and draws with OpenGL ES."
                        : vulkanNote,
                "Desktop OpenGL through Vulkan. It is the separate Falcon Zink test app, not this one.",
        };
    }

    private boolean moving() {
        return since(transitionStart, 220) < 1f || since(pageStart, 200) < 1f
                || Math.abs(progress - shownProgress) > 0.002f || progress < 0f;
    }

    private static float ease(float t) {
        final float c = 1.70158f;
        return 1f + (c + 1f) * (float) Math.pow(t - 1, 3) + c * (float) Math.pow(t - 1, 2);
    }

    private float since(long start, long span) {
        return Math.max(0f, Math.min(1f, (SystemClock.uptimeMillis() - start) / (float) span));
    }

    // ------------------------------------------------------------------ the sidebar

    private void drawRail(Canvas canvas, int h) {
        paint.setColor(kRail);
        canvas.drawRect(0, 0, railW, h, paint);
        stroke.setColor(kLine);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1));
        canvas.drawLine(railW - dp(0.5f), 0, railW - dp(0.5f), h, stroke);
        stroke.setStyle(Paint.Style.FILL);
        drawMark(canvas, dp(18), dp(16), dp(22));
        text(canvas, "FALCON", dp(48), dp(33), 15, kText, sansBold, 0.14f);
        for (int i = 0; i < NAV.length; ++i) {
            drawRow(canvas, i, navRects[i]);
        }
        drawAccount(canvas);
    }

    private void drawDrawer(Canvas canvas, int h) {
        paint.setColor(0xCC000000);
        canvas.drawRect(0, 0, getWidth(), h, paint);
        drawRail(canvas, h);
    }

    private void drawDrawerButton(Canvas canvas) {
        stroke.setColor(kLine2);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1));
        canvas.drawRect(drawerRect, stroke);
        stroke.setStyle(Paint.Style.FILL);
        paint.setColor(kMuted);
        for (int i = 0; i < 3; ++i) {
            canvas.drawRect(drawerRect.left + dp(11), drawerRect.top + dp(13) + i * dp(6), drawerRect.right - dp(11),
                    drawerRect.top + dp(14) + i * dp(6), paint);
        }
    }

    private void drawRow(Canvas canvas, int index, RectF rect) {
        final boolean selected = index == page;
        final boolean pressed = pressedId == 100 + index;
        if (selected || pressed) {
            paint.setColor(selected ? kPanel : kPanel2);
            canvas.drawRect(rect, paint);
        }
        if (selected) {
            paint.setColor(kBrand);
            canvas.drawRect(rect.left, rect.top, rect.left + dp(3), rect.bottom, paint);
        }
        stroke.setColor(kLine);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1));
        canvas.drawLine(rect.left, rect.bottom - dp(0.5f), rect.right, rect.bottom - dp(0.5f), stroke);
        stroke.setStyle(Paint.Style.FILL);
        drawIcon(canvas, index, rect.left + dp(20), rect.centerY());
        text(canvas, NAV[index], rect.left + dp(42), rect.centerY() + dp(4.5f), 13, selected ? kText : kText2, sans, 0.02f);
    }

    private void drawIcon(Canvas canvas, int index, float cx, float cy) {
        stroke.setColor(index == page ? kText2 : kMuted);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1.2f));
        final float s = dp(5);
        switch (index) {
            case PAGE_PLAY:
                paint.setColor(index == page ? kText2 : kMuted);
                canvas.drawPath(trianglePath(cx - s * 0.7f, cy, s), paint);
                break;
            case PAGE_MODS:
                for (int i = 0; i < 4; ++i) {
                    final float x = cx - s + (i % 2) * s * 1.4f, y = cy - s + (i / 2) * s * 1.4f;
                    canvas.drawRect(x, y, x + s * 0.8f, y + s * 0.8f, stroke);
                }
                break;
            case PAGE_SHADERS:
                canvas.drawCircle(cx, cy, s * 0.9f, stroke);
                canvas.drawLine(cx - s * 1.6f, cy + s * 1.4f, cx + s * 1.6f, cy + s * 1.4f, stroke);
                break;
            case PAGE_LOGS:
                for (int i = -1; i <= 1; ++i) canvas.drawLine(cx - s * 1.4f, cy + i * s * 0.9f, cx + s * 1.4f, cy + i * s * 0.9f, stroke);
                break;
            default:
                for (int i = -1; i <= 1; ++i) {
                    canvas.drawLine(cx - s * 1.4f, cy + i * s * 1.1f, cx + s * 1.4f, cy + i * s * 1.1f, stroke);
                    canvas.drawCircle(cx + (i == 0 ? s * 0.7f : -s * 0.6f), cy + i * s * 1.1f, dp(1.6f), stroke);
                }
                break;
        }
        stroke.setStyle(Paint.Style.FILL);
    }

    private void drawAccount(Canvas canvas) {
        paint.setColor(kPanel);
        canvas.drawRect(accountRect, paint);
        stroke.setColor(kLine);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1));
        canvas.drawLine(accountRect.left, accountRect.top + dp(0.5f), accountRect.right, accountRect.top + dp(0.5f), stroke);
        stroke.setStyle(Paint.Style.FILL);
        final float size = Math.min(dp(34), accountRect.height() * 0.58f);
        final RectF avatar = new RectF(accountRect.left + dp(16), accountRect.centerY() - size / 2,
                accountRect.left + dp(16) + size, accountRect.centerY() + size / 2);
        paint.setColor(kPanel3);
        canvas.drawRect(avatar, paint);
        text(canvas, "PL", avatar.centerX() - measure("PL", 11, sansBold, 0.02f) / 2, avatar.centerY() + dp(4), 11, kText2, sansBold, 0.02f);
        text(canvas, playerName(), avatar.right + dp(12), accountRect.centerY() - dp(2), 13, kText, sansBold, 0.01f);
        text(canvas, "Offline profile", avatar.right + dp(12), accountRect.centerY() + dp(14), 10, kMuted, sans, 0.01f);
    }

    private String playerName() {
        for (String line : rail) {
            if (line != null && line.startsWith("PLAYER ")) return line.substring(7).trim();
        }
        return "Player";
    }

    // ------------------------------------------------------------------ the content

    private void drawContent(Canvas canvas, int w, int h) {
        final float t = ease(since(pageStart, 200));
        final int direction = page >= pageFrom ? 1 : -1;
        drawMountain(canvas, w, h);
        final int saved = canvas.saveLayerAlpha(0, 0, w, h, (int) (255 * (0.35f + 0.65f * t)));
        canvas.translate((1f - t) * dp(14) * direction, 0f);
        if (page != PAGE_RENDER) drawHeader(canvas);  // (the Rendering mode page carries its own title instead)
        if (page == PAGE_MODS) drawMods(canvas);
        else if (page == PAGE_SHADERS) drawShaders(canvas);
        else if (page == PAGE_LOGS) drawLogs(canvas);
        else if (page == PAGE_SETTINGS) drawSettings(canvas);
        else if (page == PAGE_RENDER) drawRender(canvas);
        else drawPlayPage(canvas);
        canvas.restoreToCount(saved);
        drawBottomBar(canvas, h);
    }

    private void drawHeader(Canvas canvas) {
        final float wordDp = Math.max(30f, dpToWidth(0.075f));   // (a dp figure: text() applies the density itself)
        text(canvas, "FALCON", contentX, navTop + dp(wordDp * 0.8f), wordDp, kText, sansBold, 0.04f);
        text(canvas, "Minecraft, rebuilt in C++.", contentX + dp(2), navTop + dp(wordDp * 0.8f) + dp(18),
                Math.max(11f, wordDp * 0.24f), kMuted, sans, 0.01f);
    }

    /** A fraction of the content width, in dp - what every size in this file is measured in. */
    private float dpToWidth(float fraction) { return (contentW / (density * scale)) * fraction; }

    /** Where the page content starts: under the wordmark, never on top of it. */
    private float contentTop() {
        final float wordDp = Math.max(30f, dpToWidth(0.075f));
        return navTop + dp(wordDp * 0.8f) + dp(18) + dp(34);
    }

    /** The stepped mountain behind everything: blocks, not a gradient, with one bright square upper right. */
    private void drawMountain(Canvas canvas, int w, int h) {
        final float base = bottomBarTop;
        final float floorY = contentTop();
        final float blockW = Math.max(dp(10), contentW / 46f);
        final int count = (int) Math.ceil((wide ? w : contentW) / blockW);
        final int seed = 7;
        for (int i = 0; i < count; ++i) {
            final float noise = ((i * 37 + seed * 11) % 13) / 13f;
            final float ridge = (float) Math.abs(Math.sin((i + seed) * 0.42f));
            final float height = (0.05f + 0.42f * ridge * (0.6f + 0.4f * noise)) * (base - floorY);
            final float left = contentX + i * blockW;
            if (left > (wide ? w : contentRight)) break;
            final float top = base - height;
            paint.setColor((i % 3 == 0) ? kPanel2 : kPanel);
            canvas.drawRect(left, top, left + blockW + 1, base, paint);
            paint.setColor(kPanel3);
            canvas.drawRect(left, top, left + blockW + 1, top + dp(2), paint);
        }
        // one bright square, upper right, and a few small ones drifting above the ridge. Not on the Rendering mode page: there
        // the cards cover that corner, and a bright square behind them reads as part of a card, hanging off its edge.
        if (page != PAGE_RENDER) {
            paint.setColor(kBrand);
            final float sq = dp(26);
            canvas.drawRect((wide ? w : contentRight) - sq - dp(30), navTop + dp(56), (wide ? w : contentRight) - dp(30), navTop + dp(56) + sq, paint);
            paint.setColor(kPanel3);
            for (int i = 0; i < 5; ++i) {
                final float x = contentX + contentW * (0.42f + 0.11f * i);
                final float y = navTop + dp(40) + ((i * 23) % 70);
                canvas.drawRect(x, y, x + dp(4), y + dp(4), paint);
            }
        }
    }

    private void drawPlayPage(Canvas canvas) {
        float y = contentTop();
        paint.setColor(kBrand);
        canvas.drawRect(contentX, y, contentX + dp(22) * Math.max(0.08f, enterAmount), y + dp(2), paint);
        y += dp(16);
        text(canvas, state.toUpperCase(Locale.US), contentX, y, 10, kMuted, mono, 0.26f);
        y += dp(20);
        final float headSize = Math.max(18f, dpToWidth(0.03f));
        for (String line : wrap(headline, headSize, sans, -0.01f, contentW)) {
            text(canvas, line, contentX, y, headSize, kText, sans, -0.01f);
            y += headSize * 1.2f;
        }
        y += dp(10);

        if (mode == WORKING) {
            y = drawProgress(canvas, y);
            for (String line : wrap(note, 12, sans, 0f, contentW)) {
                text(canvas, line, contentX, y + dp(12), 12, kMuted, sans, 0f);
                y += dp(18);
            }
        } else if (mode == ERROR) {
            final float cardTop = y;
            float inner = y + dp(18);
            paint.setColor(kPanel);
            final List<String> body = wrap(errorBody, 12, sans, 0f, contentW - dp(28));
            final float cardH = dp(18) + dp(14) + body.size() * dp(18) + dp(14);
            canvas.drawRect(contentX, cardTop, contentRight, cardTop + cardH, paint);
            paint.setColor(kRed);
            canvas.drawRect(contentX, cardTop, contentX + dp(2), cardTop + cardH, paint);
            text(canvas, errorTitle.toUpperCase(Locale.US), contentX + dp(14), inner, 10, kRed, mono, 0.18f);
            inner += dp(18);
            for (String line : body) {
                text(canvas, line, contentX + dp(14), inner + dp(10), 12, kMuted, sans, 0f);
                inner += dp(18);
            }
            y = cardTop + cardH + dp(14);
            drawButton(canvas, primaryRect, primary, true, pressedId == 3);
            text(canvas, secondary, contentX, secondaryRect.centerY(), 11, kMuted, sans, 0f);
        } else {
            for (String line : wrap(note, 12, sans, 0f, contentW)) {
                text(canvas, line, contentX, y + dp(12), 12, kMuted, sans, 0f);
                y += dp(18);
            }
            if (!detail.isEmpty()) {
                y += dp(4);
                for (String line : wrap(detail, 10, mono, 0.04f, contentW)) {
                    text(canvas, line, contentX, y + dp(10), 10, kMuted, mono, 0.04f);
                    y += dp(16);
                }
            }
            if (mode == EMPTY) {
                drawButton(canvas, primaryRect, primary, true, pressedId == 3);
                text(canvas, secondary, contentX, secondaryRect.centerY(), 11, kMuted, sans, 0f);
            }
        }
    }

    private float drawProgress(Canvas canvas, float y) {
        if (progress >= 0f) {
            if (shownProgress < 0f) shownProgress = 0f;
            shownProgress += (progress - shownProgress) * 0.22f;
        }
        final float barY = y + dp(6);
        paint.setColor(kPanel2);
        canvas.drawRect(contentX, barY, contentRight, barY + dp(4), paint);
        if (shownProgress >= 0f) {
            paint.setColor(kBrand);
            canvas.drawRect(contentX, barY, contentX + contentW * Math.min(1f, shownProgress), barY + dp(4), paint);
        } else {
            final float t = (SystemClock.uptimeMillis() % 1400L) / 1400f;
            final float w = contentW * 0.28f;
            final float x = contentX + (contentW + w) * t - w;
            canvas.save();
            canvas.clipRect(contentX, barY, contentRight, barY + dp(4));
            paint.setColor(kBrand);
            canvas.drawRect(x, barY, x + w, barY + dp(4), paint);
            canvas.restore();
        }
        text(canvas, progressLabel, contentX, barY + dp(22), 10, kMuted, mono, 0.04f);
        if (!progressDetail.isEmpty()) {
            final float width = measure(progressDetail, 10, mono, 0.04f);
            text(canvas, progressDetail, contentRight - width, barY + dp(22), 10, kMuted, mono, 0.04f);
        }
        return barY + dp(34);
    }

    private void drawMods(Canvas canvas) {
        float y = pageTitle(canvas, "Mods", modsFolder.isEmpty() ? "" : modsFolder);
        if (modFiles.length == 0) {
            text(canvas, "No mods installed.", contentX, y + dp(12), 12, kMuted, sans, 0f);
            y += dp(28);
            text(canvas, "Falcon runs .wasm mods. Put them in the mods folder.", contentX, y + dp(12), 11, kMuted, sans, 0f);
        } else {
            for (String file : modFiles) {
                if (y > bottomBarTop - dp(90)) break;
                paint.setColor(kPanel);
                canvas.drawRect(contentX, y, contentRight, y + dp(34), paint);
                text(canvas, file, contentX + dp(12), y + dp(22), 12, kText2, mono, 0.02f);
                y += dp(38);
            }
        }
        drawButton(canvas, modsFolderRect, "Open the mods folder", false, pressedId == 36);
    }

    private void drawShaders(Canvas canvas) {
        float y = pageTitle(canvas, "Shaders", "");
        final List<String> note = wrap(shaderState, 12, sans, 0f, contentW - dp(28));
        final float cardH = dp(38) + note.size() * dp(18) + dp(12);
        paint.setColor(kPanel);
        canvas.drawRect(contentX, y, contentRight, y + cardH, paint);
        paint.setColor(desktopGl ? kBrand : kOff);
        canvas.drawCircle(contentX + dp(18), y + dp(20), dp(4), paint);
        text(canvas, desktopGl ? "DESKTOP GL AVAILABLE" : "NOT AVAILABLE HERE", contentX + dp(32), y + dp(24), 10,
                desktopGl ? kText : kMuted, mono, 0.18f);
        float noteY = y + dp(38);
        for (String line : note) {
            text(canvas, line, contentX + dp(14), noteY + dp(10), 12, kMuted, sans, 0f);
            noteY += dp(18);
        }
        drawButton(canvas, shaderFolderRect, "Open the shaderpacks folder", false, pressedId == 39);
    }

    private void drawLogs(Canvas canvas) {
        float y = pageTitle(canvas, "Logs", "");
        if (logText.isEmpty()) {
            text(canvas, "No log yet. It appears after the first launch.", contentX, y + dp(12), 12, kMuted, sans, 0f);
            return;
        }
        final String[] lines = logText.split("\n");
        final float lineH = dp(14);
        final int fit = Math.max(1, (int) ((bottomBarTop - dp(20) - y) / lineH));
        final int start = Math.max(0, lines.length - fit);
        for (int i = start; i < lines.length; ++i) {
            final String line = ellipsis(lines[i], 9.5f, contentW);
            text(canvas, line, contentX, y + (i - start + 1) * lineH, 9.5f, kMuted, mono, 0.02f);
        }
    }

    private void drawRender(Canvas canvas) {
        text(canvas, "Rendering mode", contentX, dp(34), Math.max(17f, dpToWidth(0.024f)), kText, sans, -0.01f);
        text(canvas, "Uses the phone's own GPU driver. Applies on the next launch.", contentX, dp(54), 10.5f, kMuted, mono, 0.02f);
        final String gpu = gpuText.isEmpty() ? "GPU: reading the driver..." : gpuText;
        text(canvas, ellipsis(gpu, 9.5f, contentW - dp(4), mono), contentX, dp(70), 9.5f, kMuted, mono, 0.01f);
        final String[] titles = {"OpenGL ES", "Vulkan / experimental", "Vulkan / Zink test"};
        for (int i = 0; i < renderCards.size() && i < titles.length; ++i) {
            final RectF rect = renderCards.get(i);
            final boolean selected = renderMode == i;
            final boolean available = i < 2;  // (the Zink path is another app: the card says so instead of vanishing)
            paint.setColor(selected ? kPanel3 : kPanel2);
            canvas.drawRect(rect, paint);
            stroke.setColor(selected ? kBrand : kLine);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(selected ? dp(1.5f) : dp(1));
            canvas.drawRect(rect.left + dp(1), rect.top + dp(1), rect.right - dp(1), rect.bottom - dp(1), stroke);
            stroke.setStyle(Paint.Style.FILL);
            final float cx = rect.left + dp(24), cy = rect.top + dp(9) + dp(9);
            stroke.setColor(selected ? kBrand : (available ? kMuted : kOff));
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1.4f));
            canvas.drawCircle(cx, cy, dp(7), stroke);
            stroke.setStyle(Paint.Style.FILL);
            if (selected) {
                paint.setColor(kBrand);
                canvas.drawCircle(cx, cy, dp(3.6f), paint);
            }
            text(canvas, titles[i], rect.left + dp(44), rect.top + dp(9) + dp(11), 12f, available ? kText : kMuted, sans, 0.01f);
            final List<String> lines = i < renderLines.size() ? renderLines.get(i) : new ArrayList<String>();
            float lineY = rect.top + dp(9) + dp(15) + dp(3) + dp(9);
            for (String line : lines) {
                text(canvas, line, rect.left + dp(44), lineY, 10, kMuted, sans, 0f);
                lineY += dp(12);
            }
        }
        paint.setColor(pressedId == 43 ? kPanel3 : kPanel2);
        canvas.drawRect(cancelRect, paint);
        stroke.setColor(kLine);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1));
        canvas.drawRect(cancelRect, stroke);
        stroke.setStyle(Paint.Style.FILL);
        text(canvas, "Cancel", cancelRect.centerX() - measure("Cancel", 12, sans, 0f) / 2, cancelRect.centerY() + dp(4), 12, kText2, sans, 0f);
    }

    private void drawSettings(Canvas canvas) {
        float y = pageTitle(canvas, "Settings", "Written before the world opens.");
        final String[] labels = {"LODs", "LOD reach", "Real terrain", "UI scale", "Game folder", "Rendering mode"};
        final String[] values = {
                lodsOn ? "on" : "off",
                lodDistance + " chunks",
                lodReal <= 0 ? "off" : lodReal + " chunks",
                userScale + "%",
                "open",
                renderMode == 1 ? "Vulkan" : "OpenGL ES",
        };
        for (int i = 0; i < settingRects.size(); ++i) {
            final RectF rect = settingRects.get(i);
            final boolean pressed = pressedId == 30 + i;
            paint.setColor(pressed ? kPanel3 : kPanel);
            canvas.drawRect(rect, paint);
            if (i == 0) {
                paint.setColor(lodsOn ? kBrand : kOff);
                canvas.drawRect(rect.left + dp(12), rect.top + dp(12), rect.left + dp(24), rect.top + dp(24), paint);
            }
            text(canvas, labels[i], rect.left + dp(12), rect.top + dp(20), 10, kMuted, mono, 0.16f);
            final float width = measure(values[i], 12, sans, 0f);
            text(canvas, values[i], rect.right - dp(12) - width, rect.bottom - dp(14), 12, kText2, sans, 0f);
        }
        text(canvas, "Everything else is in the game's own Video Settings.", contentX, settingRects.get(5).bottom + dp(16),
                11, kMuted, sans, 0f);
    }

    private float pageTitle(Canvas canvas, String title, String subtitle) {
        float y = contentTop() - dp(34);
        paint.setColor(kBrand);
        canvas.drawRect(contentX, y, contentX + dp(22) * Math.max(0.08f, enterAmount), y + dp(2), paint);
        y += dp(18);
        text(canvas, title, contentX, y + dp(14), Math.max(18f, dpToWidth(0.026f)), kText, sans, -0.01f);
        y += dp(30);
        if (subtitle != null && !subtitle.isEmpty()) {
            text(canvas, ellipsis(subtitle, 10.5f, contentW), contentX, y + dp(10), 10.5f, kMuted, mono, 0.02f);
            y += dp(20);
        }
        return y;
    }

    private void drawBottomBar(Canvas canvas, int h) {
        paint.setColor(kRail);
        canvas.drawRect(0, bottomBarTop, getWidth(), h, paint);
        stroke.setColor(kLine);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1));
        canvas.drawLine(0, bottomBarTop + dp(0.5f), getWidth(), bottomBarTop + dp(0.5f), stroke);
        stroke.setStyle(Paint.Style.FILL);
        final String who = "Offline profile · " + playerName();
        text(canvas, who, contentX, bottomBarTop + (h - bottomBarTop) / 2f + dp(4), 11, kMuted, sans, 0.01f);
        drawPlayButton(canvas, pressedId == 1);
    }

    private void drawPlayButton(Canvas canvas, boolean pressed) {
        paint.setColor(kBrandDark);   // the lip under the button, as the original launcher draws it
        canvas.drawRect(playRect.left, playRect.top + dp(6), playRect.right, playRect.bottom + dp(6), paint);
        paint.setColor(pressed ? kBrandHover : kBrand);
        canvas.drawRect(playRect.left, playRect.top, playRect.right, playRect.bottom, paint);
        final float size = Math.max(dp(15), playRect.height() * 0.34f);
        final float width = measure("PLAY", size, sansBold, 0.16f);
        text(canvas, "PLAY", playRect.centerX() - width / 2, playRect.centerY() + size * 0.36f, size, 0xFFFFFFFF, sansBold, 0.16f);
    }

    private void drawButton(Canvas canvas, RectF rect, String label, boolean filled, boolean pressed) {
        if (filled) {
            paint.setColor(pressed ? kBrandHover : kBrand);
            canvas.drawRect(rect, paint);
            text(canvas, label, rect.left + dp(16), rect.centerY() + dp(4), 12, 0xFFFFFFFF, sansBold, 0.06f);
        } else {
            paint.setColor(pressed ? kPanel2 : kPanel);
            canvas.drawRect(rect, paint);
            stroke.setColor(pressed ? kBrand : kLine2);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(1));
            canvas.drawRect(rect, stroke);
            stroke.setStyle(Paint.Style.FILL);
            text(canvas, label, rect.left + dp(16), rect.centerY() + dp(4), 12, kText2, sans, 0.04f);
        }
    }

    private void drawMark(Canvas canvas, float x, float y, float size) {
        if (mark != null) {
            canvas.drawBitmap(mark, null, new RectF(x, y, x + size, y + size), paint);
            return;
        }
        paint.setColor(kBrand);
        canvas.drawRect(x, y, x + size, y + size, paint);
    }

    private android.graphics.Path trianglePath(float cx, float cy, float r) {
        final android.graphics.Path path = new android.graphics.Path();
        path.moveTo(cx - r * 0.7f, cy - r);
        path.lineTo(cx + r, cy);
        path.lineTo(cx - r * 0.7f, cy + r);
        path.close();
        return path;
    }

    // ------------------------------------------------------------------ text

    private void text(Canvas canvas, String value, float x, float y, float size, int color, Typeface face, float spacing) {
        paint.setColor(color);
        paint.setTypeface(face);
        paint.setTextSize(size * density * scale);
        paint.setLetterSpacing(spacing);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawText(value, x, y, paint);
        paint.setLetterSpacing(0f);
    }

    private float measure(String value, float size, Typeface face, float spacing) {
        paint.setTypeface(face);
        paint.setTextSize(size * density * scale);
        paint.setLetterSpacing(spacing);
        final float width = paint.measureText(value);
        paint.setLetterSpacing(0f);
        return width;
    }

    private List<String> wrap(String value, float size, Typeface face, float spacing, float maxWidth) {
        final List<String> lines = new ArrayList<String>();
        if (value == null || value.isEmpty()) return lines;
        for (String paragraph : value.split("\n")) {
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                final String candidate = line.length() == 0 ? word : line + " " + word;
                if (measure(candidate, size, face, spacing) > maxWidth && line.length() > 0) {
                    lines.add(line.toString());
                    line = new StringBuilder(word);
                } else {
                    line = new StringBuilder(candidate);
                }
            }
            lines.add(line.toString());
        }
        return lines;
    }

    private String ellipsis(String value, float size, float maxWidth) {
        return ellipsis(value, size, maxWidth, sans);
    }

    /** The same, in the face the text is actually drawn in: a monospaced line measures wider than the sans one. */
    private String ellipsis(String value, float size, float maxWidth, Typeface face) {
        if (measure(value, size, face, 0f) <= maxWidth) return value;
        String cut = value;
        while (cut.length() > 4 && measure(cut + "…", size, face, 0f) > maxWidth) cut = cut.substring(0, cut.length() - 1);
        return cut + "…";
    }

    // ------------------------------------------------------------------ the finger

    private int hitId(float x, float y) {
        final boolean railVisible = wide || drawerOpen;
        if (!wide && !drawerOpen && drawerRect.contains(x, y)) return 5;
        if (!wide && drawerOpen && x > railW) return 5;   // (a tap outside the drawer closes it)
        if (railVisible) {
            for (int i = 0; i < navRects.length; ++i) {
                if (navRects[i].contains(x, y)) return 100 + i;
            }
            if (x < railW) return 0;
        }
        if (playRect.contains(x, y)) return 1;
        if (page == PAGE_RENDER) {
            for (int i = 0; i < renderCards.size(); ++i) {
                if (renderCards.get(i).contains(x, y)) return 40 + i;
            }
            if (cancelRect.contains(x, y)) return 43;
            return 0;
        }
        if (page == PAGE_SETTINGS) {
            for (int i = 0; i < settingRects.size(); ++i) {
                if (settingRects.get(i).contains(x, y)) return 30 + i;
            }
            return 0;
        }
        if (page == PAGE_MODS) {
            if (modsFolderRect.contains(x, y)) return 36;
            return 0;
        }
        if (page == PAGE_SHADERS) {
            if (shaderFolderRect.contains(x, y)) return 39;
            return 0;
        }
        if (page == PAGE_PLAY) {
            if ((mode == EMPTY || mode == ERROR) && primaryRect.contains(x, y)) return 3;
            if ((mode == EMPTY || mode == ERROR) && secondaryRect.contains(x, y)) return 4;
        }
        return 0;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final float x = event.getX();
        final float y = event.getY();
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            pressedId = hitId(x, y);
            pressStart = SystemClock.uptimeMillis();
            invalidate();
            return true;
        }
        if (event.getAction() == MotionEvent.ACTION_CANCEL) {
            pressedId = 0;
            invalidate();
            return true;
        }
        if (event.getAction() != MotionEvent.ACTION_UP) return true;
        final int id = hitId(x, y);
        final int pressed = pressedId;
        pressedId = 0;
        invalidate();
        if (id == 0 || id != pressed) return true;
        if (id == 5) {
            drawerOpen = !drawerOpen;
        } else if (id >= 100) {
            setPage(id - 100);
        } else if (id == 1) {
            if (actions != null && !busy) actions.onPlay();
        } else if (id == 3) {
            if (actions != null && !busy) actions.onPrimary();
        } else if (id == 4) {
            if (actions != null && !busy) actions.onSecondary();
        } else if (id == 36) {
            if (actions != null) actions.onOpenFolder("mods");
        } else if (id == 39) {
            if (actions != null) actions.onOpenFolder("shaders");
        } else if (id >= 30 && id <= 35) {
            final int row = id - 30;
            if (row == 0) {
                lodsOn = !lodsOn;
                if (actions != null) actions.onSettingsChanged("lods", lodsOn ? 1 : 0);
            } else if (row == 1 && lodsOn) {
                lodDistance = cycle(LOD_DISTANCES, lodDistance);
                if (actions != null) actions.onSettingsChanged("distance", lodDistance);
            } else if (row == 2 && lodsOn) {
                lodReal = cycle(LOD_REAL, lodReal);
                if (actions != null) actions.onSettingsChanged("real", lodReal);
            } else if (row == 3) {
                userScale = cycle(USER_SCALES, userScale);
                if (actions != null) actions.onSettingsChanged("scale", userScale);
            } else if (row == 4) {
                if (actions != null) actions.onOpenFolder("game");
            } else if (row == 5) {
                setPage(PAGE_RENDER);
            }
        } else if (id >= 40 && id <= 42) {
            final int chosen = id - 40;
            if (chosen < 2) {  // (the Zink path is another app: its card explains that and does nothing)
                renderMode = chosen;
                if (actions != null) actions.onRenderMode(chosen);
                invalidate();
            }
        } else if (id == 43) {
            setPage(PAGE_SETTINGS);
        }
        return true;
    }

    private static int cycle(int[] values, int current) {
        for (int i = 0; i < values.length; ++i) {
            if (values[i] == current) return values[(i + 1) % values.length];
        }
        return values[0];
    }
}
