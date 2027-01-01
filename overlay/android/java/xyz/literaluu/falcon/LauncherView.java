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
 * The launcher's one screen, drawn flat in Falcon's own colours: black, hairlines, one red, square corners
 * (upstream's site palette: bg #08090b, line #1e2025 / #2c2e35, text #ededed / #a3a6ae / #6f737c, red #f0392f,
 * red-hi #ff5a50, ink #0a0a0a, radius 0, every figure in a monospace face).
 *
 * A phone's layout, not a desktop one: one column, sized in dp from the viewport, every paragraph wrapped inside it,
 * buttons at least 48dp tall and reachable with a thumb, in landscape and in portrait. Nothing is drawn outside the
 * column, and the whole column is scaled down when a short screen would not hold it.
 */
final class LauncherView extends View {
    interface Actions {
        void onPlay();
        void onPrimary();    // the red button when the state is not ready (download, retry)
        void onSecondary();  // the quiet link under it (choose a folder, or the other way out)
        void onMenu();
        void onMenuItem(int index);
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

    private static final String[] MENU = {"Choose a folder", "Download the game files", "Add music and discs", "Close"};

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
    private float progress = -1f;  // <0: no bar
    private String errorTitle = "";
    private String errorBody = "";
    private String primary = "Download the game files";
    private String secondary = "Choose a folder you already have";
    private boolean menuOpen;
    private boolean busy;
    private boolean soundsReadyHint = true;
    private Actions actions;

    // Laid out on every draw: the column, the scale, the blocks and the hit rectangles.
    private float scale = 1f;
    private float columnX, columnW, columnRight;
    private float contentBottom;   // the height the whole column needs at this scale
    private float footerTop;
    private final RectF playRect = new RectF();
    private final RectF menuRect = new RectF();
    private final RectF primaryRect = new RectF();
    private final RectF secondaryRect = new RectF();
    private final List<RectF> menuItems = new ArrayList<RectF>();
    private final List<String> headlineLines = new ArrayList<String>();
    private final List<String> noteLines = new ArrayList<String>();
    private final List<String> errorLines = new ArrayList<String>();
    private final List<String> footerLines = new ArrayList<String>();

    LauncherView(Context context) {
        super(context);
        setBackgroundColor(BG);
        density = getResources().getDisplayMetrics().density;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, dp(0.5f)));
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

    void setMusicAvailable(boolean available) { soundsReadyHint = available; }

    void setActions(Actions actions) { this.actions = actions; }

    // ---- layout --------------------------------------------------------------------------------

    /** Type sizes in dp, before the scale: the phone's own sizes, not a desktop page's. */
    private static final float HEADLINE = 26f, NOTE = 14f, DETAIL = 12f, LABEL = 10f, BUTTON = 15f, LINK = 13f, FOOTER = 10f;
    private static final float GAP_HEADER = 22f, GAP_BLOCK = 18f, GAP_BUTTON = 14f;

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(BG);
        final int w = getWidth();
        final int h = getHeight();
        // Fit the column to a short screen: measure at 1, shrink if the content is taller than the space there is.
        scale = 1f;
        layout(w, h);
        if (contentBottom > h && contentBottom > 0) {
            scale = Math.max(0.62f, h / contentBottom);
            layout(w, h);
        }
        draw(canvas, w, h);
        if (menuOpen) drawMenu(canvas, w, h);
    }

    /** Works out the column, the wrapped lines and every rectangle the draw and the touch use. */
    private void layout(int w, int h) {
        final float margin = Math.min(dpRaw(20), w * 0.06f);
        columnW = Math.min(w - 2 * margin, dp(600));
        columnX = (w - columnW) / 2f;
        columnRight = columnX + columnW;

        headlineLines.clear();
        headlineLines.addAll(wrap(headline, HEADLINE, sans, -0.01f, columnW));
        noteLines.clear();
        noteLines.addAll(wrap(note, NOTE, sans, 0f, columnW));
        errorLines.clear();
        if (!errorBody.isEmpty()) errorLines.addAll(wrap(errorBody, DETAIL + 1, sans, 0f, columnW - dp(14)));
        footerLines.clear();
        footerLines.addAll(wrap(footerText(), FOOTER, mono, 0.08f, columnW));

        float y = dpRaw(14) + dp(46);          // header row
        y += dp(GAP_HEADER);
        y += dp(2) + dp(6);                    // the red bar above the state
        y += dp(LABEL) + dp(10);               // the state label
        y += headlineLines.size() * dp(HEADLINE * 1.24f) + dp(GAP_BLOCK);

        if (mode == READY) {
            playRect.set(columnX, y, columnX + Math.min(columnW, dp(340)), y + dp(54));
            y = playRect.bottom + dp(GAP_BUTTON);
            y += noteLines.size() * dp(NOTE * 1.45f);
            if (!detail.isEmpty()) y += dp(6) + dp(DETAIL * 1.4f);
        } else if (mode == WORKING) {
            y += dp(2) + dp(22);               // the bar and its two labels
            y += noteLines.size() * dp(NOTE * 1.45f);
        } else {
            if (!errorBody.isEmpty()) {
                y += dp(14) + dp(14);          // the title line
                y += errorLines.size() * dp((DETAIL + 1) * 1.45f);
                y += dp(14);
            } else {
                y += noteLines.size() * dp(NOTE * 1.45f) + dp(6);
            }
            primaryRect.set(columnX, y, columnX + Math.min(columnW, dp(340)), y + dp(52));
            y = primaryRect.bottom + dp(8);
            secondaryRect.set(columnX, y, columnRight, y + dp(46));
            y = secondaryRect.bottom + dp(10);
        }

        footerTop = y + dp(10);
        contentBottom = footerTop + footerLines.size() * dp(FOOTER * 1.5f) + dpRaw(12);
        menuRect.set(columnRight - dp(58), dpRaw(14) + dp(4), columnRight, dpRaw(14) + dp(4) + dp(34));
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
        drawHeader(canvas, w, h);

        float y = dpRaw(14) + dp(46) + dp(GAP_HEADER);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(RED);
        canvas.drawRect(columnX, y, columnX + dp(20), y + dp(2), paint);
        y += dp(2) + dp(6);
        text(canvas, state.toUpperCase(), columnX, y + dp(LABEL), LABEL, DIM, mono, 0.24f);
        y += dp(LABEL) + dp(10);

        for (String line : headlineLines) {
            text(canvas, line, columnX, y + dp(HEADLINE), HEADLINE, TEXT, sans, -0.01f);
            y += dp(HEADLINE * 1.24f);
        }
        y += dp(GAP_BLOCK);

        if (mode == READY) {
            paint.setColor(busy ? LINE2 : RED);
            canvas.drawRect(playRect, paint);
            triangle(canvas, playRect.left + dp(26), playRect.centerY(), dp(7), busy ? DIM : INK);
            text(canvas, "PLAY", playRect.left + dp(46), playRect.centerY() + dp(6), BUTTON + 3, busy ? DIM : INK, sansBold, 0.14f);
            y = playRect.bottom + dp(GAP_BUTTON);
            for (String line : noteLines) {
                text(canvas, line, columnX, y + dp(NOTE), NOTE, MUTED, sans, 0f);
                y += dp(NOTE * 1.45f);
            }
            if (!detail.isEmpty()) {
                y += dp(6);
                for (String line : wrap(detail, DETAIL, mono, 0.04f, columnW)) {
                    text(canvas, line, columnX, y + dp(DETAIL), DETAIL, DIM, mono, 0.04f);
                    y += dp(DETAIL * 1.4f);
                }
            }
        } else if (mode == WORKING) {
            final float barW = columnW;
            final float barTop = y;
            paint.setColor(LINE2);
            canvas.drawRect(columnX, barTop, columnX + barW, barTop + dp(2), paint);
            if (progress > 0f) {
                paint.setColor(RED);
                canvas.drawRect(columnX, barTop, columnX + barW * Math.min(1f, progress), barTop + dp(2), paint);
            }
            y += dp(2) + dp(6);
            text(canvas, progressLabel, columnX, y + dp(DETAIL), DETAIL, DIM, mono, 0.04f);
            if (!progressDetail.isEmpty()) {
                final float width = measure(progressDetail, DETAIL, mono, 0.04f);
                text(canvas, progressDetail, columnRight - width, y + dp(DETAIL), DETAIL, DIM, mono, 0.04f);
            }
            y += dp(22);
            for (String line : noteLines) {
                text(canvas, line, columnX, y + dp(NOTE), NOTE, MUTED, sans, 0f);
                y += dp(NOTE * 1.45f);
            }
        } else {
            if (!errorBody.isEmpty()) {
                // A red-barred block: what happened, in words a player can act on.
                final float blockH = dp(14) + errorLines.size() * dp((DETAIL + 1) * 1.45f) + dp(6);
                paint.setColor(RED);
                canvas.drawRect(columnX, y, columnX + dp(2), y + blockH, paint);
                text(canvas, errorTitle.toUpperCase(), columnX + dp(14), y + dp(12), LABEL, RED_HI, mono, 0.18f);
                float lineY = y + dp(14) + dp(6);
                for (String line : errorLines) {
                    text(canvas, line, columnX + dp(14), lineY + dp(DETAIL + 1), DETAIL + 1, MUTED, sans, 0f);
                    lineY += dp((DETAIL + 1) * 1.45f);
                }
                y += blockH + dp(14);
            } else {
                for (String line : noteLines) {
                    text(canvas, line, columnX, y + dp(NOTE), NOTE, MUTED, sans, 0f);
                    y += dp(NOTE * 1.45f);
                }
                y += dp(6);
            }
            stroke.setColor(busy ? LINE2 : RED);
            canvas.drawRect(primaryRect, stroke);
            text(canvas, primary.toUpperCase(), primaryRect.left + dp(18), primaryRect.centerY() + dp(5), BUTTON - 1, busy ? DIM : RED_HI, sansBold, 0.1f);
            text(canvas, secondary, columnX, secondaryRect.centerY() + dp(5), LINK, MUTED, sans, 0f);
            // (a hairline under the link, so it reads as a way out and not as a caption)
            stroke.setColor(LINE2);
            final float linkW = Math.min(columnW, measure(secondary, LINK, sans, 0f));
            canvas.drawLine(columnX, secondaryRect.centerY() + dp(12), columnX + linkW, secondaryRect.centerY() + dp(12), stroke);
        }

        drawFooter(canvas, h);
    }

    private void drawHeader(Canvas canvas, int w, int h) {
        final float top = dpRaw(14);
        float x = columnX;
        if (mark != null) {
            final float size = dp(38);
            canvas.drawBitmap(mark, null, new RectF(x, top, x + size, top + size), paint);
            x += size + dp(12);
        }
        text(canvas, "FALCON", x, top + dp(24), 21, TEXT, sansBold, 0.12f);
        text(canvas, "MINECRAFT JAVA 26.4 · OFFLINE", x, top + dp(40), LABEL - 1, DIM, mono, 0.18f);

        menuRect.set(columnRight - dp(58), top + dp(4), columnRight, top + dp(4) + dp(34));
        stroke.setColor(menuOpen ? RED : LINE2);
        canvas.drawRect(menuRect, stroke);
        text(canvas, "MENU", menuRect.left + dp(12), menuRect.centerY() + dp(4), LABEL, menuOpen ? RED_HI : MUTED, mono, 0.18f);
    }

    private void drawFooter(Canvas canvas, int h) {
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
        final float itemH = dp(50);
        final float top = menuRect.bottom + dp(6);
        final float left = columnX;
        final float width = columnW;
        paint.setColor(PANEL);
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
            final boolean disabled = busy || (i == 2 && !soundsReadyHint);
            text(canvas, MENU[i], left + dp(16), y + itemH / 2 + dp(5), NOTE, disabled ? DIM : TEXT, sans, 0f);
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

    /** Splits a paragraph into the lines that fit {@code maxWidth}: words only, so nothing is ever cut at the edge. */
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
}
