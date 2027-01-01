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

/**
 * The launcher's one screen: Falcon's own colours and rules (black, hairlines, one red, square corners, every figure in a
 * monospace face) laid out for a phone - one column, sized in dp from the viewport, paragraphs wrapped inside it, targets at
 * least 48dp tall - and alive: a press answers at once, a state change slides and fades in, a download's bar eases to its
 * value and sweeps when the value is not known yet, and the two capability rows open when they are touched.
 *
 * Every animation here runs only while this view is on screen (the launcher's own process, before the game starts): the
 * view asks for another frame only while something is moving, so nothing of it can cost a frame in the world.
 */
final class LauncherView extends View {
    interface Actions {
        void onPlay();
        void onPrimary();    // the red button when the state is not ready (download, retry)
        void onSecondary();  // the quiet way out under it (choose a folder, or the other way out)
        void onMenu();
        void onMenuItem(int index);
        void onSettingsChanged(String key, int value);  // "lods" 0/1, "distance" chunks, "real" chunks
    }

    static final int EMPTY = 0;      // nothing to play yet
    static final int WORKING = 1;    // downloading or unpacking
    static final int READY = 2;
    static final int ERROR = 3;

    // The palette, from the site.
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

    // Type sizes in dp, before the fit scale: a phone's sizes, not a desktop page's.
    private static final float HEADLINE = 26f, NOTE = 14f, DETAIL = 12f, LABEL = 10f, BUTTON = 16f, LINK = 13f, FOOTER = 10f;
    private static final float GAP_HEADER = 18f, GAP_BLOCK = 18f, GAP_BUTTON = 14f;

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
    private float progress = -1f;  // <0: no number to show
    private String errorTitle = "";
    private String errorBody = "";
    private String primary = "Download the game files";
    private String secondary = "Choose a folder you already have";
    private boolean menuOpen;
    private boolean busy;
    private boolean soundsReadyHint = true;
    private boolean desktopGl;  // (the test build presents desktop OpenGL through Zink: shader packs are possible there)
    private int openRow = -1;   // which capability row is open, -1 for none
    private boolean settingsOpen;
    private int modeBeforeSettings = EMPTY;
    private boolean lodsOn = true;
    private int lodDistance = 64;
    private int lodReal;
    private final List<RectF> settingRects = new ArrayList<RectF>();
    private Actions actions;

    // Animation state: all of it is read from the clock at draw time, so a frame that does not move draws nothing new.
    private long transitionStart = -100000L;
    private long pressStart = -100000L;
    private long pulseStart = -100000L;
    private int pressedId;
    private float shownProgress = -1f;
    private long progressStamp;
    private boolean animating;

    // Laid out on every draw: the column, the scale, the blocks and the hit rectangles.
    private float scale = 1f;
    private float columnX, columnW, columnRight;
    private float contentBottom, footerTop;
    private float contentOffset;   // the block sits in the middle of the space it has, not jammed under the header
    private float enterAmount = 1f;
    private float contentAlpha = 1f;
    private float contentLift;
    private final RectF playRect = new RectF();
    private final RectF menuRect = new RectF();
    private final RectF primaryRect = new RectF();
    private final RectF secondaryRect = new RectF();
    private final RectF lodRowRect = new RectF();
    private final RectF shaderRowRect = new RectF();
    private final RectF playerRect = new RectF();
    private final List<RectF> menuItems = new ArrayList<RectF>();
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

    /** A new state slides in: the block fades and rises a little, and the old picture is gone at once (no half-states). */
    private void enter(int newMode, String newState, String newHeadline) {
        if (newMode != mode) transitionStart = SystemClock.uptimeMillis();
        mode = newMode;
        state = newState;
        headline = newHeadline;
    }

    private void setProgress(float fraction) {
        if (progress != fraction) progressStamp = SystemClock.uptimeMillis();
        progress = fraction;
        if (fraction < 0f) shownProgress = -1f;
    }

    void setRail(String[] rail) {
        this.rail = rail;
        invalidate();
    }

    void setBusy(boolean busy) {
        this.busy = busy;
        invalidate();
    }

    /** What this build can do, so the two rows tell the truth about it. */
    void setCapabilities(boolean desktopGl) {
        this.desktopGl = desktopGl;
        invalidate();
    }

    /** The pre-game settings: the switches that change how the world is drawn, before it is opened. */
    void showSettings(String state, String headline, String note, boolean lodsOn, int lodDistance, int lodReal) {
        if (!settingsOpen) modeBeforeSettings = mode;
        settingsOpen = true;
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

    private void closeSettings() {
        settingsOpen = false;
        mode = modeBeforeSettings;
        transitionStart = SystemClock.uptimeMillis();
        invalidate();
    }

    private static final String[] LOD_DISTANCES = {"64", "96", "128", "192"};
    private static final String[] LOD_REAL = {"off", "16", "32", "48", "64"};

    private static int cycle(String[] values, int current) {
        for (int i = 0; i < values.length; ++i) if (values[i].equals(String.valueOf(current))) return Integer.parseInt(values[(i + 1) % values.length]);
        return Integer.parseInt(values[0]);
    }

    void toggleMenu() {
        menuOpen = !menuOpen;
        invalidate();
    }

    boolean menuOpen() { return menuOpen; }

    void setMusicAvailable(boolean available) { soundsReadyHint = available; }

    void setActions(Actions actions) { this.actions = actions; }

    // ---- the clock -----------------------------------------------------------------------------

    private static float ease(float t) {  // (out-cubic: quick away, soft landing)
        t = Math.max(0f, Math.min(1f, t));
        final float inv = 1f - t;
        return 1f - inv * inv * inv;
    }

    private float since(long start, long span) { return Math.max(0f, Math.min(1f, (SystemClock.uptimeMillis() - start) / (float) span)); }

    /** True while anything on the screen is still moving: only then is another frame asked for. */
    private boolean moving() {
        if (since(transitionStart, TRANSITION_MS) < 1f) return true;
        if (since(pressStart, PRESS_MS) < 1f) return true;
        if (mode == WORKING) return true;                       // (the bar eases to its value, or sweeps while it is unknown)
        if (mode == READY && since(pulseStart, 100000L) < 1f) return true;  // (the slow pulse under PLAY)
        return false;
    }

    // ---- layout --------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(BG);
        final int w = getWidth();
        final int h = getHeight();
        scale = 1f;
        layout(w, h);
        if (contentBottom > h && contentBottom > 0) {
            scale = Math.max(0.62f, h / contentBottom);
            layout(w, h);
        }
        final float enter = ease(since(transitionStart, TRANSITION_MS));
        enterAmount = enter;
        contentAlpha = 0.15f + 0.85f * enter;
        contentLift = (1f - enter) * dp(10);
        contentOffset = Math.max(0f, (h - contentBottom) * 0.42f);
        draw(canvas, w, h);
        if (menuOpen) drawMenu(canvas, w, h);
        animating = moving();
        if (animating) postInvalidateOnAnimation();
    }

    private void layout(int w, int h) {
        final float margin = Math.min(dpRaw(18), w * 0.05f);
        columnW = Math.min(w - 2 * margin, dp(600));
        columnX = (w - columnW) / 2f;
        columnRight = columnX + columnW;

        headlineLines.clear();
        headlineLines.addAll(wrap(headline, HEADLINE, sans, -0.01f, columnW));
        noteLines.clear();
        noteLines.addAll(wrap(note, NOTE, sans, 0f, columnW));
        errorLines.clear();
        if (!errorBody.isEmpty()) errorLines.addAll(wrap(errorBody, DETAIL + 1, sans, 0f, columnW - dp(14)));
        detailLines.clear();
        if (!detail.isEmpty()) detailLines.addAll(wrap(detail, DETAIL, mono, 0.04f, columnW));
        lodNoteLines.clear();
        lodNoteLines.addAll(wrap(lodNote(), DETAIL, sans, 0f, columnW - dp(10)));
        shaderNoteLines.clear();
        shaderNoteLines.addAll(wrap(shaderNote(), DETAIL, sans, 0f, columnW - dp(10)));
        footerLines.clear();
        footerLines.addAll(wrap(footerText(), FOOTER, mono, 0.08f, columnW));

        float y = dpRaw(14);
        y += dp(40);                       // the header row
        y += dp(10);
        playerRect.set(columnX, y, columnRight, y + dp(52));
        y += dp(52) + dp(GAP_HEADER);
        y += dp(2) + dp(8);                // the red bar above the state
        y += dp(LABEL) + dp(12);           // the state label
        y += headlineLines.size() * dp(HEADLINE * 1.22f) + dp(GAP_BLOCK);

        settingRects.clear();
        if (settingsOpen) {
            for (int i = 0; i < 5; ++i) {
                settingRects.add(new RectF(columnX, y, columnRight, y + dp(46)));
                y += dp(46);
            }
            y += dp(12);
            primaryRect.set(columnX, y, columnRight, y + dp(52));
            y = primaryRect.bottom;
        } else if (mode == READY) {
            playRect.set(columnX, y, columnRight, y + dp(58));
            y = playRect.bottom + dp(GAP_BUTTON);
            y += noteLines.size() * dp(NOTE * 1.45f);
            if (!detailLines.isEmpty()) y += dp(6) + detailLines.size() * dp(DETAIL * 1.45f);
        } else if (mode == WORKING) {
            y += dp(2) + dp(26);           // the bar and its two labels
            y += noteLines.size() * dp(NOTE * 1.45f);
        } else {
            if (!errorBody.isEmpty()) {
                y += dp(16) + errorLines.size() * dp((DETAIL + 1) * 1.45f) + dp(12);
            } else {
                y += noteLines.size() * dp(NOTE * 1.45f) + dp(4);
            }
            primaryRect.set(columnX, y, columnRight, y + dp(54));
            y = primaryRect.bottom + dp(6);
            secondaryRect.set(columnX, y, columnRight, y + dp(48));
            y = secondaryRect.bottom + dp(10);
        }

        y += dp(8);
        lodRowRect.set(columnX, y, columnRight, y + dp(46));
        y = lodRowRect.bottom;
        if (openRow == 0) y += lodNoteLines.size() * dp(DETAIL * 1.5f) + dp(10);
        shaderRowRect.set(columnX, y, columnRight, y + dp(46));
        y = shaderRowRect.bottom;
        if (openRow == 1) y += shaderNoteLines.size() * dp(DETAIL * 1.5f) + dp(10);

        footerTop = h - dpRaw(12) - footerLines.size() * dp(FOOTER * 1.5f);
        contentBottom = y + footerLines.size() * dp(FOOTER * 1.5f) + dpRaw(34);
        menuRect.set(columnRight - dp(58), dpRaw(14) + dp(4), columnRight, dpRaw(14) + dp(4) + dp(36));
    }

    private String lodNote() {
        return "Distant terrain beyond the loaded chunks, drawn as simplified columns. On by default; the switch and its reach are "
                + "in Video Settings > LODs. On a phone it is the cheap way to see far: it makes no chunks of its own.";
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
        drawHeader(canvas);
        final int saved = canvas.save();
        canvas.translate(0f, contentOffset);
        drawPlayerRow(canvas);

        // The changing block, in its own layer: a state that arrives fades and rises, and nothing of it is drawn twice.
        final int layer = canvas.saveLayerAlpha(0, contentLift, w, h, (int) (255 * contentAlpha));
        float y = dpRaw(14) + dp(40) + dp(10) + dp(52) + dp(GAP_HEADER);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(RED);
        canvas.drawRect(columnX, y, columnX + dp(20) * Math.max(0.05f, enterAmount), y + dp(2), paint);
        y += dp(2) + dp(8);
        text(canvas, state.toUpperCase(), columnX, y + dp(LABEL), LABEL, DIM, mono, 0.24f);
        y += dp(LABEL) + dp(12);
        for (String line : headlineLines) {
            text(canvas, line, columnX, y + dp(HEADLINE), HEADLINE, TEXT, sans, -0.01f);
            y += dp(HEADLINE * 1.22f);
        }
        y += dp(GAP_BLOCK);

        if (settingsOpen) {
            drawSettingsRows(canvas);
            y = primaryRect.bottom;
        } else if (mode == READY) {
            drawPlay(canvas);
            y = playRect.bottom + dp(GAP_BUTTON);
            for (String line : noteLines) {
                text(canvas, line, columnX, y + dp(NOTE), NOTE, MUTED, sans, 0f);
                y += dp(NOTE * 1.45f);
            }
            if (!detailLines.isEmpty()) {
                y += dp(6);
                for (String line : detailLines) {
                    text(canvas, line, columnX, y + dp(DETAIL), DETAIL, DIM, mono, 0.04f);
                    y += dp(DETAIL * 1.45f);
                }
            }
        } else if (mode == WORKING) {
            drawProgress(canvas, y);
            y += dp(2) + dp(26);
            for (String line : noteLines) {
                text(canvas, line, columnX, y + dp(NOTE), NOTE, MUTED, sans, 0f);
                y += dp(NOTE * 1.45f);
            }
        } else {
            if (!errorBody.isEmpty()) {
                final float blockH = dp(16) + errorLines.size() * dp((DETAIL + 1) * 1.45f) + dp(12);
                paint.setColor(RED);
                canvas.drawRect(columnX, y, columnX + dp(2), y + blockH, paint);
                text(canvas, errorTitle.toUpperCase(), columnX + dp(14), y + dp(12), LABEL, RED_HI, mono, 0.18f);
                float lineY = y + dp(16);
                for (String line : errorLines) {
                    text(canvas, line, columnX + dp(14), lineY + dp(DETAIL + 1), DETAIL + 1, MUTED, sans, 0f);
                    lineY += dp((DETAIL + 1) * 1.45f);
                }
                y += blockH;
            } else {
                for (String line : noteLines) {
                    text(canvas, line, columnX, y + dp(NOTE), NOTE, MUTED, sans, 0f);
                    y += dp(NOTE * 1.45f);
                }
                y += dp(4);
            }
            drawButton(canvas, primaryRect, primary.toUpperCase(), pressedId == 3);
            text(canvas, secondary, columnX, secondaryRect.centerY() + dp(5), LINK, MUTED, sans, 0f);
            stroke.setColor(LINE2);
            final float linkW = Math.min(columnW, measure(secondary, LINK, sans, 0f));
            canvas.drawLine(columnX, secondaryRect.centerY() + dp(12), columnX + linkW, secondaryRect.centerY() + dp(12), stroke);
        }
        canvas.restore();

        if (!settingsOpen) drawRows(canvas);
        canvas.restoreToCount(saved);
        drawFooter(canvas);
    }

    private void drawHeader(Canvas canvas) {
        final float top = dpRaw(14);
        float x = columnX;
        if (mark != null) {
            final float size = dp(34);
            canvas.drawBitmap(mark, null, new RectF(x, top, x + size, top + size), paint);
            x += size + dp(12);
        }
        text(canvas, "FALCON", x, top + dp(22), 20, TEXT, sansBold, 0.12f);
        text(canvas, "MINECRAFT JAVA 26.4 · OFFLINE", x, top + dp(37), LABEL - 1, DIM, mono, 0.18f);

        menuRect.set(columnRight - dp(58), top + dp(4), columnRight, top + dp(4) + dp(36));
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

    /** The player tile: who is playing, in this build's own words (offline, no account, no skin service). */
    private void drawPlayerRow(Canvas canvas) {
        final float top = playerRect.top;
        final float size = dp(44);
        final RectF tile = new RectF(columnX, top, columnX + size, top + size);
        paint.setColor(PANEL);
        canvas.drawRect(tile, paint);
        stroke.setColor(LINE2);
        canvas.drawRect(tile, stroke);
        // a flat head-and-shoulders, in the palette: no picture is fetched for it, so it cannot be a stranger's skin
        paint.setColor(DIM);
        canvas.drawRect(tile.centerX() - dp(7), top + dp(8), tile.centerX() + dp(7), top + dp(22), paint);
        canvas.drawRect(tile.centerX() - dp(11), top + dp(25), tile.centerX() + dp(11), top + dp(36), paint);
        text(canvas, "Player", columnX + size + dp(12), top + dp(18), 15, TEXT, sansBold, 0f);
        text(canvas, "offline · no account", columnX + size + dp(12), top + dp(34), DETAIL, DIM, mono, 0.04f);
        stroke.setColor(LINE);
        canvas.drawLine(columnX, playerRect.bottom + dp(6), columnRight, playerRect.bottom + dp(6), stroke);
    }

    private void drawPlay(Canvas canvas) {
        final boolean pressed = pressedId == 1;
        paint.setColor(busy ? LINE2 : (pressed ? RED_HI : RED));
        canvas.drawRect(playRect, paint);
        triangle(canvas, playRect.left + dp(26), playRect.centerY(), dp(7), busy ? DIM : INK);
        text(canvas, "PLAY", playRect.left + dp(48), playRect.centerY() + dp(6), BUTTON + 2, busy ? DIM : INK, sansBold, 0.16f);
        // a slow red pulse along the bottom edge: the screen says it is ready without moving anything the eye must track
        final float t = (SystemClock.uptimeMillis() % 2600L) / 2600f;
        final float w = playRect.width() * 0.35f;
        final float x = playRect.left + (playRect.width() + w) * t - w;
        canvas.save();
        canvas.clipRect(playRect.left, playRect.bottom - dp(2), playRect.right, playRect.bottom);
        paint.setColor(pressed ? INK : RED_HI);
        canvas.drawRect(x, playRect.bottom - dp(2), x + w, playRect.bottom, paint);
        canvas.restore();
    }

    private void drawProgress(Canvas canvas, float y) {
        // the value eases toward what the activity last said, so the bar never jumps
        if (progress >= 0f) {
            if (shownProgress < 0f) shownProgress = 0f;
            shownProgress += (progress - shownProgress) * 0.22f;
            if (Math.abs(progress - shownProgress) < 0.002f) shownProgress = progress;
        }
        paint.setColor(LINE2);
        canvas.drawRect(columnX, y, columnRight, y + dp(2), paint);
        if (shownProgress >= 0f) {
            paint.setColor(RED);
            canvas.drawRect(columnX, y, columnX + columnW * Math.min(1f, shownProgress), y + dp(2), paint);
        } else {
            // no number yet: a red segment sweeping the bar, so a slow first byte does not look like a freeze
            final float t = (SystemClock.uptimeMillis() % 1400L) / 1400f;
            final float w = columnW * 0.28f;
            final float x = columnX + (columnW + w) * t - w;
            canvas.save();
            canvas.clipRect(columnX, y, columnRight, y + dp(2));
            paint.setColor(RED);
            canvas.drawRect(x, y, x + w, y + dp(2), paint);
            canvas.restore();
        }
        y += dp(2) + dp(6);
        text(canvas, progressLabel, columnX, y + dp(DETAIL), DETAIL, DIM, mono, 0.04f);
        if (!progressDetail.isEmpty()) {
            final float width = measure(progressDetail, DETAIL, mono, 0.04f);
            text(canvas, progressDetail, columnRight - width, y + dp(DETAIL), DETAIL, DIM, mono, 0.04f);
        }
    }

    private void drawButton(Canvas canvas, RectF rect, String label, boolean pressed) {
        if (pressed) {
            paint.setColor(RED);
            canvas.drawRect(rect, paint);
            text(canvas, label, rect.left + dp(18), rect.centerY() + dp(5), BUTTON - 1, INK, sansBold, 0.1f);
        } else {
            stroke.setColor(busy ? LINE2 : RED);
            canvas.drawRect(rect, stroke);
            text(canvas, label, rect.left + dp(18), rect.centerY() + dp(5), BUTTON - 1, busy ? DIM : RED_HI, sansBold, 0.1f);
        }
    }

    /** The settings rows: each one a label, its value, and a switch or a cycle under the finger. */
    private void drawSettingsRows(Canvas canvas) {
        final String[] labels = {"PLAYER", "LODS", "LOD DISTANCE", "REAL TERRAIN", "SHADERS"};
        final String[] values = {
                "Player · offline",
                lodsOn ? "on" : "off",
                lodDistance + " chunks",
                lodReal <= 0 ? "off" : lodReal + " chunks",
                desktopGl ? "desktop GL (test)" : "not on this driver",
        };
        final boolean[] live = {false, true, lodsOn, lodsOn, false};
        for (int i = 0; i < settingRects.size(); ++i) {
            final RectF rect = settingRects.get(i);
            final boolean pressed = pressedId == (30 + i);
            if (pressed) {
                paint.setColor(PANEL);
                canvas.drawRect(rect, paint);
            }
            stroke.setColor(pressed ? RED : LINE);
            canvas.drawLine(rect.left, rect.bottom, rect.right, rect.bottom, stroke);
            text(canvas, labels[i], rect.left, rect.centerY() + dp(4), LABEL + 1, live[i] ? MUTED : DIM, mono, 0.2f);
            final float width = measure(values[i], DETAIL + 1, sans, 0f);
            text(canvas, values[i], rect.right - width, rect.centerY() + dp(4), DETAIL + 1, live[i] ? TEXT : DIM, sans, 0f);
            if (i == 1) {  // the one real switch: a square, filled when it is on
                final float size = dp(16);
                final RectF box = new RectF(rect.right - width - dp(14) - size, rect.centerY() - size / 2, rect.right - width - dp(14), rect.centerY() + size / 2);
                if (lodsOn) {
                    paint.setColor(RED);
                    canvas.drawRect(box, paint);
                } else {
                    stroke.setColor(LINE2);
                    canvas.drawRect(box, stroke);
                }
            }
        }
        drawButton(canvas, primaryRect, "DONE", pressedId == 35);
        final String footnote = "These are the game's own options, written to its options file before the world opens; Video Settings has the same switches.";
        float y = primaryRect.bottom + dp(10);
        for (String line : wrap(footnote, DETAIL, sans, 0f, columnW)) {
            text(canvas, line, columnX, y + dp(DETAIL), DETAIL, DIM, sans, 0f);
            y += dp(DETAIL * 1.5f);
        }
    }

    /** The two rows that say what this build does with the world: LODs and shader packs. Touch one to read more. */
    private void drawRows(Canvas canvas) {
        drawRow(canvas, lodRowRect, 0, "LODS", "on · distant terrain", true);
        drawRow(canvas, shaderRowRect, 1, "SHADERS", desktopGl ? "desktop GL (test build)" : "not on this driver", desktopGl);
        if (openRow == 0) drawRowNote(canvas, lodRowRect.bottom + dp(6), lodNoteLines);
        if (openRow == 1) drawRowNote(canvas, shaderRowRect.bottom + dp(6), shaderNoteLines);
    }

    private void drawRow(Canvas canvas, RectF rect, int id, String label, String value, boolean on) {
        final boolean pressed = pressedId == (10 + id);
        if (pressed || openRow == id) {
            paint.setColor(PANEL);
            canvas.drawRect(rect, paint);
        }
        stroke.setColor(openRow == id || pressed ? RED : LINE);
        canvas.drawLine(rect.left, rect.bottom, rect.right, rect.bottom, stroke);
        // the status dot: red when the feature is on, hollow when it is not
        final float cx = rect.left + dp(5), cy = rect.centerY();
        paint.setStyle(on ? Paint.Style.FILL : Paint.Style.STROKE);
        paint.setColor(on ? RED : DIM);
        canvas.drawCircle(cx, cy, dp(3), paint);
        paint.setStyle(Paint.Style.FILL);
        text(canvas, label, rect.left + dp(16), rect.centerY() + dp(4), LABEL + 1, MUTED, mono, 0.2f);
        final float width = measure(value, DETAIL, sans, 0f);
        text(canvas, value, rect.right - dp(4) - width, rect.centerY() + dp(4), DETAIL, on ? TEXT : DIM, sans, 0f);
        // the little chevron: it turns when the row opens
        final float ax = rect.right - dp(4), ay = rect.centerY();
        stroke.setColor(openRow == id ? RED : LINE2);
        canvas.drawLine(ax - dp(6), ay - dp(2), ax - dp(2), ay + dp(2), stroke);
        canvas.drawLine(ax - dp(2), ay + dp(2), ax + dp(2), ay - dp(2), stroke);
    }

    private void drawRowNote(Canvas canvas, float top, List<String> lines) {
        float y = top;
        for (String line : lines) {
            text(canvas, line, columnX + dp(6), y + dp(DETAIL), DETAIL, MUTED, sans, 0f);
            y += dp(DETAIL * 1.5f);
        }
    }

    private void drawFooter(Canvas canvas) {
        float y = footerTop;
        stroke.setColor(LINE);
        canvas.drawLine(columnX, y - dp(10), columnRight, y - dp(10), stroke);
        for (String line : footerLines) {
            text(canvas, line, columnX, y + dp(FOOTER), FOOTER, DIM, mono, 0.08f);
            y += dp(FOOTER * 1.5f);
        }
    }

    private void drawMenu(Canvas canvas, int w, int h) {
        menuItems.clear();
        final float itemH = dp(52);
        final float top = menuRect.bottom + dp(6);
        paint.setColor(PANEL);
        canvas.drawRect(columnX, top, columnRight, top + itemH * MENU.length, paint);
        stroke.setColor(LINE2);
        canvas.drawRect(columnX, top, columnRight, top + itemH * MENU.length, stroke);
        float y = top;
        for (int i = 0; i < MENU.length; ++i) {
            final boolean disabled = busy || (i == 3 && !soundsReadyHint);
            if (pressedId == (20 + i) && !disabled) {
                paint.setColor(RED);
                canvas.drawRect(columnX + dp(1), y + dp(1), columnRight - dp(1), y + itemH - dp(1), paint);
            }
            if (i > 0) {
                stroke.setColor(LINE);
                canvas.drawLine(columnX, y, columnRight, y, stroke);
            }
            menuItems.add(new RectF(columnX, y, columnRight, y + itemH));
            final boolean pressed = pressedId == (20 + i) && !disabled;
            text(canvas, MENU[i], columnX + dp(16), y + itemH / 2 + dp(5), NOTE, disabled ? DIM : (pressed ? INK : TEXT), sans, 0f);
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

    /** Splits a paragraph into the lines that fit: words only, so nothing is ever cut at the edge of the screen. */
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

    private int hitId(float x, float y) {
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
            if (pressedId != 0) {
                invalidate();
                return true;
            }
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
            if (menuOpen && id == 0) {  // a tap outside the menu closes it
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
        } else if (id >= 30 && id <= 34) {
            final int row = id - 30;
            if (row == 1) {
                lodsOn = !lodsOn;
                if (actions != null) actions.onSettingsChanged("lods", lodsOn ? 1 : 0);
            } else if (row == 2 && lodsOn) {
                lodDistance = cycle(LOD_DISTANCES, lodDistance);
                if (actions != null) actions.onSettingsChanged("distance", lodDistance);
            } else if (row == 3 && lodsOn) {
                lodReal = cycle(LOD_REAL, lodReal);
                if (actions != null) actions.onSettingsChanged("real", lodReal);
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
