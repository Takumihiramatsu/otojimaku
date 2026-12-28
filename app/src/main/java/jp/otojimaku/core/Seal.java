package jp.otojimaku.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** 合言葉から作った鍵で、スマホ→TVの通信を暗号化する（AES-GCM）。合言葉が違うと読めず、偽の字幕も出せない。 */
public final class Seal {
    private static final int NONCE = 12;
    private static final byte[] SALT = "otojimaku-v2".getBytes(StandardCharsets.UTF_8);

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    /** 鍵の計算に少し時間がかかるので、画面の処理とは別のスレッドで作ること。 */
    public Seal(String code) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(code.toCharArray(), SALT, 60000, 128);
        key = new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(), "AES");
    }

    public byte[] seal(String text) throws GeneralSecurityException {
        byte[] nonce = new byte[NONCE];
        random.nextBytes(nonce);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
        byte[] body = c.doFinal(text.getBytes(StandardCharsets.UTF_8));
        byte[] out = Arrays.copyOf(nonce, NONCE + body.length);
        System.arraycopy(body, 0, out, NONCE, body.length);
        return out;
    }

    /** 合言葉が違う・壊れている場合は null。 */
    public String open(byte[] data, int length) {
        if (length <= NONCE) return null;
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, data, 0, NONCE));
            return new String(c.doFinal(data, NONCE, length - NONCE), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }
}
