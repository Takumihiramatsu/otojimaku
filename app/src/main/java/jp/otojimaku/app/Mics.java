package jp.otojimaku.app;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;

/** 使えるマイクを調べる。TVではUSBマイクを優先する。 */
final class Mics {
    private Mics() {}

    static AudioDeviceInfo usb(Context c) {
        for (AudioDeviceInfo d : inputs(c)) if (isUsb(d)) return d;
        return null;
    }

    static String describe(Context c) {
        AudioDeviceInfo usb = usb(c);
        if (usb != null) return "USBマイク（" + usb.getProductName() + "）";
        for (AudioDeviceInfo d : inputs(c)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC) return "内蔵マイク";
        }
        return "見つかりません（USBマイクを挿してください）";
    }

    private static AudioDeviceInfo[] inputs(Context c) {
        return ((AudioManager) c.getSystemService(Context.AUDIO_SERVICE)).getDevices(AudioManager.GET_DEVICES_INPUTS);
    }

    private static boolean isUsb(AudioDeviceInfo d) {
        return d.getType() == AudioDeviceInfo.TYPE_USB_DEVICE || d.getType() == AudioDeviceInfo.TYPE_USB_HEADSET
                || d.getType() == AudioDeviceInfo.TYPE_USB_ACCESSORY;
    }
}
