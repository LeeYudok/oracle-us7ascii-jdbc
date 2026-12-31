package kr.doksam.oracle.us7ascii;

import org.junit.Test;

import java.sql.SQLException;
import java.util.Properties;

import static org.junit.Assert.*;

/** 문자셋 설정과 변환 규칙. Oracle 없이 실행한다. */
public class CharsetCodecTest {

    private static String allHangul() {
        StringBuilder sb = new StringBuilder();
        for (char c = '가'; c <= '힣'; c++) {
            sb.append(c);
        }
        return sb.toString();
    }

    private static CharsetCodec codec(String name) throws SQLException {
        return CharsetCodec.of(name, null);
    }

    private static void roundTrip(String charset, String text) throws SQLException {
        CharsetCodec c = codec(charset);
        String iso = c.toDb(text);
        assertEquals(charset, text, c.toApp(iso));
        StringBuilder ff = new StringBuilder(); // Oracle이 U+FFxx로 돌려주는 경우
        for (char x : iso.toCharArray()) {
            ff.append(x > 127 ? (char) (0xFF00 | x) : x);
        }
        assertEquals(charset + " U+FFxx", text, c.toApp(ff.toString()));
    }

    @Test
    public void 한글_11172자를_모두_왕복한다() throws SQLException {
        roundTrip(null, allHangul());
        roundTrip("MS949", allHangul());
        roundTrip("UTF-8", allHangul());
        roundTrip("GB18030", allHangul());
    }

    @Test
    public void 문자셋마다_왕복한다() throws SQLException {
        roundTrip("UTF-8", "한글 日本語 中文 Ελλ Привет é € 😀");
        roundTrip("EUC-KR", "한글 漢字");
        roundTrip("Shift_JIS", "日本語カナ");
        roundTrip("windows-31j", "日本語①");
        roundTrip("EUC-JP", "日本語");
        roundTrip("GBK", "简体中文");
        roundTrip("Big5", "繁體中文");
        roundTrip("windows-1252", "é €");
        roundTrip("windows-874", "ภาษาไทย");
    }

    @Test
    public void 저장할_수_없는_글자는_오류다() throws SQLException {
        for (String[] c : new String[][] {{"EUC-KR", "뷁"}, {"MS949", "a😀"}, {"MS949", "\uFFFD"}, {"UTF-8", "\uD83D"}}) {
            try {
                codec(c[0]).toDb(c[1]);
                fail(c[0]);
            } catch (SQLException expected) {
                assertFalse("내용은 메시지에 넣지 않는다", expected.getMessage().contains(c[1]));
            }
        }
        assertEquals("a?", CharsetCodec.of("MS949", "replace").toDb("a😀"));
    }

    @Test
    public void 쓸_수_없는_설정은_거절한다() {
        for (String[] c : new String[][] {{"UTF-16", null}, {"UTF-16LE", null}, {"IBM037", null},
                {"없는문자셋", null}, {"NOPE", null}, {"MS949", "ignore"}}) {
            try {
                CharsetCodec.of(c[0], c[1]);
                fail(c[0]);
            } catch (SQLException expected) {
                assertNotNull(expected.getMessage());
            }
        }
    }

    @Test
    public void URL_속성_시스템속성_순서로_정한다() throws SQLException {
        Properties p = new Properties();
        p.setProperty("user", "u");
        p.setProperty(CharsetCodec.PROP_CHARSET, "GBK");
        CharsetDriver.Target t = CharsetDriver.Target.parse(
                "jdbc:oracle:us7ascii:charset=UTF-8:unmappable=replace:thin:@//h:1521/S", p);
        assertEquals("jdbc:oracle:thin:@//h:1521/S", t.url);
        assertEquals("UTF-8", t.codec.getCharset().name());
        assertEquals("replace", t.unmappable);
        assertEquals("Oracle에는 넘기지 않는다", 1, t.info.size());
        assertEquals("호출한 쪽의 속성은 그대로", 2, p.size());

        String plain = "jdbc:oracle:us7ascii:thin:u/p@h:1521:S";
        assertEquals("GBK", CharsetDriver.Target.parse(plain, p).codec.getCharset().name());
        System.setProperty(CharsetCodec.PROP_CHARSET, "Shift_JIS");
        try {
            assertEquals("GBK", CharsetDriver.Target.parse(plain, p).codec.getCharset().name());
            assertEquals("Shift_JIS", CharsetDriver.Target.parse(plain, null).codec.getCharset().name());
        } finally {
            System.clearProperty(CharsetCodec.PROP_CHARSET);
        }
        assertEquals("x-windows-949", CharsetDriver.Target.parse(plain, null).codec.getCharset().name());
        assertEquals("jdbc:oracle:thin:u/p@h:1521:S", CharsetDriver.Target.parse(plain, null).url);
    }

    @Test
    public void 리터럴만_바꾼다() throws SQLException {
        CharsetCodec c = codec("UTF-8");
        assertEquals("SELECT UTL_RAW.CAST_TO_VARCHAR2(HEXTORAW('EAB080')) FROM t -- 'ㄱ'\n",
                c.transform("SELECT '가' FROM t -- 'ㄱ'\n"));
        assertEquals("SELECT /* it's 가 */ 'a' FROM t", c.transform("SELECT /* it's 가 */ 'a' FROM t"));
        assertEquals("SELECT 1 AS \"이름'\" FROM t", c.transform("SELECT 1 AS \"이름'\" FROM t"));
        assertEquals("SELECT (UNISTR('\\AC00''')) FROM t", c.transform("SELECT N'가''' FROM t"));
        assertEquals("SELECT UTL_RAW.CAST_TO_VARCHAR2(HEXTORAW('EAB08027')) FROM t",
                c.transform("SELECT q'[가']' FROM t"));
    }
}
