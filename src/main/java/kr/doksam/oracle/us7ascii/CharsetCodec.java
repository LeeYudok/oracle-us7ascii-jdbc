package kr.doksam.oracle.us7ascii;

import java.io.IOException;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * US7ASCII DB에 저장된 바이트와 Java 문자열 사이의 변환기.
 *
 * <p>Java 문자열은 유니코드이므로 DB에 들어 있는 바이트의 문자셋만 알면 된다.
 * 접속마다 하나씩 가지며 불변이라 여러 스레드에서 함께 써도 된다.</p>
 *
 * <p>ASCII와 호환되는 문자셋만 쓸 수 있다(MS949, EUC-KR, UTF-8, Shift_JIS, GBK, Big5 등).
 * UTF-16처럼 영문을 다른 바이트로 저장하는 문자셋은 거절한다.</p>
 */
public final class CharsetCodec {

    /** 문자셋을 정하지 않았을 때 쓰는 값. EUC-KR을 모두 포함하고 한글 11,172자를 다 저장한다. */
    public static final String DEFAULT_CHARSET = "MS949";

    /** 접속 속성·시스템 속성 이름: DB에 저장된 문자셋 */
    public static final String PROP_CHARSET = "us7ascii.charset";

    /** 접속 속성·시스템 속성 이름: 저장할 수 없는 글자 처리({@code error} 또는 {@code replace}) */
    public static final String PROP_UNMAPPABLE = "us7ascii.unmappable";

    /** HEXTORAW 리터럴은 4000자까지라 한 조각을 1000바이트로 나눈다. */
    private static final int HEX_CHUNK_BYTES = 1000;

    /** UNISTR 한 조각의 글자 수. 글자당 최대 5자라 4000자를 넘지 않는다. */
    private static final int UNISTR_CHUNK_CHARS = 600;

    private static final Pattern COMMENT_ON = Pattern.compile(
            "\\s*(COMMENT\\s+ON\\s+.+?\\s+IS\\s*)'(.*)'\\s*", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final CharsetCodec DEFAULT = new CharsetCodec(Charset.forName(DEFAULT_CHARSET), true);

    private final Charset charset;
    private final boolean strict;

    private CharsetCodec(Charset charset, boolean strict) {
        this.charset = charset;
        this.strict = strict;
    }

    /** 기본 변환기(MS949, 저장할 수 없는 글자는 오류). */
    public static CharsetCodec getDefault() {
        return DEFAULT;
    }

    /**
     * 변환기를 만든다.
     *
     * @param charsetName 문자셋 이름. 비어 있으면 {@link #DEFAULT_CHARSET}
     * @param unmappable  {@code error}(기본) 또는 {@code replace}
     * @throws SQLException 모르는 문자셋이거나, ASCII와 호환되지 않거나, 값이 틀린 경우
     */
    public static CharsetCodec of(String charsetName, String unmappable) throws SQLException {
        String name = isBlank(charsetName) ? DEFAULT_CHARSET : charsetName.trim();
        String mode = isBlank(unmappable) ? "error" : unmappable.trim();
        boolean strict = "error".equalsIgnoreCase(mode);
        if (!strict && !"replace".equalsIgnoreCase(mode)) {
            throw new SQLException(PROP_UNMAPPABLE + " 값은 error 또는 replace 여야 한다: " + mode);
        }
        Charset cs;
        try {
            cs = Charset.forName(name);
        } catch (IllegalArgumentException e) {
            throw new SQLException("이 JVM이 지원하지 않는 문자셋: " + name, e);
        }
        if (!isAsciiCompatible(cs)) {
            throw new SQLException("US7ASCII DB에 쓸 수 없는 문자셋(ASCII와 호환되지 않음): " + name);
        }
        return new CharsetCodec(cs, strict);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static boolean isAsciiCompatible(Charset cs) {
        if (!cs.canEncode()) {
            return false;
        }
        StringBuilder sb = new StringBuilder();
        for (char c = 0x20; c < 0x7F; c++) {
            sb.append(c);
        }
        String ascii = sb.append("\t\r\n").toString();
        byte[] bytes = ascii.getBytes(cs);
        if (bytes.length != ascii.length()) {
            return false;
        }
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] != (byte) ascii.charAt(i)) {
                return false;
            }
        }
        return ascii.equals(new String(bytes, cs));
    }

    public Charset getCharset() {
        return charset;
    }

    /**
     * DB → 앱. Oracle JDBC가 돌려준 문자열에서 원래 바이트를 꺼내 문자셋으로 해석한다.
     * 0x80 이상 바이트는 드라이버에 따라 U+FFxx 또는 U+00xx로 오며, 둘 다 하위 8비트가 원래 값이다.
     */
    public String toApp(String dbStr) {
        return dbStr == null ? null : new String(rawBytes(dbStr), charset);
    }

    /** 저장된 바이트를 문자셋으로 해석한다. */
    String decode(byte[] bytes) {
        return new String(bytes, charset);
    }

    /**
     * Oracle 드라이버가 바이트를 이미 잃었는가. ojdbc6은 스크롤 커서에서 0x80 이상을 모두 U+FFFD로 바꾼다.
     * US7ASCII DB의 정상 결과에는 이 글자가 나오지 않는다.
     */
    static boolean isLost(String dbStr) {
        return dbStr != null && dbStr.indexOf('\uFFFD') >= 0;
    }

    static byte[] rawBytes(String dbStr) {
        byte[] bytes = new byte[dbStr.length()];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) dbStr.charAt(i);
        }
        return bytes;
    }

    /**
     * 앱 → DB 바이트.
     *
     * @throws SQLException 문자셋에 없는 글자가 있을 때. 조용히 {@code ?}로 저장해 원본을 잃는 것을 막는다.
     */
    public byte[] encode(String appStr) throws SQLException {
        if (!strict) {
            return appStr.getBytes(charset);
        }
        int broken = appStr.indexOf('\uFFFD');
        if (broken >= 0) {
            throw new SQLException("이미 깨진 글자(U+FFFD)는 저장하지 않는다. 위치 " + broken
                    + ". 읽을 때 문자셋이 맞는지 확인한다: " + charset.name());
        }
        try {
            ByteBuffer buf = charset.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(appStr));
            byte[] bytes = new byte[buf.remaining()];
            buf.get(bytes);
            return bytes;
        } catch (CharacterCodingException e) {
            throw new SQLException(describeUnmappable(appStr), e);
        }
    }

    /** 글자 내용은 고객 정보일 수 있어 코드값과 위치만 알린다. */
    private String describeUnmappable(String s) {
        java.nio.charset.CharsetEncoder enc = charset.newEncoder();
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int next = i + Character.charCount(cp);
            if (!enc.canEncode(s.substring(i, next))) {
                return String.format("%s 문자셋으로 저장할 수 없는 글자: U+%04X (위치 %d)", charset.name(), cp, i);
            }
            i = next;
        }
        return charset.name() + " 문자셋으로 저장할 수 없는 글자가 있다";
    }

    /** 앱 → DB. 바이트를 ISO-8859-1 문자열로 포장한다. */
    public String toDb(String appStr) throws SQLException {
        return appStr == null ? null : new String(encode(appStr), java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    /** SQL의 비ASCII 리터럴을 US7ASCII 접속에서도 안전한 함수 호출로 바꾼다. */
    public String transform(String sql) throws SQLException {
        if (sql == null || isAscii(sql)) {
            return sql;
        }
        Matcher m = COMMENT_ON.matcher(sql);
        if (m.matches()) {
            return transformCommentOn(m);
        }
        return transformSql(sql);
    }

    String transformCommentOn(String sql) throws SQLException {
        Matcher m = COMMENT_ON.matcher(sql);
        return m.matches() && !isAscii(m.group(2)) ? transformCommentOn(m) : sql;
    }

    /** COMMENT ON은 함수 호출을 받지 않아 PL/SQL로 감싼다. 내용의 {@code ''}는 안쪽 SQL에서 그대로 쓰인다. */
    private String transformCommentOn(Matcher m) throws SQLException {
        return "BEGIN EXECUTE IMMEDIATE '" + m.group(1).replace("'", "''") + "''' || "
                + rawLiteral(m.group(2)) + " || ''''; END;";
    }

    String transformSql(String sql) throws SQLException {
        int len = sql.length();
        StringBuilder out = new StringBuilder(len + 64);
        int i = 0;
        while (i < len) {
            char c = sql.charAt(i);
            int end;
            if (c == '-' && sql.startsWith("--", i)) {
                end = sql.indexOf('\n', i);
                end = end < 0 ? len : end;
            } else if (c == '/' && sql.startsWith("/*", i)) {
                end = sql.indexOf("*/", i + 2);
                end = end < 0 ? len : end + 2;
            } else if (c == '"') {
                end = sql.indexOf('"', i + 1);
                end = end < 0 ? len : end + 1;
            } else {
                boolean start = i == 0 || !isIdentifierPart(sql.charAt(i - 1));
                boolean national = start && (c == 'n' || c == 'N');
                int p = national ? i + 1 : i;
                boolean alt = (national || start) && p < len && (sql.charAt(p) == 'q' || sql.charAt(p) == 'Q');
                int quote = alt ? p + 1 : p;
                if (quote >= len || sql.charAt(quote) != '\'') {
                    out.append(c);
                    i++;
                    continue;
                }
                int close = alt ? closeOfAltQuote(sql, quote) : closeOfQuote(sql, quote);
                if (close < 0) {
                    return sql; // 닫히지 않은 리터럴: 원본을 그대로 보내 Oracle이 오류를 내게 한다
                }
                end = close + 1;
                String value = alt ? sql.substring(quote + 2, close - 1)
                        : sql.substring(quote + 1, close).replace("''", "'");
                if (!isAscii(value)) {
                    out.append(national ? unistrLiteral(value) : rawLiteral(value));
                    i = end;
                    continue;
                }
            }
            out.append(sql, i, end);
            i = end;
        }
        return out.toString();
    }

    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }

    private static int closeOfQuote(String sql, int open) {
        for (int i = open + 1; i < sql.length(); i++) {
            if (sql.charAt(i) == '\'') {
                if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                    i++;
                } else {
                    return i;
                }
            }
        }
        return -1;
    }

    /** {@code q'[...]'} 형식의 닫는 따옴표 위치 */
    private static int closeOfAltQuote(String sql, int open) {
        if (open + 1 >= sql.length()) {
            return -1;
        }
        char d = sql.charAt(open + 1);
        int k = "[{(<".indexOf(d);
        char closer = k < 0 ? d : "]})>".charAt(k);
        int at = sql.indexOf(closer + "'", open + 2);
        return at < 0 ? -1 : at + 1;
    }

    /** 바이트를 16진수로 적어 문자셋 변환을 피한다. */
    private String rawLiteral(String value) throws SQLException {
        byte[] bytes = encode(value);
        StringBuilder sb = new StringBuilder(bytes.length * 2 + 64);
        boolean many = bytes.length > HEX_CHUNK_BYTES;
        if (many) {
            sb.append('(');
        }
        for (int from = 0; from < bytes.length; from += HEX_CHUNK_BYTES) {
            if (from > 0) {
                sb.append("||");
            }
            sb.append("UTL_RAW.CAST_TO_VARCHAR2(HEXTORAW('");
            for (int i = from; i < Math.min(from + HEX_CHUNK_BYTES, bytes.length); i++) {
                sb.append(Character.toUpperCase(Character.forDigit((bytes[i] >> 4) & 0xF, 16)));
                sb.append(Character.toUpperCase(Character.forDigit(bytes[i] & 0xF, 16)));
            }
            sb.append("'))");
        }
        return many ? sb.append(')').toString() : sb.toString();
    }

    /** {@code N'...'}은 유니코드 컬럼용이라 DB 문자셋과 무관하게 UNISTR로 적는다. */
    private static String unistrLiteral(String value) {
        StringBuilder sb = new StringBuilder("(UNISTR('");
        int count = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (count >= UNISTR_CHUNK_CHARS && !Character.isLowSurrogate(c)) {
                sb.append("')||UNISTR('");
                count = 0;
            }
            if (c == '\'') {
                sb.append("''");
            } else if (c > 126 || c < 32 || c == '\\') {
                sb.append(String.format("\\%04X", (int) c));
            } else {
                sb.append(c);
            }
            count++;
        }
        return sb.append("'))").toString();
    }

    private static boolean isAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 127) {
                return false;
            }
        }
        return true;
    }

    /** NCHAR, NVARCHAR2, NCLOB은 이미 유니코드라 변환하면 깨진다. */
    static boolean isNationalType(int sqlType) {
        return sqlType == Types.NCHAR || sqlType == Types.NVARCHAR
                || sqlType == Types.LONGNVARCHAR || sqlType == Types.NCLOB;
    }

    static boolean isNationalColumn(ResultSetMetaData meta, int column) throws SQLException {
        if (meta == null) {
            return false;
        }
        String type = meta.getColumnTypeName(column);
        return isNationalType(meta.getColumnType(column)) || "NCHAR".equalsIgnoreCase(type)
                || "NVARCHAR2".equalsIgnoreCase(type) || "NCLOB".equalsIgnoreCase(type);
    }

    /** Reader에서 최대 {@code max}자를 읽는다. 음수면 끝까지 읽는다. */
    static String readAll(Reader reader, long max) throws SQLException {
        try {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            while (max < 0 || sb.length() < max) {
                int want = max < 0 ? buf.length : (int) Math.min(buf.length, max - sb.length());
                int n = reader.read(buf, 0, want);
                if (n < 0) {
                    break;
                }
                sb.append(buf, 0, n);
            }
            return sb.toString();
        } catch (IOException e) {
            throw new SQLException("Reader 읽기 실패", e);
        }
    }
}
