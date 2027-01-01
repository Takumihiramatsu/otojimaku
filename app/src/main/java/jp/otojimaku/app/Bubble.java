package jp.otojimaku.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;

/** ほかのアプリを使っている間、字幕づくりの進み具合を出す丸いボタン。指で動かせる。押すと案内が開く。 */
final class Bubble {
    /** 作り直しても、置いた場所を覚えておく（画面に対する割合）。 */
    private static float left = 1;
    private static float top = 0.32f;

    private final WindowManager wm;
    private final DisplayMetrics metrics;
    private final WindowManager.LayoutParams place;
    private final Face face;
    private final int size;

    Bubble(Context context, Runnable open) {
        wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        metrics = context.getResources().getDisplayMetrics();
        size = Math.round(66 * metrics.density);
        face = new Face(context, open);
        place = new WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH, PixelFormat.TRANSLUCENT);
        place.gravity = Gravity.TOP | Gravity.START;
        settle();
        Ui.tell(face, "丸いボタン");
        wm.addView(face, place);
    }

    /** @param part 0〜1。分からなければ-1 @param awake 作っている間は、画面が消えないようにする */
    void show(String word, float part, int color, boolean awake) {
        face.word = word;
        face.part = part;
        face.color = color;
        face.setContentDescription("おとじまく　字幕づくり　" + word + (part >= 0 ? "　" + Math.round(part * 100) + "%" : ""));
        face.invalidate();
        int flags = awake ? place.flags | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON : place.flags & ~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (flags == place.flags) return;
        place.flags = flags;
        wm.updateViewLayout(face, place);
    }

    void remove() {
        wm.removeView(face);
    }

    private void settle() {
        int gap = Math.round(6 * metrics.density);
        place.x = left < 0.5f ? gap : metrics.widthPixels - size - gap;
        place.y = Math.round(Math.max(0.05f, Math.min(0.85f, top)) * metrics.heightPixels);
    }

    private final class Face extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Runnable open;
        private String word = "";
        private float part = -1;
        private int color = Ui.AMBER;
        private float downX, downY, fromX, fromY;
        private boolean moved;

        Face(Context c, Runnable open) {
            super(c);
            this.open = open;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float d = metrics.density, c = size / 2f, r = c - 5 * d;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xF010141C);
            canvas.drawCircle(c, c, c - d, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(5 * d);
            paint.setColor(Ui.LINE);
            canvas.drawCircle(c, c, r, paint);
            paint.setColor(color);
            if (part >= 0) canvas.drawArc(c - r, c - r, c + r, c + r, -90, 360 * part, false, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(11 * d);
            canvas.drawText(word, c, part >= 0 ? c - 4 * d : c + 4 * d, paint);
            if (part < 0) return;
            paint.setColor(Color.WHITE);
            paint.setTextSize(15 * d);
            canvas.drawText(Math.round(part * 100) + "%", c, c + 13 * d, paint);
        }

        @SuppressLint("ClickableViewAccessibility") // performClickは、動かさなかった時に呼ぶ
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            CaptionService.touched = android.os.SystemClock.elapsedRealtime(); // ほかのアプリを触った時も、触ったことだけが届く（場所や内容は分からない）
            if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) return false;
            float x = e.getRawX(), y = e.getRawY();
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downX = x;
                downY = y;
                fromX = place.x;
                fromY = place.y;
                moved = false;
            } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                moved |= Math.hypot(x - downX, y - downY) > ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (moved) {
                    place.x = Math.round(fromX + x - downX);
                    place.y = Math.round(fromY + y - downY);
                    wm.updateViewLayout(this, place);
                }
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                if (moved) { // 近い方の端へ寄せる
                    left = (place.x + size / 2f) / metrics.widthPixels;
                    top = place.y / (float) metrics.heightPixels;
                    settle();
                    wm.updateViewLayout(this, place);
                } else {
                    performClick();
                }
            }
            return true;
        }

        @Override
        public boolean performClick() {
            super.performClick();
            open.run();
            return true;
        }
    }
}
