import java.util.Base64;

import jp.otojimaku.core.Seal;

/** テスト用：合言葉で暗号化した1通を、base64で出力する。 */
public class SendTest {
    public static void main(String[] a) throws Exception {
        System.out.println(Base64.getEncoder().encodeToString(new Seal(a[0]).seal(a[1])));
    }
}
