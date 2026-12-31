package kr.doksam.oracle.us7ascii;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.StringReader;
import java.io.Writer;
import java.nio.charset.Charset;
import java.sql.*;
import java.util.Properties;

import static org.junit.Assert.*;

/** 여러 문자셋을 실제 US7ASCII Oracle에 저장하고 바이트까지 확인한다. test-db.properties가 필요하다. */
public class AnyCharsetDbTest {

    private static final String[][] CASES = {
            {"MS949", "한글 뷁 똠방각하 漢字"}, {"EUC-KR", "한글 漢字"}, {"UTF-8", "한글 뷁 日本 é 😀"},
            {"Shift_JIS", "日本語カナ表"}, {"GBK", "简体中文"}, {"Big5", "繁體中文功"}, {"windows-1252", "é €"}};

    private final Properties db = new Properties();
    private Connection conn;

    @Before
    public void config() throws Exception {
        try (FileInputStream in = new FileInputStream("test-db.properties")) {
            db.load(in);
        } catch (FileNotFoundException e) {
            Assume.assumeNoException(e);
        }
        Class.forName("kr.doksam.oracle.us7ascii.CharsetDriver");
        open("MS949");
        try (Statement s = conn.createStatement()) {
            try {
                s.execute("DROP TABLE any_charset PURGE");
            } catch (SQLException ignored) {
                // 처음 실행
            }
            s.execute("CREATE TABLE any_charset (id NUMBER PRIMARY KEY, v VARCHAR2(4000), "
                    + "n NVARCHAR2(200), c CLOB, nc NCLOB)");
        }
    }

    @After
    public void close() throws SQLException {
        if (conn != null) {
            conn.close();
        }
    }

    private void open(String charset) throws SQLException {
        close();
        Properties p = new Properties();
        p.setProperty("user", db.getProperty("db.username"));
        p.setProperty("password", db.getProperty("db.password"));
        if ("sysdba".equalsIgnoreCase(db.getProperty("db.role"))) {
            p.setProperty("internal_logon", "sysdba");
        }
        conn = DriverManager.getConnection("jdbc:oracle:us7ascii:charset=" + charset + ":thin:@"
                + db.getProperty("db.host") + ":" + db.getProperty("db.port") + ":" + db.getProperty("db.sid"), p);
    }

    private static String hex(String s, String charset) {
        StringBuilder sb = new StringBuilder();
        for (byte b : s.getBytes(Charset.forName(charset))) {
            sb.append(String.format("%02X", b));
        }
        return sb.toString();
    }

    private String one(String sql) throws SQLException {
        try (Statement s = conn.createStatement(); ResultSet r = s.executeQuery(sql)) {
            assertTrue(sql, r.next());
            return r.getString(1);
        }
    }

    private void update(String sql, Object... args) throws SQLException {
        try (PreparedStatement p = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                p.setObject(i + 1, args[i]);
            }
            p.executeUpdate();
        }
    }

    @Test
    public void DB_문자셋은_US7ASCII다() throws SQLException {
        assertEquals("US7ASCII",
                one("SELECT value FROM nls_database_parameters WHERE parameter='NLS_CHARACTERSET'"));
    }

    @Test
    public void 모든_쓰기_경로가_같은_바이트를_저장한다() throws Exception {
        for (String[] c : CASES) {
            open(c[0]);
            String text = c[1];
            String hex = hex(text, c[0]);
            update("DELETE FROM any_charset");
            try (PreparedStatement p = conn.prepareStatement("INSERT INTO any_charset(id, v) VALUES (?, ?)")) {
                p.setInt(1, 1);
                p.setString(2, text);
                p.addBatch();
                p.setInt(1, 2);
                p.setObject(2, text);
                p.addBatch();
                p.setInt(1, 3);
                p.setObject(2, text, Types.VARCHAR);
                p.addBatch();
                p.executeBatch();
            }
            try (Statement s = conn.createStatement()) {
                s.executeUpdate("INSERT INTO any_charset(id, v) VALUES (4, '" + text + "')");
            }
            try (CallableStatement p = conn.prepareCall("BEGIN INSERT INTO any_charset(id, v) VALUES (5, ?); END;")) {
                p.setString(1, text);
                p.execute();
            }
            for (int id = 1; id <= 5; id++) {
                assertEquals(c[0] + " 저장 바이트 " + id, hex,
                        one("SELECT RAWTOHEX(UTL_RAW.CAST_TO_RAW(v)) FROM any_charset WHERE id=" + id));
                assertEquals(c[0] + " 읽기 " + id, text, one("SELECT v FROM any_charset WHERE id=" + id));
            }
            try (PreparedStatement p = conn.prepareStatement("SELECT COUNT(*) FROM any_charset WHERE v = ?")) {
                p.setString(1, text);
                try (ResultSet r = p.executeQuery()) {
                    r.next();
                    assertEquals(c[0] + " 조건 검색", 5, r.getInt(1));
                }
            }
            assertEquals("5", one("SELECT COUNT(*) FROM any_charset WHERE v = '" + text + "'"));
        }
    }

    @Test
    public void 한글_11172자를_저장하고_읽는다() throws Exception {
        for (String cs : new String[] {"MS949", "UTF-8"}) {
            open(cs);
            update("DELETE FROM any_charset");
            StringBuilder back = new StringBuilder();
            StringBuilder all = new StringBuilder();
            for (int from = 0xAC00, id = 1; from <= 0xD7A3; from += 1000, id++) {
                StringBuilder part = new StringBuilder();
                for (int c = from; c < from + 1000 && c <= 0xD7A3; c++) {
                    part.append((char) c);
                }
                update("INSERT INTO any_charset(id, v) VALUES (?, ?)", id, part.toString());
                all.append(part);
                back.append(one("SELECT v FROM any_charset WHERE id=" + id));
            }
            assertEquals(cs, all.toString(), back.toString());
        }
    }

    @Test
    public void 유니코드_컬럼은_변환하지_않는다() throws Exception {
        String text = "한글 뷁 😀 é";
        try (PreparedStatement p = conn.prepareStatement("INSERT INTO any_charset(id, n, nc) VALUES (?, ?, ?)")) {
            p.setInt(1, 1);
            p.setNString(2, text);
            p.setNCharacterStream(3, new StringReader(text), text.length());
            p.executeUpdate();
            p.setInt(1, 2);
            p.setObject(2, text, Types.NVARCHAR);
            p.setNString(3, text);
            p.executeUpdate();
        }
        try (Statement s = conn.createStatement()) {
            s.executeUpdate("INSERT INTO any_charset(id, n, nc) VALUES (3, N'" + text + "', N'" + text + "')");
            try (ResultSet r = s.executeQuery("SELECT n, nc FROM any_charset ORDER BY id")) {
                for (int id = 1; id <= 3; id++) {
                    assertTrue(r.next());
                    assertEquals("getString " + id, text, r.getString(1));
                    assertEquals("getNString " + id, text, r.getNString("N"));
                    assertEquals("getObject " + id, text, r.getObject(1));
                    assertEquals("NCLOB " + id, text, r.getString(2));
                    Clob c = r.getClob(2);
                    assertEquals("getClob " + id, text, c.getSubString(1, (int) c.length()));
                }
            }
        }
    }

    @Test
    public void CLOB을_나눠_읽고_고친다() throws Exception {
        for (String[] c : CASES) {
            open(c[0]);
            update("DELETE FROM any_charset");
            StringBuilder sb = new StringBuilder("a");
            while (sb.length() < 20000) {
                sb.append(c[1]);
            }
            String big = sb.toString();
            try (PreparedStatement p = conn.prepareStatement("INSERT INTO any_charset(id, c) VALUES (1, ?)")) {
                p.setClob(1, new StringReader(big));
                p.executeUpdate();
            }
            conn.setAutoCommit(false);
            try (Statement s = conn.createStatement();
                    ResultSet r = s.executeQuery("SELECT c FROM any_charset WHERE id=1 FOR UPDATE")) {
                r.next();
                Clob clob = r.getClob(1);
                assertEquals(c[0], big.length(), clob.length());
                StringBuilder got = new StringBuilder();
                for (long pos = 1; pos <= clob.length(); pos += 777) {
                    got.append(clob.getSubString(pos, 777));
                }
                assertEquals(c[0], big, got.toString());
                assertTrue(((Object) r.getObject(1)) instanceof CharsetClob);

                String first = c[1].substring(0, 1);
                clob.setString(1, "x" + first + "y", 1, 1); // 1바이트 글자를 여러 바이트 글자로
                Writer w = clob.setCharacterStream(clob.length() + 1);
                w.write(c[1]);
                w.close();
                String want = first + big.substring(1) + c[1];
                assertEquals(c[0], want, clob.getSubString(1, (int) clob.length()));
                clob.truncate(3);
                assertEquals(c[0], want.substring(0, 3), clob.getSubString(1, 100));
            }
            conn.commit();
            conn.setAutoCommit(true);
            assertEquals(c[0], c[1].substring(0, 1), one("SELECT c FROM any_charset WHERE id=1").substring(0, 1));

            Clob made = conn.createClob();
            made.setString(1, c[1]);
            update("INSERT INTO any_charset(id, c) VALUES (2, ?)", made);
            assertEquals(c[0], c[1], one("SELECT c FROM any_charset WHERE id=2"));
        }
    }

    /** ojdbc6은 스크롤 커서에서 문자열을 U+FFFD로 바꾼다. */
    @Test
    public void 스크롤_커서로_읽는다() throws Exception {
        for (String[] c : CASES) {
            open(c[0]);
            update("DELETE FROM any_charset");
            try (PreparedStatement p = conn.prepareStatement("INSERT INTO any_charset(id, v, n, c) VALUES (?, ?, ?, ?)")) {
                for (int id = 1; id <= 3; id++) {
                    p.setInt(1, id);
                    p.setString(2, c[1] + id);
                    p.setNString(3, "뷁😀");
                    p.setString(4, c[1] + c[1]);
                    p.executeUpdate();
                }
            }
            for (int type : new int[] {ResultSet.TYPE_SCROLL_INSENSITIVE, ResultSet.TYPE_SCROLL_SENSITIVE}) {
                try (PreparedStatement p = conn.prepareStatement(
                        "SELECT v, n, c FROM any_charset ORDER BY id", type, ResultSet.CONCUR_READ_ONLY);
                        ResultSet r = p.executeQuery()) {
                    assertTrue(r.last());
                    for (int id = 3; id >= 1; id--, r.previous()) {
                        assertEquals(c[0], c[1] + id, r.getString(1));
                        assertEquals(c[0], c[1] + id, r.getString("V"));
                        assertEquals(c[0], c[1] + id, r.getObject(1));
                        assertEquals(c[0], "뷁😀", r.getString(2));
                        assertEquals(c[0], c[1] + c[1], r.getString(3));
                        assertEquals(c[0], c[1] + c[1], r.getClob(3).getSubString(1, 1000));
                    }
                }
            }
        }
    }

    @Test
    public void 결과집합에서_고친다() throws Exception {
        for (String[] c : CASES) {
            open(c[0]);
            update("DELETE FROM any_charset");
            update("INSERT INTO any_charset(id, v) VALUES (1, 'a')");
            try (Statement s = conn.createStatement(ResultSet.TYPE_SCROLL_SENSITIVE, ResultSet.CONCUR_UPDATABLE);
                    ResultSet r = s.executeQuery("SELECT id, v, n, c FROM any_charset")) {
                r.next();
                r.updateString(2, c[1]);
                r.updateNString(3, "뷁😀");
                r.updateString("C", c[1] + c[1]);
                r.updateRow();
            }
            assertEquals(c[0], hex(c[1], c[0]), one("SELECT RAWTOHEX(UTL_RAW.CAST_TO_RAW(v)) FROM any_charset"));
            assertEquals(c[0], "뷁😀", one("SELECT n FROM any_charset"));
            assertEquals(c[0], c[1] + c[1], one("SELECT c FROM any_charset"));
        }
    }

    @Test
    public void 프로시저_OUT_값을_읽는다() throws Exception {
        for (String[] c : CASES) {
            open(c[0]);
            try (CallableStatement p = conn.prepareCall("BEGIN ? := ?; ? := ?; END;")) {
                p.registerOutParameter(1, Types.VARCHAR);
                p.setString(2, c[1]);
                p.registerOutParameter(3, Types.NVARCHAR);
                p.setNString(4, "뷁😀");
                p.execute();
                assertEquals(c[0], c[1], p.getString(1));
                assertEquals(c[0], c[1], p.getObject(1));
                assertEquals(c[0], "뷁😀", p.getString(3));
            }
        }
    }

    @Test
    public void 주석과_긴_리터럴() throws Exception {
        StringBuilder sb = new StringBuilder();
        while (sb.length() < 1200) {
            sb.append("가뷁");
        }
        for (String cs : new String[] {"MS949", "UTF-8"}) {
            open(cs);
            try (Statement s = conn.createStatement()) {
                s.execute("COMMENT ON COLUMN any_charset.v IS '고객''s 뷁'");
                s.executeUpdate("DELETE FROM any_charset");
                s.executeUpdate("INSERT INTO any_charset(id, v) VALUES (1, '" + sb + "')");
            }
            assertEquals("고객's 뷁", one(
                    "SELECT comments FROM user_col_comments WHERE table_name='ANY_CHARSET' AND column_name='V'"));
            assertEquals(sb.toString(), one("SELECT v FROM any_charset"));
        }
    }

    @Test
    public void 저장할_수_없는_글자는_저장하지_않는다() throws Exception {
        try {
            update("INSERT INTO any_charset(id, v) VALUES (1, ?)", "한😀");
            fail();
        } catch (SQLException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("U+1F600"));
        }
        assertEquals("0", one("SELECT COUNT(*) FROM any_charset"));
    }
}
