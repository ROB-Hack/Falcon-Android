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
import java.util.Locale;
import java.util.List;

/**
 * The launcher's surface, drawn flat in Falcon's own colours: black, hairlines, one red, square corners, figures in a
 * monospace face (upstream's site palette: bg #08090b, line #1e2025 / #2c2e35, text #ededed / #a3a6ae / #6f737c, red
 * #f0392f, red-hi #ff5a50, ink #0a0a0a, radius 0).
 *
 * It owns the screen instead of sitting in a corner of it. A phone held sideways gets two zones: a rail with the
 * identity, the player and the two status rows, and an action zone where the state, the headline and the buttons are -
 * type sized from the height of the screen, not from a design's pixels. A phone held upright gets the same pieces in
 * one column. Everything moves only while the launcher is on screen: press states, a state that slides in, a bar that
 * eases to its value, a slow pulse under PLAY.
 */
final class LauncherView extends View {
    interface Actions {
        void onPlay();
        void onPrimary();    // the red button when the state is not ready (download, retry)
        void onSecondary();  // the quiet way out under it (choose a folder, or the other way out)
        void onMenu();
        void onMenuItem(int index);
        void onPickFolder();          // Files: the folder the game files live in
        void onMusic(boolean on);     // Files: the optional music and discs
        void onOpenFolder(String which);  // Files and Shaders: hand a folder to the phone ("game" or "shaders")
        void onPageChanged(int page);     // the settings page loads its values when it comes forward
        void onSettingsChanged(String key, int value);  // "lods" 0/1, "distance" chunks, "real" chunks
    }

    static final int EMPTY = 0;
    static final int WORKING = 1;
    static final int READY = 2;
    static final int ERROR = 3;

    private static final int BG = 0xFF08090B;
    private static final int PANEL = 0xFF0E0F12;
    private static final int LINE = 0xFF1E2025;
    private static final int LINE2 = 0xFF2C2E35;
    private static final int TEXT = 0xFFEDEDED;
    private static final int MUTED = 0xFFA3A6AE;
    private static final int DIM = 0xFF6F737C;
    private static final int RED = 0xFFF0392F;
    private static final int RED_HI = 0xFFFF5A50;
    private static final int INK = 0xFF0A0A0A;

    private static final String[] MENU = {"Settings", "Choose a folder", "Download the game files", "Add music and discs", "Close"};

    // Type in dp at scale 1, which is a 380dp-tall screen: the scale follows the height, so a short screen shrinks the
    // whole composition instead of squeezing one column and leaving the rest empty.
    private static final float HEADLINE = 34f, NOTE = 15f, DETAIL = 12f, LABEL = 10f, BUTTON = 17f, LINK = 14f, FOOTER = 10f;

    private static final long TRANSITION_MS = 240, PRESS_MS = 110;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface sans = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface sansBold = Typeface.create("sans-serif", Typeface.BOLD);
    private final Typeface mono = Typeface.create("monospace", Typeface.NORMAL);
    private Bitmap mark;
    private float density = 2f;

    private int mode = EMPTY;
    private String state = "First run";
    private String headline = "No game files yet.";
    private String note = "Falcon fetches the game from Mojang's own servers. No account, no sign-in.";
    private String detail = "";
    private String[] rail = {"PLAYER Player", "FILES none yet", "SOURCE -"};
    private String progressLabel = "";
    private String progressDetail = "";
    private float progress = -1f;
    private String errorTitle = "";
    private String errorBody = "";
    private String primary = "Download the game files";
    private String secondary = "Choose a folder you already have";
    private boolean menuOpen;
    private boolean busy;
    private boolean soundsReadyHint = true;
    private boolean desktopGl;
    private boolean settingsOpen;
    private int modeBeforeSettings = EMPTY;
    private boolean lodsOn = true;
    private int lodDistance = 64;
    private int lodReal;
    private Actions actions;

    // animation
    private long transitionStart = -100000L;
    private long pressStart = -100000L;
    private int pressedId;
    private float shownProgress = -1f;
    private float enterAmount = 1f;

    // geometry
    private boolean wide;
    private float scale = 1f;
    private float railW, mainX, mainW, mainRight;
    private float contentAlpha = 1f, contentLift;
    private final RectF playRect = new RectF();
    private final RectF menuRect = new RectF();
    private final RectF primaryRect = new RectF();
    private final RectF secondaryRect = new RectF();
    private final RectF lodRowRect = new RectF();
    private final RectF shaderRowRect = new RectF();
    private final RectF playerRect = new RectF();
    private final List<RectF> menuItems = new ArrayList<RectF>();
    private final List<RectF> settingRects = new ArrayList<RectF>();
    // the rail: four pages, and the pill that glides to the one in front
    private static final int PAGE_PLAY = 0, PAGE_FILES = 1, PAGE_SHADERS = 2, PAGE_SETTINGS = 3;
    private static final String[] NAV = {"PLAY", "FILES", "SHADERS", "SETTINGS"};
    private static final long PAGE_MS = 220;
    private int page = PAGE_PLAY, pageFrom = PAGE_PLAY;
    private long pageStart = -100000L;
    private float navBarTop;
    private final RectF[] navRects = {new RectF(), new RectF(), new RectF(), new RectF()};
    private final RectF filesFolderRect = new RectF();
    private final RectF filesPickRect = new RectF();
    private final RectF filesMusicRect = new RectF();
    private final RectF shaderFolderRect = new RectF();
    private String[][] fileRows = new String[0][];
    private String shaderState = "Not available on this driver.";
    private int userScale = 100;
    private boolean musicOn;
    private String savedState = "", savedHeadline = "", savedNote = "";
    private final List<String> headlineLines = new ArrayList<String>();
    private final List<String> noteLines = new ArrayList<String>();
    private final List<String> errorLines = new ArrayList<String>();
    private final List<String> detailLines = new ArrayList<String>();
    private final List<String> lodNoteLines = new ArrayList<String>();
    private final List<String> shaderNoteLines = new ArrayList<String>();
    private final List<String> footerLines = new ArrayList<String>();

    LauncherView(Context context) {
        super(context);
        setBackgroundColor(BG);
        density = getResources().getDisplayMetrics().density;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, dpRaw(0.6f)));
        try {
            InputStream in = context.getAssets().open("mark.png");
            mark = BitmapFactory.decodeStream(in);
            in.close();
        } catch (IOException ignored) {
            mark = null;
        }
    }

    private float dp(float value) { return value * density * scale; }
    private float dpRaw(float value) { return value * density; }

    // ---- what the activity tells it ------------------------------------------------------------

    void showWorking(String state, String headline, String progressLabel, String progressDetail, float fraction) {
        if (settingsOpen) {  // (a download that starts while Settings is open takes the page back with its own words)
            settingsOpen = false;
            page = PAGE_PLAY;
            note = savedNote;
        }
        enter(WORKING, state, headline);
        this.progressLabel = progressLabel;
        this.progressDetail = progressDetail;
        setProgress(fraction);
        this.menuOpen = false;
        invalidate();
    }

    void showReady(String state, String headline, String note, String detail, String[] rail) {
        enter(READY, state, headline);
        this.note = note;
        this.detail = detail;
        this.rail = rail;
        setProgress(-1f);
        this.menuOpen = false;
        invalidate();
    }

    void showEmpty(String state, String headline, String note, String primary, String secondary) {
        enter(EMPTY, state, headline);
        this.note = note;
        this.primary = primary;
        this.secondary = secondary;
        setProgress(-1f);
        this.menuOpen = false;
        invalidate();
    }

    void showError(String state, String headline, String errorTitle, String errorBody, String primary, String secondary) {
        enter(ERROR, state, headline);
        this.errorTitle = errorTitle;
        this.errorBody = errorBody;
        this.primary = primary;
        this.secondary = secondary;
        setProgress(-1f);
        this.menuOpen = false;
        invalidate();
    }

    private void enter(int newMode, String newState, String newHeadline) {
        if (newMode != mode) transitionStart = SystemClock.uptimeMillis();
        mode = newMode;
        state = newState;
        headline = newHeadline;
    }

    private void setProgress(float fraction) {
        progress = fraction;
        if (fraction < 0f) shownProgress = -1f;
    }

    void setRail(String[] rail) { this.rail = rail; invalidate(); }
    void setBusy(boolean busy) { this.busy = busy; invalidate(); }
    void setCapabilities(boolean desktopGl) { this.desktopGl = desktopGl; invalidate(); }
    void setMusicAvailable(boolean available) { soundsReadyHint = available; }
    void setMusicWanted(boolean on) { musicOn = on; invalidate(); }
    void setActions(Actions actions) { this.actions = actions; }
    void setFiles(String[][] rows) { fileRows = rows == null ? new String[0][] : rows; invalidate(); }
    void setShaderStatus(String text) { if (text != null) shaderState = text; invalidate(); }
    void setUserScale(int percent) { userScale = Math.max(70, Math.min(150, percent)); invalidate(); }
    int userScale() { return userScale; }
    int page() { return page; }
    void setPage(int next) {
        if (next == page) return;
        pageFrom = page;
        page = next;
        settingsOpen = page == PAGE_SETTINGS;
        if (settingsOpen) modeBeforeSettings = mode;
        pageStart = SystemClock.uptimeMillis();
        transitionStart = pageStart;
        invalidate();
        if (actions != null) actions.onPageChanged(page);
    }
    void toggleMenu() { menuOpen = !menuOpen; invalidate(); }
    boolean menuOpen() { return menuOpen; }

    void showSettings(String state, String headline, String note, boolean lodsOn, int lodDistance, int lodReal) {
        if (!settingsOpen) {
            modeBeforeSettings = mode;
            savedState = this.state;
            savedHeadline = this.headline;
            savedNote = this.note;
        }
        settingsOpen = true;
        page = PAGE_SETTINGS;
        this.state = state;
        this.headline = headline;
        this.note = note;
        this.lodsOn = lodsOn;
        this.lodDistance = lodDistance;
        this.lodReal = lodReal;
        this.menuOpen = false;
        this.openRow = -1;
        transitionStart = SystemClock.uptimeMillis();
        invalidate();
    }

    private void restorePageState() {
        settingsOpen = false;
        mode = modeBeforeSettings;
        state = savedState;
        headline = savedHeadline;
        note = savedNote;
    }

    private void closeSettings() {
        settingsOpen = false;
        page = PAGE_PLAY;
        pageFrom = PAGE_SETTINGS;
        pageStart = SystemClock.uptimeMillis();
        transitionStart = pageStart;
        invalidate();
    }

    private static final int[] LOD_DISTANCES = {64, 96, 128, 192};
    private static final int[] USER_SCALES = {85, 100, 115, 130};
    private static final int[] LOD_REAL = {0, 16, 32, 48, 64};

    private static int cycle(int[] values, int current) {
        for (int i = 0; i < values.length; ++i) if (values[i] == current) return values[(i + 1) % values.length];
        return values[0];
    }

    // ---- the clock -----------------------------------------------------------------------------

    private static float ease(float t) {
        t = Math.max(0f, Math.min(1f, t));
        final float inv = 1f - t;
        return 1f - inv * inv * inv;
    }

    private float since(long start, long span) { return Math.max(0f, Math.min(1f, (SystemClock.uptimeMillis() - start) / (float) span)); }

    private boolean moving() {
        if (since(transitionStart, TRANSITION_MS) < 1f) return true;
        if (since(pressStart, PRESS_MS) < 1f) return true;
        if (mode == WORKING && !settingsOpen) return true;
        if (mode == READY && !settingsOpen) return true;  // (the slow pulse under PLAY)
        return false;
    }

    // ---- layout --------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(BG);
        final int w = getWidth();
        final int h = getHeight();
        layout(w, h);
        final float enter = ease(since(transitionStart, TRANSITION_MS));
        enterAmount = enter;
        contentAlpha = 0.2f + 0.8f * enter;
        contentLift = (1f - enter) * dp(8);
        draw(canvas, w, h);
        if (menuOpen) drawMenu(canvas);
        if (moving()) postInvalidateOnAnimation();
    }

    private void layout(int w, int h) {
        wide = w >= h * 1.35f;
        final float hDp = h / density;
        scale = Math.max(0.72f, Math.min(1.15f, hDp / 380f)) * (userScale / 100f);

        final float margin = dpRaw(18);
        final float barBottom = h - dpRaw(6);
        navBarTop = barBottom - dp(54);
        final float cell = (w - 2 * margin) / NAV.length;
        for (int i = 0; i < NAV.length; ++i) {
            navRects[i].set(margin + i * cell, navBarTop, margin + (i + 1) * cell, barBottom);
        }
        if (wide) {
            railW = Math.round(w * 0.36f);
            mainX = railW + dpRaw(22);
            mainRight = w - margin;
            mainW = mainRight - mainX;
        } else {
            railW = 0;
            mainX = margin;
            mainRight = w - margin;
            mainW = mainRight - mainX;
        }

        headlineLines.clear();
        headlineLines.addAll(wrap(headline, HEADLINE, sans, -0.01f, mainW));
        noteLines.clear();
        noteLines.addAll(wrap(note, NOTE, sans, 0f, mainW));
        errorLines.clear();
        if (!errorBody.isEmpty()) errorLines.addAll(wrap(errorBody, DETAIL + 1, sans, 0f, mainW - dp(14)));
        detailLines.clear();
        if (!detail.isEmpty()) detailLines.addAll(wrap(detail, DETAIL, mono, 0.04f, mainW));
        lodNoteLines.clear();
        lodNoteLines.addAll(wrap(lodNote(), DETAIL, sans, 0f, mainW - dp(10)));
        shaderNoteLines.clear();
        shaderNoteLines.addAll(wrap(shaderNote(), DETAIL, sans, 0f, mainW - dp(10)));
        footerLines.clear();
        footerLines.addAll(wrap(footerText(), FOOTER, mono, 0.08f, wide ? railW - dpRaw(36) : mainW));

        // the rail: identity at the top, the player under it, the status rows at the bottom
        final float railLeft = dpRaw(18);
        final float railRight = wide ? railW - dpRaw(18) : mainRight;
        if (wide) {
            playerRect.set(railLeft, h * 0.36f, railRight, h * 0.36f + dp(56));
            final float rowsBottom = navBarTop - dp(8);
            shaderRowRect.set(railLeft, rowsBottom - dp(44), railRight, rowsBottom);
            lodRowRect.set(railLeft, shaderRowRect.top - dp(44), railRight, shaderRowRect.top);
            menuRect.set(mainRight - dp(58), dpRaw(16), mainRight, dpRaw(16) + dp(36));
        } else {
            playerRect.set(railLeft, dpRaw(16) + dp(46) + dp(8), railRight, dpRaw(16) + dp(46) + dp(8) + dp(56));
            menuRect.set(mainRight - dp(58), dpRaw(16), mainRight, dpRaw(16) + dp(36));
        }

        // the action zone: its blocks, then the whole block is centred in the height it has
        float y = 0f;
        y += dp(2) + dp(10);                                     // the red bar and the state label
        y += dp(LABEL) + dp(14);
        y += headlineLines.size() * dp(HEADLINE * 1.16f) + dp(16);

        settingRects.clear();
        if (settingsOpen) {
            final float gap = dp(10);
            final float tileW = (mainW - gap) / 2f;
            settingRects.clear();
            for (int i = 0; i < 6; ++i) {
                final float left = mainX + (i % 2) * (tileW + gap);
                final float tileTop = y + (i / 2) * dp(70);
                settingRects.add(new RectF(left, tileTop, left + tileW, tileTop + dp(64)));
            }
            y += 3 * dp(70) + dp(4);
        } else if (mode == READY) {
            playRect.set(mainX, y, mainX + Math.min(mainW, dp(420)), y + dp(60));
            y = playRect.bottom + dp(14);
            y += noteLines.size() * dp(NOTE * 1.45f);
            if (!detailLines.isEmpty()) y += dp(6) + detailLines.size() * dp(DETAIL * 1.45f);
        } else if (mode == WORKING) {
            y += dp(2) + dp(28);
            y += noteLines.size() * dp(NOTE * 1.45f);
        } else {
            if (!errorBody.isEmpty()) {
                y += dp(16) + errorLines.size() * dp((DETAIL + 1) * 1.45f) + dp(14);
            } else {
                y += noteLines.size() * dp(NOTE * 1.45f) + dp(6);
            }
            primaryRect.set(mainX, y, mainX + Math.min(mainW, dp(420)), y + dp(56));
            y = primaryRect.bottom + dp(4);
            secondaryRect.set(mainX, y, mainRight, y + dp(48));
            y = secondaryRect.bottom;
        }
        final float blockHeight = y;
        final float top = wide
                ? Math.max(dpRaw(24), (navBarTop - dp(12) - blockHeight) / 2f)
                : Math.max(dpRaw(72), Math.min(playerRect.bottom + dp(22), navBarTop - dp(10) - blockHeight));
        final float shift = top;  // the action zone starts here

        // store the offset in the unused fields of the rects' owner: recompute the rectangles at the final place
        layoutActionZone(shift);
    }

    /** Places the action zone's rectangles for the block's final vertical position. */
    private void layoutActionZone(float top) {
        float y = top;
        y += dp(2) + dp(10);
        y += dp(LABEL) + dp(14);
        y += headlineLines.size() * dp(HEADLINE * 1.16f) + dp(16);
        actionTop = top;
        settingRects.clear();
        if (settingsOpen) {
            final float gap = dp(10);
            final float tileW = (mainW - gap) / 2f;
            settingRects.clear();
            for (int i = 0; i < 6; ++i) {
                final float left = mainX + (i % 2) * (tileW + gap);
                final float tileTop = y + (i / 2) * dp(70);
                settingRects.add(new RectF(left, tileTop, left + tileW, tileTop + dp(64)));
            }
            y += 3 * dp(70) + dp(4);
        } else if (mode == READY) {
            playRect.set(mainX, y, mainX + Math.min(mainW, dp(420)), y + dp(60));
            y = playRect.bottom + dp(14);
            y += noteLines.size() * dp(NOTE * 1.45f);
            if (!detailLines.isEmpty()) y += dp(6) + detailLines.size() * dp(DETAIL * 1.45f);
        } else if (mode == WORKING) {
            y += dp(2) + dp(28);
            y += noteLines.size() * dp(NOTE * 1.45f);
        } else {
            if (!errorBody.isEmpty()) {
                y += dp(16) + errorLines.size() * dp((DETAIL + 1) * 1.45f) + dp(14);
            } else {
                y += noteLines.size() * dp(NOTE * 1.45f) + dp(6);
            }
            primaryRect.set(mainX, y, mainX + Math.min(mainW, dp(420)), y + dp(56));
            y = primaryRect.bottom + dp(4);
            secondaryRect.set(mainX, y, mainRight, y + dp(48));
            y = secondaryRect.bottom;
        }
        actionBottom = y;
    }

    private float actionTop, actionBottom;

    private String lodNote() {
        return "Distant terrain beyond the loaded chunks, drawn as simplified columns. On by default; the switch and its reach are in "
                + "Video Settings > LODs. On a phone it is the cheap way to see far: it makes no chunks of its own.";
    }

    private String shaderNote() {
        return desktopGl
                ? "This is the test build: it asks Mesa's Zink for desktop OpenGL through the phone's Vulkan driver, which is what a "
                        + "shader pack needs. If the driver refuses, the game says so when it starts."
                : "A shader pack needs desktop OpenGL 3.3 and GLSL 330. The phone's OpenGL ES driver has neither, so packs are "
                        + "switched off in this build (the Shaders page says so). The Zink test build is the one that can try.";
    }

    private String footerText() {
        StringBuilder text = new StringBuilder("v1.5.2 · 26.4");
        for (String line : rail) {
            if (line == null || line.isEmpty()) continue;
            text.append(" · ").append(line.replace("PLAYER ", "").replace("FILES ", "").replace("SOURCE ", ""));
        }
        return text.toString();
    }

    // ---- drawing -------------------------------------------------------------------------------

    private void draw(Canvas canvas, int w, int h) {
        if (wide) {
            // the rail: a hairline, the identity, the player, the status rows, the version
            stroke.setColor(LINE);
            canvas.drawLine(railW, dpRaw(10), railW, h - dpRaw(10), stroke);
            drawIdentity(canvas, dpRaw(18), dpRaw(16));
            drawPlayerRow(canvas);
            drawFooter(canvas, dpRaw(18), railW - dpRaw(36), (int) navBarTop);
        } else {
            drawIdentity(canvas, mainX, dpRaw(16));
            drawPlayerRow(canvas);
            drawFooter(canvas, mainX, mainW, (int) navBarTop);
        }
        drawPage(canvas);
        drawNav(canvas, w, h);
    }

    /** The page in front, sliding in from the side it was entered from, over the page it replaced. */
    private void drawPage(Canvas canvas) {
        final float t = ease(since(pageStart, PAGE_MS));
        final int direction = page >= pageFrom ? 1 : -1;
        if (page == PAGE_FILES || page == PAGE_SHADERS) {
            final int saved = canvas.saveLayerAlpha(0f, 0f, getWidth(), navBarTop, (int) (255 * (0.25f + 0.75f * t)));
            canvas.translate((1f - t) * dp(16) * direction, 0f);
            if (page == PAGE_FILES) drawFiles(canvas);
            else drawShaders(canvas);
            canvas.restoreToCount(saved);
        } else {
            drawActionZone(canvas);
        }
    }

    /** A heading over a stack of rows: the label on the left, the fact on the right, a hairline between. */
    private float drawRows(Canvas canvas, float top, String[][] rows, float rowH, float limit) {
        float y = top;
        for (String[] row : rows) {
            if (row.length > 1 && row[0].toLowerCase(Locale.US).contains("folder")) continue;  // (drawn as the page's own line)
            if (y + rowH > limit) break;   // (a short screen shows the rows that fit, not a stack running under the rail)
            final String label = row[0], value = row.length > 1 ? row[1] : "";
            text(canvas, label.toUpperCase(), mainX, y + rowH * 0.36f, LABEL + 1, MUTED, mono, 0.18f);
            if (!value.isEmpty()) {
                text(canvas, ellipsis(value, DETAIL + 2, mainW - dp(70)), mainX, y + rowH * 0.76f, DETAIL + 2, TEXT, sans, 0f);
            }
            y += rowH;
            stroke.setColor(LINE);
            canvas.drawLine(mainX, y, mainRight, y, stroke);
        }
        return y;
    }

    private String ellipsis(String value, float size, float maxWidth) {
        if (measure(value, size, sans, 0f) <= maxWidth) return value;
        String cut = value;
        while (cut.length() > 4 && measure(cut + "…", size, sans, 0f) > maxWidth) cut = cut.substring(0, cut.length() - 1);
        return cut + "…";
    }

    private void drawHeading(Canvas canvas, String eyebrow, String title, float top) {
        float y = top;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(RED);
        canvas.drawRect(mainX, y, mainX + dp(26) * Math.max(0.06f, enterAmount), y + dp(2), paint);
        y += dp(2) + dp(10);
        text(canvas, eyebrow, mainX, y + dp(LABEL), LABEL, DIM, mono, 0.26f);
        y += dp(LABEL) + dp(14);
        for (String line : wrap(title, HEADLINE - 6, sans, -0.01f, mainW)) {
            text(canvas, line, mainX, y + dp(HEADLINE - 6), HEADLINE - 6, TEXT, sans, -0.01f);
            y += dp((HEADLINE - 6) * 1.18f);
        }
    }

    /** Files: what the phone actually holds, and the two things he can do about it. */
    private void drawFiles(Canvas canvas) {
        final float start = dpRaw(16);
        float y = start;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(RED);
        canvas.drawRect(mainX, y, mainX + dp(26) * Math.max(0.06f, enterAmount), y + dp(2), paint);
        y += dp(2) + dp(8);
        text(canvas, "ON THIS PHONE", mainX, y + dp(LABEL), LABEL, DIM, mono, 0.26f);
        y += dp(LABEL) + dp(12);
        text(canvas, "The game files", mainX, y + dp(24), 24, TEXT, sans, -0.01f);
        y += dp(24) + dp(6);
        // the folder itself, in one line under the title: the row it used to be took half the page
        String folder = "";
        for (String[] row : fileRows) {
            if (row.length > 1 && row[0].toLowerCase(Locale.US).contains("folder")) folder = row[1];
        }
        if (!folder.isEmpty()) {
            text(canvas, ellipsis(folder, DETAIL - 1, mainW), mainX, y + dp(DETAIL), DETAIL - 1, MUTED, mono, 0.02f);
            y += dp(DETAIL * 1.6f);
        }
        y += dp(8);

        final float actionsH = dp(6) + dp(46) + dp(4) + dp(30);
        final float room = Math.max(dp(60), navBarTop - dp(8) - y - actionsH);
        final int count = Math.max(1, fileRows.length - (folder.isEmpty() ? 0 : 1));
        final float rowH = Math.max(dp(32), Math.min(dp(42), room / count));
        y = drawRows(canvas, y, fileRows, rowH, navBarTop - dp(8) - actionsH);

        final float gap = dp(8);
        final float halfW = (mainW - gap) / 2f;
        filesFolderRect.set(mainX, y + dp(6), mainX + halfW, y + dp(6) + dp(46));
        drawButton(canvas, filesFolderRect, "OPEN THE FOLDER", pressedId == 36);
        filesPickRect.set(mainX + halfW + gap, y + dp(6), mainRight, y + dp(6) + dp(46));
        drawButton(canvas, filesPickRect, "USE A FOLDER", pressedId == 37);
        filesMusicRect.set(mainX, filesPickRect.bottom + dp(6), mainRight, filesPickRect.bottom + dp(6) + dp(34));
        final float boxSize = dp(16);
        final RectF box = new RectF(mainX, filesMusicRect.centerY() - boxSize / 2, mainX + boxSize, filesMusicRect.centerY() + boxSize / 2);
        if (musicOn) {
            paint.setColor(RED);
            canvas.drawRect(box, paint);
        } else {
            stroke.setColor(LINE2);
            canvas.drawRect(box, stroke);
        }
        text(canvas, "Music and discs", mainX + boxSize + dp(12), filesMusicRect.centerY() + dp(4), LINK - 1,
                musicOn ? TEXT : MUTED, sans, 0f);
        final String state = musicOn ? (soundsReadyHint ? "downloading" : "on the phone") : "optional";
        final float width = measure(state, DETAIL - 1, mono, 0.04f);
        text(canvas, state, mainRight - width, filesMusicRect.centerY() + dp(4), DETAIL - 1, DIM, mono, 0.04f);
    }

    /** Shaders: the honest state of this driver, and the folder the packs go in. */
    private void drawShaders(Canvas canvas) {
        final float start = dpRaw(18);
        drawHeading(canvas, "SHADERS", "Shader packs", start);
        float y = start + dp(2) + dp(10) + dp(LABEL) + dp(14) + dp((HEADLINE - 6) * 1.18f) + dp(14);

        final java.util.List<String> note = wrap(shaderState, DETAIL, sans, 0f, mainW - dp(32));
        final float cardH = dp(40) + note.size() * dp(DETAIL * 1.5f) + dp(10);
        paint.setColor(PANEL);
        canvas.drawRect(mainX, y, mainRight, y + cardH, paint);
        stroke.setColor(desktopGl ? RED : LINE2);
        canvas.drawRect(mainX, y, mainRight, y + cardH, stroke);
        paint.setColor(desktopGl ? RED : DIM);
        canvas.drawCircle(mainX + dp(18), y + dp(20), dp(4), paint);
        text(canvas, desktopGl ? "DESKTOP GL AVAILABLE" : "NOT AVAILABLE HERE", mainX + dp(32), y + dp(24), LABEL + 1,
                desktopGl ? RED_HI : MUTED, mono, 0.18f);
        float noteY = y + dp(40);
        for (String line : note) {
            text(canvas, line, mainX + dp(16), noteY + dp(DETAIL), DETAIL, MUTED, sans, 0f);
            noteY += dp(DETAIL * 1.5f);
        }
        y += cardH + dp(12);

        final float buttonTop = Math.min(y, navBarTop - dp(8) - dp(52));
        shaderFolderRect.set(mainX, buttonTop, mainX + Math.min(mainW, dp(420)), buttonTop + dp(52));
        drawButton(canvas, shaderFolderRect, "OPEN THE SHADERPACKS FOLDER", pressedId == 39);
    }

    /** The rail: four pages, the active one behind a pill that glides from the page it was to. */
    private void drawNav(Canvas canvas, int w, int h) {
        stroke.setColor(LINE);
        canvas.drawLine(dpRaw(18), navBarTop - dp(1), w - dpRaw(18), navBarTop - dp(1), stroke);
        final float t = ease(since(pageStart, PAGE_MS));
        final float from = navRects[pageFrom].centerX();
        final float to = navRects[page].centerX();
        final float cx = from + (to - from) * t;
        final float pillW = Math.min(navRects[page].width() - dp(8), dp(86));
        final float pillH = dp(32);
        final float pillTop = navBarTop + (navRects[0].height() - pillH) / 2f;
        paint.setColor(0x1AF0392F);
        canvas.drawRect(new RectF(cx - pillW / 2, pillTop, cx + pillW / 2, pillTop + pillH), paint);
        stroke.setColor(RED);
        canvas.drawRect(new RectF(cx - pillW / 2, pillTop, cx + pillW / 2, pillTop + pillH), stroke);
        for (int i = 0; i < NAV.length; ++i) {
            final boolean active = i == page;
            final float width = measure(NAV[i], LABEL + 1, mono, 0.16f);
            text(canvas, NAV[i], navRects[i].centerX() - width / 2, navRects[i].centerY() + dp(4), LABEL + 1,
                    active ? TEXT : DIM, mono, 0.16f);
        }
    }

    private void drawIdentity(Canvas canvas, float x, float top) {
        float cursor = x;
        if (mark != null) {
            final float size = dp(36);
            canvas.drawBitmap(mark, null, new RectF(cursor, top, cursor + size, top + size), paint);
            cursor += size + dp(12);
        }
        text(canvas, "FALCON", cursor, top + dp(23), 23, TEXT, sansBold, 0.12f);
        text(canvas, "MINECRAFT JAVA 26.4 · OFFLINE", cursor, top + dp(39), LABEL - 1, DIM, mono, 0.18f);
    }

    private void drawMenuButton(Canvas canvas) {
        menuRect.set(mainRight - dp(58), dpRaw(16), mainRight, dpRaw(16) + dp(36));
        final boolean pressed = pressedId == 5;
        if (pressed) {
            paint.setColor(PANEL);
            canvas.drawRect(menuRect, paint);
        }
        stroke.setColor(menuOpen || pressed || settingsOpen ? RED : LINE2);
        canvas.drawRect(menuRect, stroke);
        text(canvas, settingsOpen ? "BACK" : "MENU", menuRect.left + dp(12), menuRect.centerY() + dp(4), LABEL,
                menuOpen || pressed || settingsOpen ? RED_HI : MUTED, mono, 0.18f);
    }

    private void drawPlayerRow(Canvas canvas) {
        final float top = playerRect.top;
        final float size = dp(46);
        final RectF tile = new RectF(playerRect.left, top, playerRect.left + size, top + size);
        paint.setColor(PANEL);
        canvas.drawRect(tile, paint);
        stroke.setColor(LINE2);
        canvas.drawRect(tile, stroke);
        paint.setColor(DIM);
        canvas.drawRect(tile.centerX() - dp(7), top + dp(9), tile.centerX() + dp(7), top + dp(23), paint);
        canvas.drawRect(tile.centerX() - dp(11), top + dp(26), tile.centerX() + dp(11), top + dp(37), paint);
        text(canvas, "Player", playerRect.left + size + dp(12), top + dp(19), 16, TEXT, sansBold, 0f);
        text(canvas, "offline · no account", playerRect.left + size + dp(12), top + dp(36), DETAIL, DIM, mono, 0.04f);
    }

    /** The action zone: state, headline, the body of the current state, and the buttons that answer it. */
    private void drawActionZone(Canvas canvas) {
        final int saved = canvas.saveLayerAlpha(mainX - dp(4), actionTop + contentLift, mainRight + dp(4), actionBottom + contentLift,
                                                (int) (255 * contentAlpha));
        float y = actionTop + contentLift;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(RED);
        canvas.drawRect(mainX, y, mainX + dp(26) * Math.max(0.06f, enterAmount), y + dp(2), paint);
        y += dp(2) + dp(10);
        text(canvas, state.toUpperCase(), mainX, y + dp(LABEL), LABEL, DIM, mono, 0.26f);
        y += dp(LABEL) + dp(14);
        for (String line : headlineLines) {
            text(canvas, line, mainX, y + dp(HEADLINE), HEADLINE, TEXT, sans, -0.01f);
            y += dp(HEADLINE * 1.16f);
        }
        y += dp(16);

        if (settingsOpen) {
            drawSettingsRows(canvas);
        } else if (mode == READY) {
            drawPlay(canvas);
            y = playRect.bottom + dp(14);
            for (String line : noteLines) {
                text(canvas, line, mainX, y + dp(NOTE), NOTE, MUTED, sans, 0f);
                y += dp(NOTE * 1.45f);
            }
            if (!detailLines.isEmpty()) {
                y += dp(6);
                for (String line : detailLines) {
                    text(canvas, line, mainX, y + dp(DETAIL), DETAIL, DIM, mono, 0.04f);
                    y += dp(DETAIL * 1.45f);
                }
            }
        } else if (mode == WORKING) {
            drawProgress(canvas, y);
            y += dp(2) + dp(28);
            for (String line : noteLines) {
                text(canvas, line, mainX, y + dp(NOTE), NOTE, MUTED, sans, 0f);
                y += dp(NOTE * 1.45f);
            }
        } else {
            if (!errorBody.isEmpty()) {
                final float blockH = dp(16) + errorLines.size() * dp((DETAIL + 1) * 1.45f) + dp(14);
                paint.setColor(RED);
                canvas.drawRect(mainX, y, mainX + dp(2), y + blockH, paint);
                text(canvas, errorTitle.toUpperCase(), mainX + dp(14), y + dp(12), LABEL, RED_HI, mono, 0.18f);
                float lineY = y + dp(16);
                for (String line : errorLines) {
                    text(canvas, line, mainX + dp(14), lineY + dp(DETAIL + 1), DETAIL + 1, MUTED, sans, 0f);
                    lineY += dp((DETAIL + 1) * 1.45f);
                }
                y += blockH;
            } else {
                for (String line : noteLines) {
                    text(canvas, line, mainX, y + dp(NOTE), NOTE, MUTED, sans, 0f);
                    y += dp(NOTE * 1.45f);
                }
                y += dp(6);
            }
            drawButton(canvas, primaryRect, primary.toUpperCase(), pressedId == 3);
            text(canvas, secondary, mainX, secondaryRect.centerY() + dp(5), LINK, MUTED, sans, 0f);
            stroke.setColor(LINE2);
            final float linkW = Math.min(mainW, measure(secondary, LINK, sans, 0f));
            canvas.drawLine(mainX, secondaryRect.centerY() + dp(12), mainX + linkW, secondaryRect.centerY() + dp(12), stroke);
        }
        canvas.restoreToCount(saved);
    }

    private void drawPlay(Canvas canvas) {
        final boolean pressed = pressedId == 1;
        paint.setColor(busy ? LINE2 : (pressed ? RED_HI : RED));
        canvas.drawRect(playRect, paint);
        triangle(canvas, playRect.left + dp(28), playRect.centerY(), dp(8), busy ? DIM : INK);
        text(canvas, "PLAY", playRect.left + dp(52), playRect.centerY() + dp(6), BUTTON + 3, busy ? DIM : INK, sansBold, 0.16f);
        final float t = (SystemClock.uptimeMillis() % 2600L) / 2600f;
        final float w = playRect.width() * 0.32f;
        final float x = playRect.left + (playRect.width() + w) * t - w;
        canvas.save();
        canvas.clipRect(playRect.left, playRect.bottom - dp(2), playRect.right, playRect.bottom);
        paint.setColor(pressed ? INK : RED_HI);
        canvas.drawRect(x, playRect.bottom - dp(2), x + w, playRect.bottom, paint);
        canvas.restore();
    }

    private void drawProgress(Canvas canvas, float y) {
        if (progress >= 0f) {
            if (shownProgress < 0f) shownProgress = 0f;
            shownProgress += (progress - shownProgress) * 0.22f;
            if (Math.abs(progress - shownProgress) < 0.002f) shownProgress = progress;
        }
        paint.setColor(LINE2);
        canvas.drawRect(mainX, y, mainRight, y + dp(3), paint);
        if (shownProgress >= 0f) {
            paint.setColor(RED);
            canvas.drawRect(mainX, y, mainX + mainW * Math.min(1f, shownProgress), y + dp(3), paint);
        } else {
            final float t = (SystemClock.uptimeMillis() % 1400L) / 1400f;
            final float w = mainW * 0.28f;
            final float x = mainX + (mainW + w) * t - w;
            canvas.save();
            canvas.clipRect(mainX, y, mainRight, y + dp(3));
            paint.setColor(RED);
            canvas.drawRect(x, y, x + w, y + dp(3), paint);
            canvas.restore();
        }
        y += dp(3) + dp(8);
        text(canvas, progressLabel, mainX, y + dp(DETAIL), DETAIL, DIM, mono, 0.04f);
        if (!progressDetail.isEmpty()) {
            final float width = measure(progressDetail, DETAIL, mono, 0.04f);
            text(canvas, progressDetail, mainRight - width, y + dp(DETAIL), DETAIL, DIM, mono, 0.04f);
        }
    }

    private void drawButton(Canvas canvas, RectF rect, String label, boolean pressed) {
        if (pressed) {
            paint.setColor(RED);
            canvas.drawRect(rect, paint);
            text(canvas, label, rect.left + dp(20), rect.centerY() + dp(5), BUTTON - 1, INK, sansBold, 0.1f);
        } else {
            stroke.setColor(busy ? LINE2 : RED);
            canvas.drawRect(rect, stroke);
            text(canvas, label, rect.left + dp(20), rect.centerY() + dp(5), BUTTON - 1, busy ? DIM : RED_HI, sansBold, 0.1f);
        }
    }

    private void drawSettingsRows(Canvas canvas) {
        final String[] labels = {"LODS", "LOD REACH", "REAL TERRAIN", "UI SCALE", "GAME FOLDER", "SHADERS"};
        final String[] values = {
                lodsOn ? "on" : "off",
                lodDistance + " chunks",
                lodReal <= 0 ? "off" : lodReal + " chunks",
                userScale + "%",
                "tap to open",
                desktopGl ? "desktop GL" : "this driver",
        };
        final boolean[] live = {true, lodsOn, lodsOn, true, true, false};
        for (int i = 0; i < settingRects.size() && i < labels.length; ++i) {
            final RectF rect = settingRects.get(i);
            final boolean pressed = pressedId == (30 + i);
            paint.setColor(pressed ? 0x22F0392F : PANEL);
            canvas.drawRect(rect, paint);
            stroke.setColor(pressed ? RED : LINE);
            canvas.drawRect(rect, stroke);
            text(canvas, labels[i], rect.left + dp(12), rect.top + dp(20), LABEL, live[i] ? MUTED : DIM, mono, 0.18f);
            final String value = values[i];
            final float width = measure(value, DETAIL + 3, sans, 0f);
            text(canvas, value, rect.right - dp(12) - width, rect.bottom - dp(14), DETAIL + 3, live[i] ? TEXT : DIM, sans, 0f);
            if (i == 0) {  // the switch, drawn as a small box that fills when it is on
                final float size = dp(14);
                final RectF box = new RectF(rect.right - dp(12) - size, rect.top + dp(9), rect.right - dp(12), rect.top + dp(9) + size);
                if (lodsOn) {
                    paint.setColor(RED);
                    canvas.drawRect(box, paint);
                } else {
                    stroke.setColor(LINE2);
                    canvas.drawRect(box, stroke);
                }
            }
        }
        float y = settingRects.isEmpty() ? actionTop : settingRects.get(settingRects.size() - 1).bottom + dp(12);
        for (String line : wrap("Written before the world opens. Everything else is in the game's own Video Settings.", DETAIL, sans, 0f, mainW)) {
            text(canvas, line, mainX, y + dp(DETAIL), DETAIL, DIM, sans, 0f);
            y += dp(DETAIL * 1.5f);
        }
    }

    private void drawRow(Canvas canvas, RectF rect, int id, String label, String value, boolean on) {
        final boolean pressed = pressedId == (10 + id);
        if (pressed || openRow == id) {
            paint.setColor(PANEL);
            canvas.drawRect(rect, paint);
        }
        stroke.setColor(openRow == id || pressed ? RED : LINE);
        canvas.drawLine(rect.left, rect.bottom, rect.right, rect.bottom, stroke);
        final float cx = rect.left + dp(5), cy = rect.centerY();
        paint.setStyle(on ? Paint.Style.FILL : Paint.Style.STROKE);
        paint.setColor(on ? RED : DIM);
        canvas.drawCircle(cx, cy, dp(3), paint);
        paint.setStyle(Paint.Style.FILL);
        text(canvas, label, rect.left + dp(16), rect.centerY() + dp(4), LABEL + 1, MUTED, mono, 0.2f);
        final float width = measure(value, DETAIL, sans, 0f);
        text(canvas, value, rect.right - dp(4) - width, rect.centerY() + dp(4), DETAIL, on ? TEXT : DIM, sans, 0f);
    }

    private void drawRowNote(Canvas canvas, float x, float top, List<String> lines) {
        float y = top;
        for (String line : lines) {
            text(canvas, line, x, y + dp(DETAIL), DETAIL, MUTED, sans, 0f);
            y += dp(DETAIL * 1.5f);
        }
    }

    private void drawFooter(Canvas canvas, float x, float width, int h) {
        float y = h - dpRaw(14) - footerLines.size() * dp(FOOTER * 1.5f);
        stroke.setColor(LINE);
        canvas.drawLine(x, y - dp(8), x + width, y - dp(8), stroke);
        for (String line : footerLines) {
            text(canvas, line, x, y + dp(FOOTER), FOOTER, DIM, mono, 0.08f);
            y += dp(FOOTER * 1.5f);
        }
    }

    private void drawMenu(Canvas canvas) {
        menuItems.clear();
        final float itemH = dp(52);
        final float top = menuRect.bottom + dp(6);
        final float left = mainX;
        final float right = mainRight;
        paint.setColor(PANEL);
        canvas.drawRect(left, top, right, top + itemH * MENU.length, paint);
        stroke.setColor(LINE2);
        canvas.drawRect(left, top, right, top + itemH * MENU.length, stroke);
        float y = top;
        for (int i = 0; i < MENU.length; ++i) {
            final boolean disabled = busy || (i == 3 && !soundsReadyHint);
            final boolean pressed = pressedId == (20 + i) && !disabled;
            if (pressed) {
                paint.setColor(RED);
                canvas.drawRect(left + dp(1), y + dp(1), right - dp(1), y + itemH - dp(1), paint);
            }
            if (i > 0) {
                stroke.setColor(LINE);
                canvas.drawLine(left, y, right, y, stroke);
            }
            menuItems.add(new RectF(left, y, right, y + itemH));
            text(canvas, MENU[i], left + dp(16), y + itemH / 2 + dp(5), NOTE, disabled ? DIM : (pressed ? INK : TEXT), sans, 0f);
            y += itemH;
        }
    }

    // ---- text helpers --------------------------------------------------------------------------

    private void text(Canvas canvas, String value, float x, float y, float size, int color, Typeface face, float spacing) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(face);
        paint.setTextSize(dp(size));
        paint.setColor(color);
        paint.setLetterSpacing(spacing);
        canvas.drawText(value, x, y, paint);
        paint.setLetterSpacing(0f);
    }

    private float measure(String value, float size, Typeface face, float spacing) {
        paint.setTypeface(face);
        paint.setTextSize(dp(size));
        paint.setLetterSpacing(spacing);
        final float width = paint.measureText(value);
        paint.setLetterSpacing(0f);
        return width;
    }

    private List<String> wrap(String value, float size, Typeface face, float spacing, float maxWidth) {
        final List<String> lines = new ArrayList<String>();
        if (value == null || value.isEmpty()) return lines;
        paint.setTypeface(face);
        paint.setTextSize(dp(size));
        paint.setLetterSpacing(spacing);
        for (String paragraph : value.split("\n")) {
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                if (word.isEmpty()) continue;
                final String candidate = line.length() == 0 ? word : line + " " + word;
                if (paint.measureText(candidate) > maxWidth && line.length() > 0) {
                    lines.add(line.toString());
                    line = new StringBuilder(word);
                } else {
                    line = new StringBuilder(candidate);
                }
            }
            if (line.length() > 0) lines.add(line.toString());
        }
        paint.setLetterSpacing(0f);
        return lines;
    }

    private void triangle(Canvas canvas, float cx, float cy, float r, int color) {
        android.graphics.Path path = new android.graphics.Path();
        path.moveTo(cx - r * 0.6f, cy - r);
        path.lineTo(cx + r, cy);
        path.lineTo(cx - r * 0.6f, cy + r);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    // ---- touch ---------------------------------------------------------------------------------

    private int openRow = -1;

    private int hitId(float x, float y) {
        for (int i = 0; i < navRects.length; ++i) {
            if (navRects[i].contains(x, y)) return 40 + i;
        }
        if (page == PAGE_FILES) {
            if (filesFolderRect.contains(x, y)) return 36;
            if (filesPickRect.contains(x, y)) return 37;
            if (filesMusicRect.contains(x, y)) return 38;
            return 0;
        }
        if (page == PAGE_SHADERS) {
            if (shaderFolderRect.contains(x, y)) return 39;
            return 0;
        }
        if (menuOpen) {
            for (int i = 0; i < menuItems.size(); ++i) {
                if (menuItems.get(i).contains(x, y)) return 20 + i;
            }
            return 0;
        }
        if (menuRect.contains(x, y)) return 5;
        if (settingsOpen) {
            for (int i = 0; i < settingRects.size(); ++i) {
                if (settingRects.get(i).contains(x, y)) return 30 + i;
            }
            if (primaryRect.contains(x, y)) return 35;
            return 0;
        }
        if (mode == READY && playRect.contains(x, y)) return 1;
        if ((mode == EMPTY || mode == ERROR) && primaryRect.contains(x, y)) return 3;
        if ((mode == EMPTY || mode == ERROR) && secondaryRect.contains(x, y)) return 4;
        if (lodRowRect.contains(x, y)) return 10;
        if (shaderRowRect.contains(x, y)) return 11;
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
        if (id == 0 || id != pressed) {
            if (menuOpen && id == 0) {
                menuOpen = false;
                invalidate();
            }
            return true;
        }
        if (id == 5) {
            if (settingsOpen) closeSettings();
            else if (actions != null) actions.onMenu();
        } else if (id == 35) {
            closeSettings();
        } else if (id >= 40) {
            setPage(id - 40);
        } else if (id == 36) {
            if (actions != null) actions.onOpenFolder("game");
        } else if (id == 37) {
            if (actions != null) actions.onPickFolder();
        } else if (id == 38) {
            musicOn = !musicOn;
            if (actions != null) actions.onMusic(musicOn);
            invalidate();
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
            }
            invalidate();
        } else if (id == 1) {
            if (actions != null && !busy) actions.onPlay();
        } else if (id == 3) {
            if (actions != null && !busy) actions.onPrimary();
        } else if (id == 4) {
            if (actions != null && !busy) actions.onSecondary();
        } else if (id == 10 || id == 11) {
            final int row = id - 10;
            openRow = openRow == row ? -1 : row;
            invalidate();
        } else if (id >= 20) {
            final int item = id - 20;
            final boolean disabled = busy || (item == 3 && !soundsReadyHint);
            if (!disabled && actions != null) actions.onMenuItem(item);
            else invalidate();
        }
        return true;
    }
}
