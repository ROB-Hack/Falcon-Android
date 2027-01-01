package xyz.literaluu.falcon;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The launcher's one screen, drawn flat in Falcon's own colours: black, hairlines, one red, square corners.
 * The palette and the rules are upstream's site (website/src/styles.css): bg #08090b, line #1e2025 / #2c2e35,
 * text #ededed / #a3a6ae / #6f737c, red #f0392f, red-hi #ff5a50, ink #0a0a0a, radius 0, and every figure in
 * a monospace face. No gradients, no shadows, no rounded corners.
 *
 * Layout is written in the coordinates of the 1600x900 design and scaled to the screen, so a phone's 2340x1080
 * is the same picture.
 */
final class LauncherView extends View {
    interface Actions {
        void onPlay();
        void onPrimary();    // the red button when the state is not ready (download, retry)
        void onSecondary();  // the quiet link beside it (choose a folder, or the other way out)
        void onMenu();
        void onMenuItem(int index);
    }

    static final int EMPTY = 0;      // nothing to play yet
    static final int WORKING = 1;    // downloading or unpacking
    static final int READY = 2;
    static final int ERROR = 3;

    // The palette, from the site.
    private static final int BG = 0xFF08090B;
    private static final int LINE = 0xFF1E2025;
    private static final int LINE2 = 0xFF2C2E35;
    private static final int TEXT = 0xFFEDEDED;
    private static final int MUTED = 0xFFA3A6AE;
    private static final int DIM = 0xFF6F737C;
    private static final int RED = 0xFFF0392F;
    private static final int RED_HI = 0xFFFF5A50;
    private static final int INK = 0xFF0A0A0A;

    private static final String[] MENU = {"Choose a folder", "Download the game files", "Add music and discs", "Close"};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface sans = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface sansBold = Typeface.create("sans-serif", Typeface.BOLD);
    private final Typeface mono = Typeface.create("monospace", Typeface.NORMAL);
    private Bitmap mark;

    private int mode = EMPTY;
    private String state = "First run";
    private String headline = "No game files yet.";
    private String note = "Falcon fetches the game from Mojang's own servers. No account, no sign-in.";
    private String detail = "";
    private String[] rail = {"PLAYER Player", "FILES none yet", "SOURCE -"};
    private String progressLabel = "";
    private String progressDetail = "";
    private float progress = -1f;  // <0: no bar
    private String errorTitle = "";
    private String errorBody = "";
    private String primary = "Download the game files";
    private String secondary = "Choose a folder you already have";
    private boolean menuOpen;
    private boolean busy;

    private float s = 1f;      // design units -> pixels
    private float railW;
    private float pad;
    private float mainX;
    private final RectF playRect = new RectF();
    private final RectF menuRect = new RectF();
    private final RectF primaryRect = new RectF();
    private final RectF secondaryRect = new RectF();
    private final List<RectF> menuItems = new ArrayList<RectF>();

    LauncherView(Context context) {
        super(context);
        setBackgroundColor(BG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1f);
        try {
            InputStream in = context.getAssets().open("mark.png");
            mark = BitmapFactory.decodeStream(in);
            in.close();
        } catch (IOException ignored) {
            mark = null;
        }
    }

    // ---- what the activity tells it ------------------------------------------------------------

    void showWorking(String state, String headline, String progressLabel, String progressDetail, float fraction) {
        this.mode = WORKING;
        this.state = state;
        this.headline = headline;
        this.progressLabel = progressLabel;
        this.progressDetail = progressDetail;
        this.progress = fraction;
        this.menuOpen = false;
        invalidate();
    }

    void showReady(String state, String headline, String note, String detail, String[] rail) {
        this.mode = READY;
        this.state = state;
        this.headline = headline;
        this.note = note;
        this.detail = detail;
        this.rail = rail;
        this.progress = -1f;
        this.menuOpen = false;
        invalidate();
    }

    void showEmpty(String state, String headline, String note, String primary, String secondary) {
        this.mode = EMPTY;
        this.state = state;
        this.headline = headline;
        this.note = note;
        this.primary = primary;
        this.secondary = secondary;
        this.progress = -1f;
        this.menuOpen = false;
        invalidate();
    }

    void showError(String state, String headline, String errorTitle, String errorBody, String primary, String secondary) {
        this.mode = ERROR;
        this.state = state;
        this.headline = headline;
        this.errorTitle = errorTitle;
        this.errorBody = errorBody;
        this.primary = primary;
        this.secondary = secondary;
        this.progress = -1f;
        this.menuOpen = false;
        invalidate();
    }

    void setRail(String[] rail) {
        this.rail = rail;
        invalidate();
    }

    void setBusy(boolean busy) {
        this.busy = busy;
        invalidate();
    }

    void toggleMenu() {
        menuOpen = !menuOpen;
        invalidate();
    }

    boolean menuOpen() { return menuOpen; }

    // ---- drawing -------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        s = h / 900f;
        railW = Math.round(w * 0.40f);
        pad = 56 * s;
        mainX = railW + pad;

        canvas.drawColor(BG);

        // the two columns, one hairline
        stroke.setColor(LINE);
        canvas.drawLine(railW, 0, railW, h, stroke);

        drawRail(canvas, h);
        drawMain(canvas, w, h);
        drawMenuButton(canvas, w);
        if (menuOpen) drawMenu(canvas, w, h);
    }

    private void drawRail(Canvas canvas, int h) {
        if (mark != null) {
            canvas.drawBitmap(mark, null, new RectF(pad, pad, pad + 64 * s, pad + 64 * s), paint);
        }
        text(canvas, "FALCON", pad + 82 * s, pad + 40 * s, 44, TEXT, sansBold, 0.14f);
        text(canvas, "MINECRAFT JAVA 26.4 · OFFLINE", pad + 82 * s, pad + 66 * s, 12, DIM, mono, 0.22f);

        final float hair = h - 240 * s;
        stroke.setColor(LINE);
        canvas.drawLine(pad, hair, railW - pad, hair, stroke);

        float y = h - 40 * s - (rail.length - 1) * 22 * s;
        for (String line : rail) {
            int space = line.indexOf(' ');
            String key = space > 0 ? line.substring(0, space) : line;
            String value = space > 0 ? line.substring(space + 1) : "";
            text(canvas, key, pad, y, 12, DIM, mono, 0.08f);
            text(canvas, value, pad + 78 * s, y, 12, MUTED, mono, 0.02f);
            y += 22 * s;
        }
    }

    private void drawMain(Canvas canvas, int w, int h) {
        final float width = w - mainX - pad;
        final float top = 276 * s;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(RED);
        canvas.drawRect(mainX, top, mainX + 28 * s, top + 2 * s, paint);
        text(canvas, state.toUpperCase(), mainX, top + 34 * s, 11, DIM, mono, 0.26f);

        // the headline: one or two lines, split on '\n'
        String[] lines = headline.split("\n");
        float y = top + 90 * s;
        for (String line : lines) {
            text(canvas, line, mainX, y, 56, TEXT, sans, -0.01f);
            y += 62 * s;
        }

        if (mode == READY) {
            playRect.set(mainX, y + 8 * s, mainX + Math.min(420 * s, width), y + 8 * s + 74 * s);
            paint.setColor(busy ? LINE2 : RED);
            canvas.drawRect(playRect, paint);
            triangle(canvas, playRect.left + 44 * s, playRect.centerY(), 9 * s, INK);
            text(canvas, "PLAY", playRect.left + 74 * s, playRect.centerY() + 8 * s, 22, INK, sansBold, 0.18f);
            text(canvas, note, mainX, playRect.bottom + 34 * s, 13, MUTED, sans, 0f);
            text(canvas, detail, mainX, playRect.bottom + 62 * s, 12, DIM, mono, 0.04f);
        } else if (mode == WORKING) {
            final float barTop = y + 6 * s;
            paint.setColor(LINE2);
            canvas.drawRect(mainX, barTop, mainX + Math.min(520 * s, width), barTop + 2 * s, paint);
            if (progress > 0f) {
                paint.setColor(RED);
                canvas.drawRect(mainX, barTop, mainX + Math.min(520 * s, width) * progress, barTop + 2 * s, paint);
            }
            text(canvas, progressLabel, mainX, barTop + 30 * s, 12, DIM, mono, 0.04f);
            final String right = progressDetail;
            final float rightWidth = measure(right, 12, mono, 0.04f);
            text(canvas, right, mainX + Math.min(520 * s, width) - rightWidth, barTop + 30 * s, 12, DIM, mono, 0.04f);
            text(canvas, note, mainX, barTop + 66 * s, 13, MUTED, sans, 0f);
        } else {
            // empty or error: a red-barred block, then the two actions
            float blockTop = y + 10 * s;
            if (!errorBody.isEmpty()) {
                paint.setColor(RED);
                canvas.drawRect(mainX, blockTop, mainX + 2 * s, blockTop + 58 * s, paint);
                text(canvas, errorTitle.toUpperCase(), mainX + 18 * s, blockTop + 16 * s, 12, RED_HI, mono, 0.18f);
                drawWrapped(canvas, errorBody, mainX + 18 * s, blockTop + 40 * s, Math.min(560 * s, width - 18 * s), 13, MUTED);
                blockTop += 84 * s;
            } else if (!note.isEmpty()) {
                drawWrapped(canvas, note, mainX, blockTop, Math.min(560 * s, width), 13, MUTED);
                blockTop += 44 * s;
            }

            final float bw = measure(primary.toUpperCase(), 14, sansBold, 0.12f) + 68 * s;
            primaryRect.set(mainX, blockTop + 10 * s, mainX + bw, blockTop + 10 * s + 52 * s);
            stroke.setColor(busy ? LINE2 : RED);
            canvas.drawRect(primaryRect, stroke);
            text(canvas, primary.toUpperCase(), primaryRect.left + 34 * s, primaryRect.centerY() + 5 * s, 14, busy ? DIM : RED, sansBold, 0.12f);
            final float linkX = primaryRect.right + 26 * s;
            final float linkW = measure(secondary.toUpperCase(), 12, mono, 0.16f);
            secondaryRect.set(linkX, primaryRect.top, linkX + linkW, primaryRect.bottom);
            text(canvas, secondary.toUpperCase(), linkX, primaryRect.centerY() + 4 * s, 12, DIM, mono, 0.16f);
        }

        text(canvas, "v1.5.2 · arm64-v8a · 26.4", w - pad - measure("v1.5.2 · arm64-v8a · 26.4", 11, mono, 0.1f), h - 40 * s, 11, DIM, mono, 0.1f);
    }

    private void drawMenuButton(Canvas canvas, int w) {
        final float bw = 76 * s;
        final float bh = 30 * s;
        menuRect.set(w - pad - bw, 44 * s, w - pad, 44 * s + bh);
        stroke.setColor(menuOpen ? RED : LINE2);
        canvas.drawRect(menuRect, stroke);
        text(canvas, "MENU", menuRect.left + 16 * s, menuRect.centerY() + 4 * s, 11, menuOpen ? RED : MUTED, mono, 0.22f);
    }

    private void drawMenu(Canvas canvas, int w, int h) {
        menuItems.clear();
        final float width = 300 * s;
        final float itemH = 46 * s;
        final float left = w - pad - width;
        final float top = menuRect.bottom + 8 * s;
        paint.setColor(0xFF0E0F12);
        canvas.drawRect(left, top, left + width, top + itemH * MENU.length, paint);
        stroke.setColor(LINE2);
        canvas.drawRect(left, top, left + width, top + itemH * MENU.length, stroke);
        float y = top;
        for (int i = 0; i < MENU.length; ++i) {
            if (i > 0) {
                stroke.setColor(LINE);
                canvas.drawLine(left, y, left + width, y, stroke);
            }
            menuItems.add(new RectF(left, y, left + width, y + itemH));
            boolean disabled = busy || (i == 2 && !soundsReadyHint);
            text(canvas, MENU[i], left + 18 * s, y + itemH / 2 + 5 * s, 13, disabled ? DIM : TEXT, sans, 0f);
            y += itemH;
        }
    }

    private boolean soundsReadyHint = true;

    void setMusicAvailable(boolean available) { soundsReadyHint = available; }

    // ---- text helpers --------------------------------------------------------------------------

    private void text(Canvas canvas, String value, float x, float y, float size, int color, Typeface face, float spacing) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(face);
        paint.setTextSize(size * s);
        paint.setColor(color);
        paint.setLetterSpacing(spacing);
        canvas.drawText(value, x, y, paint);
        paint.setLetterSpacing(0f);
    }

    private float measure(String value, float size, Typeface face, float spacing) {
        paint.setTypeface(face);
        paint.setTextSize(size * s);
        paint.setLetterSpacing(spacing);
        float width = paint.measureText(value);
        paint.setLetterSpacing(0f);
        return width;
    }

    private void drawWrapped(Canvas canvas, String value, float x, float y, float maxWidth, float size, int color) {
        paint.setTypeface(sans);
        paint.setTextSize(size * s);
        paint.setColor(color);
        paint.setLetterSpacing(0f);
        String[] words = value.split(" ");
        StringBuilder line = new StringBuilder();
        float lineY = y;
        for (String word : words) {
            String candidate = line.length() == 0 ? word : line + " " + word;
            if (paint.measureText(candidate) > maxWidth && line.length() > 0) {
                canvas.drawText(line.toString(), x, lineY, paint);
                lineY += size * 1.5f * s;
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (line.length() > 0) canvas.drawText(line.toString(), x, lineY, paint);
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

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() != MotionEvent.ACTION_UP) return true;
        final float x = event.getX();
        final float y = event.getY();
        if (menuOpen) {
            for (int i = 0; i < menuItems.size(); ++i) {
                if (menuItems.get(i).contains(x, y)) {
                    if (actions != null) actions.onMenuItem(i);
                    return true;
                }
            }
            menuOpen = false;
            invalidate();
            return true;
        }
        if (menuRect.contains(x, y)) {
            if (actions != null) actions.onMenu();
            return true;
        }
        if (mode == READY && playRect.contains(x, y)) {
            if (actions != null && !busy) actions.onPlay();
            return true;
        }
        if ((mode == EMPTY || mode == ERROR) && primaryRect.contains(x, y)) {
            if (actions != null && !busy) actions.onPrimary();
            return true;
        }
        if ((mode == EMPTY || mode == ERROR) && secondaryRect.contains(x, y)) {
            if (actions != null && !busy) actions.onSecondary();
            return true;
        }
        return true;
    }

    private Actions actions;

    void setActions(Actions actions) { this.actions = actions; }
}
