package jp.otojimaku.app;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;

import java.util.Collections;
import java.util.List;

/** 動画アプリの再生位置・速さを読み、許される範囲で操作する。「通知へのアクセス」が許可されている時だけ使える。 */
final class Player {
    private final Context context;
    private MediaController controller;
    private String only;          // このアプリだけを見る。空なら、再生中のアプリを探す
    private long rawAt = -1;      // 最後に知らされた位置と、その時刻
    private long rawTime;
    private long playingSince = -1;
    private double candidate;     // 位置の進み方から求めた、直近の速さ
    private double measured;      // 2回続けて同じだった速さ。0なら不明
    private float told;           // 動画アプリが申告している速さ

    /** @param only 見るアプリ。空なら、再生中のアプリを探す */
    Player(Context context, String only) {
        this.context = context;
        this.only = only;
    }

    /** 0.5秒ごとに呼ぶ。 */
    synchronized void refresh() {
        List<MediaController> all;
        try {
            all = ProbeService.allowed(context) ? context.getSystemService(MediaSessionManager.class)
                    .getActiveSessions(new ComponentName(context, MediaAccess.class)) : Collections.emptyList();
        } catch (SecurityException e) {
            all = Collections.emptyList();
        }
        MediaController found = null;
        for (MediaController c : all) {
            if (c.getPackageName().equals(context.getPackageName()) || c.getPlaybackState() == null) continue;
            if (!only.isEmpty() && !only.equals(c.getPackageName())) continue;
            boolean same = controller != null && c.getSessionToken().equals(controller.getSessionToken());
            boolean playing = c.getPlaybackState().getState() == PlaybackState.STATE_PLAYING;
            if (playing || found == null && (same || !only.isEmpty())) found = c;
        }
        if (found == null || controller == null || !found.getSessionToken().equals(controller.getSessionToken())) {
            rawAt = playingSince = -1;
            measured = candidate = 0;
        }
        controller = found;
        PlaybackState s = state();
        if (s == null) return;
        if (s.getPlaybackSpeed() != told && s.getPlaybackSpeed() > 0) { // 速さを変えた。前の速さで測った値は使わない
            told = s.getPlaybackSpeed();
            rawAt = playingSince = -1;
            measured = candidate = 0;
        }
        if (s.getState() != PlaybackState.STATE_PLAYING) {
            rawAt = playingSince = -1;
            return;
        }
        long at = s.getPosition(), time = s.getLastPositionUpdateTime(), now = SystemClock.elapsedRealtime();
        if (playingSince < 0 || at < rawAt) { // 再生や移動の直後は、位置が遅れて進み始めるので測らない
            playingSince = now;
            rawAt = -1;
        }
        if (now - playingSince < 2000) return;
        if (rawAt >= 0 && time - rawTime >= 3000) {
            double r = (at - rawAt) / (double) (time - rawTime);
            // 位置が飛んでいなければ、速さの申告が正しいかを確かめられる
            if (r <= 0.4 || r >= 3.2) r = 0;
            measured = r > 0 && Math.abs(r - candidate) < 0.06 ? r : 0;
            candidate = r;
        }
        if (rawAt < 0 || time - rawTime >= 3000) {
            rawAt = at;
            rawTime = time;
        }
    }

    private PlaybackState state() {
        return controller == null ? null : controller.getPlaybackState();
    }

    /** 再生の情報が分かるか。 */
    synchronized boolean known() {
        PlaybackState s = state();
        return s != null && s.getPosition() >= 0 && s.getLastPositionUpdateTime() > 0;
    }

    synchronized boolean playing() {
        PlaybackState s = state();
        return s != null && s.getState() == PlaybackState.STATE_PLAYING;
    }

    /** 見終わって止まったか。一時停止とは別に申告する動画アプリが多い。 */
    synchronized boolean stopped() {
        PlaybackState s = state();
        return s != null && s.getState() == PlaybackState.STATE_STOPPED;
    }

    /** 読み込みや移動の途中か。 */
    synchronized boolean loading() {
        PlaybackState s = state();
        if (s == null) return false;
        int n = s.getState();
        return n == PlaybackState.STATE_BUFFERING || n == PlaybackState.STATE_CONNECTING
                || n == PlaybackState.STATE_FAST_FORWARDING || n == PlaybackState.STATE_REWINDING;
    }

    /** 今のアプリだけを見る。途中でほかのアプリが音を鳴らしても、取り違えない。 */
    synchronized void keep() {
        if (controller != null && only.isEmpty()) only = controller.getPackageName();
    }

    /** 動画アプリの名前（パッケージ名）。分からなければ空文字 */
    synchronized String app() {
        return !only.isEmpty() ? only : controller == null ? "" : controller.getPackageName();
    }

    /** 再生速度。分からなければ0 */
    synchronized double speed() {
        PlaybackState s = state();
        if (s == null || s.getState() != PlaybackState.STATE_PLAYING) return 0;
        double said = s.getPlaybackSpeed();
        if (measured > 0 && Math.abs(measured - said) > 0.12) return Math.round(measured * 20) / 20.0;
        return said > 0.4 && said < 3.2 ? said : 0;
    }

    /** 今の再生位置（秒）。分からなければNaN */
    synchronized double seconds() {
        if (!known()) return Double.NaN;
        PlaybackState s = state();
        long at = s.getPosition();
        if (s.getState() == PlaybackState.STATE_PLAYING) {
            at += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
        }
        return at / 1000.0;
    }

    /** 作品の長さ（秒）。分からなければ0 */
    synchronized double length() {
        MediaMetadata m = controller == null ? null : controller.getMetadata();
        long d = m == null ? 0 : m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        return d > 0 ? d / 1000.0 : 0;
    }

    /** 題名。分からなければ空文字 */
    synchronized String title() {
        MediaMetadata m = controller == null ? null : controller.getMetadata();
        CharSequence t = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_TITLE);
        return t == null ? "" : t.toString();
    }

    /** 作品を見分けるための、題名と長さ。分からなければ空文字 */
    synchronized String film() {
        MediaMetadata m = controller == null ? null : controller.getMetadata();
        if (m == null) return "";
        CharSequence title = m.getText(MediaMetadata.METADATA_KEY_TITLE);
        long length = Math.round(length() / 5); // 長さは、わずかに変わって届くことがある
        return title == null && length == 0 ? "" : title + "/" + length;
    }

    private boolean can(long action) {
        PlaybackState s = state();
        return s != null && (s.getActions() & action) != 0;
    }

    synchronized boolean seekable() {
        return can(PlaybackState.ACTION_SEEK_TO);
    }

    synchronized boolean pause() {
        if (controller == null) return false;
        controller.getTransportControls().pause();
        return true;
    }

    /** 次の話へ。@return 操作できたらtrue */
    synchronized boolean next() {
        if (can(PlaybackState.ACTION_SKIP_TO_NEXT)) {
            controller.getTransportControls().skipToNext();
            return true;
        }
        PlaybackState s = state();
        if (s != null) for (PlaybackState.CustomAction c : s.getCustomActions()) { // 動画アプリが独自に用意した「次へ」
            String n = c.getName() + " " + c.getAction();
            if (n.contains("次") || n.toLowerCase(java.util.Locale.ROOT).contains("next")) {
                controller.getTransportControls().sendCustomAction(c, null);
                return true;
            }
        }
        return false;
    }

    /** 記録用：動画アプリの再生の様子。題名は書かない。 */
    synchronized String describe() {
        PlaybackState s = state();
        if (s == null) return "再生の情報なし";
        StringBuilder b = new StringBuilder();
        for (PlaybackState.CustomAction c : s.getCustomActions()) b.append('[').append(c.getName()).append(']');
        return String.format(java.util.Locale.ROOT, "状態%d 位置%.0f 長さ%.0f 速さ%.1f 操作%x%s", s.getState(), seconds(), length(), s.getPlaybackSpeed(), s.getActions(), b);
    }

    synchronized void play() {
        if (controller != null) controller.getTransportControls().play();
    }

    /** @return 操作できたらtrue */
    synchronized boolean seek(double seconds) {
        if (!can(PlaybackState.ACTION_SEEK_TO)) return false;
        controller.getTransportControls().seekTo(Math.round(seconds * 1000));
        return true;
    }

    /** @return 操作できたらtrue */
    synchronized boolean setSpeed(float speed) {
        if (!can(PlaybackState.ACTION_SET_PLAYBACK_SPEED)) return false;
        controller.getTransportControls().setPlaybackSpeed(speed);
        return true;
    }
}
