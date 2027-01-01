package jp.otojimaku.testplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;

/**
 * 見終わった画面の代わり。右上に「もう一度観る」、右下に「次のエピソード」のカードを、1枚の絵として描く。
 * Jetpack Composeで作った画面と同じく、部品は仮想のもので、文字で探す機能（findAccessibilityNodeInfosByText）には答えない。
 * kind: compose＝カードが押せる、image＝カードの中の絵だけが押せる、touch＝押せる部品はなく、指で触った時だけ動く、mute＝部品をいっさい出さないが、指で触ると動く、deaf＝部品を出さず、触っても動かない、lie＝「押した」と答えるが動かず、指で触ると動く
 */
final class EndCard extends View {
    private final String kind;
    private final Runnable next, again;
    boolean last;                    // 最後の話。「もう一度観る」だけを出す
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    EndCard(Context c, String kind, Runnable next, Runnable again) {
        super(c);
        this.kind = kind;
        this.next = next;
        this.again = again;
        setBackgroundColor(0xFF00050C);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 1 カード、2 絵、3 「次のエピソード」、4 題名、5 もう一度観る */
    private Rect place(int id) {
        int r = getWidth() - dp(14), b = getHeight() - dp(43), l = r - dp(200), t = b - dp(164);
        if (id == 1) return new Rect(l, t, r, b);
        if (id == 2) return new Rect(l, t, r, t + dp(112));
        if (id == 3) return new Rect(l + dp(7), t + dp(120), l + dp(87), t + dp(136));
        if (id == 4) return new Rect(l + dp(7), t + dp(138), r - dp(7), t + dp(156));
        return new Rect(r - dp(154), dp(28), r, dp(64));
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!last) {
            paint.setColor(0xFF232D3B);
            c.drawRect(place(1), paint);
            paint.setColor(0xFF7A5230);
            c.drawRect(place(2), paint);
        }
        paint.setColor(0xFF1A1F27);
        c.drawRect(place(5), paint);
        paint.setColor(Color.WHITE);
        paint.setTextSize(dp(12));
        if (!last) c.drawText("次のエピソード", place(3).left, place(3).bottom - dp(3), paint);
        if (!last) c.drawText("第2話 試験の話/…", place(4).left, place(4).bottom - dp(3), paint);
        c.drawText("もう一度観る", place(5).left + dp(30), place(5).centerY() + dp(4), paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            if (!last && !kind.equals("deaf") && place(1).contains((int) e.getX(), (int) e.getY())) next.run();
            else if (place(5).contains((int) e.getX(), (int) e.getY())) again.run();
        }
        return true;
    }

    @Override
    public AccessibilityNodeProvider getAccessibilityNodeProvider() {
        return kind.equals("mute") || kind.equals("deaf") ? null : new AccessibilityNodeProvider() {
            @Override
            public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
                if (id == View.NO_ID) {
                    AccessibilityNodeInfo n = AccessibilityNodeInfo.obtain(EndCard.this);
                    onInitializeAccessibilityNodeInfo(n);
                    n.setClickable(true); // 画面全体を触ると、操作の表示が出る
                    n.addChild(EndCard.this, 5);
                    if (!last) n.addChild(EndCard.this, 1);
                    return n;
                }
                AccessibilityNodeInfo n = AccessibilityNodeInfo.obtain(EndCard.this, id);
                n.setPackageName(getContext().getPackageName());
                n.setClassName("android.view.View");
                n.setParent(EndCard.this, id == 1 || id == 5 ? View.NO_ID : 1);
                int[] at = new int[2];
                getLocationOnScreen(at);
                Rect r = place(id);
                r.offset(at[0], at[1]);
                n.setBoundsInScreen(r);
                n.setVisibleToUser(true);
                n.setEnabled(true);
                if (id == 1) for (int i = 2; i <= 4; i++) n.addChild(EndCard.this, i);
                if (id == 3) n.setText("次のエピソード");
                if (id == 4) n.setText("第2話 試験の話/…");
                if (id == 5) n.setText("もう一度観る");
                if (id == 5 || id == 1 && (kind.equals("compose") || kind.equals("lie")) || id == 2 && kind.equals("image")) {
                    n.setClickable(true);
                    n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
                }
                return n;
            }

            @Override
            public boolean performAction(int id, int action, Bundle b) {
                if (action != AccessibilityNodeInfo.ACTION_CLICK) return false;
                if (id == 5) again.run();
                else if (id == 1 && kind.equals("compose") || id == 2 && kind.equals("image")) next.run();
                else return id == View.NO_ID || id == 1 && kind.equals("lie");
                return true;
            }
        };
    }
}
