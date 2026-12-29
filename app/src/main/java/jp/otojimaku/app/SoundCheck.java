package jp.otojimaku.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.util.ArrayList;
import java.util.List;

/** 補聴器（Bluetooth）とスピーカーから、同時に音を出せるかを確かめる。 */
final class SoundCheck {
    private static final int RATE = 48000;
    static final int SECONDS = 6;

    private final AudioManager audio;
    private final List<AudioTrack> tracks = new ArrayList<>();

    SoundCheck(Context c) {
        audio = c.getSystemService(AudioManager.class);
    }

    /** つながっているBluetoothの音の出口。なければnull */
    AudioDeviceInfo aid() {
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == 23 /* HEARING_AID */ || t == 26 /* BLE_HEADSET */
                    || t == 27 /* BLE_SPEAKER */ || t == 30 /* BLE_BROADCAST */) return d;
        }
        return null;
    }

    AudioDeviceInfo speaker() {
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return d;
        }
        return null;
    }

    /** 「ピッ、ピッ」と6秒鳴らす。@param both 補聴器とスピーカーの両方に、それぞれ向けて出す。falseなら、今の設定のまま出す */
    void play(boolean both) {
        stop();
        if (both) {
            track(aid());
            track(speaker());
        } else {
            track(null);
        }
        for (AudioTrack t : tracks) t.play();
    }

    private void track(AudioDeviceInfo to) {
        short[] pcm = beeps();
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length * 2).build();
        t.write(pcm, 0, pcm.length);
        if (to != null) t.setPreferredDevice(to);
        tracks.add(t);
    }

    /** 低い音（触ると震えで分かる）と、会話の高さの音を混ぜる。耳を守るため、音は控えめにし、急に鳴らさない。 */
    static short[] beeps() {
        short[] x = new short[RATE * SECONDS];
        for (int i = 0; i < x.length; i++) {
            double t = i / (double) RATE, in = t % 1;
            double loud = in > 0.6 ? 0 : Math.min(1, Math.min(in, 0.6 - in) / 0.05);
            x[i] = (short) (loud * 0.12 * 32767 * (Math.sin(2 * Math.PI * 200 * t) + Math.sin(2 * Math.PI * 500 * t) + 0.6 * Math.sin(2 * Math.PI * 1000 * t)));
        }
        return x;
    }

    void stop() {
        for (AudioTrack t : tracks) t.release();
        tracks.clear();
    }

    /** 聞こえ方から分かること。@param both 両方に向けて出した時の結果か @param heard 0=両方 1=補聴器だけ 2=スピーカーだけ 3=聞こえない */
    static String verdict(boolean both, int heard) {
        if (heard == 3) return "音量が小さいか、消音になっています。音量を上げて、もう一度鳴らしてください。";
        if (!both) {
            return heard == 0 ? "○ 補聴器とスピーカーから、同時に音を出せます。今の設定のままで使えます。"
                    : "今の設定では、片方だけです。「音の設定を開く」で「Bluetooth ＋ 内蔵スピーカー」に近い名前の項目を選び、もう一度 1 を押してください。項目がなければ 2 を押してください。";
        }
        return heard == 0 ? "△ 設定に項目がなくても、このTVは両方へ同時に音を出せます。「おとじまく」に音を分けて出す機能を足せるので、この画面の写真をClaudeに送ってください。"
                : "× この機種では、同時に出せません。補聴器だけで聞く時は、"
                        + (android.os.Build.VERSION.SDK_INT >= 29 ? "「先に字幕化して見る」" : "MacをHDMIでつなぐ見方") + "なら字幕が出ます。";
    }
}
