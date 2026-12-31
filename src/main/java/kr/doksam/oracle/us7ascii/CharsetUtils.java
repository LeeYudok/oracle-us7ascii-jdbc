package kr.doksam.oracle.us7ascii;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

/**
 * 기본 문자셋(MS949)으로 변환하는 정적 함수. 0.0.3 이하와의 호환용이다.
 *
 * <p>드라이버 내부는 접속마다 정한 {@link CharsetCodec}을 쓴다. 다른 문자셋이 필요하면 그쪽을 쓴다.</p>
 */
public class CharsetUtils {

    private static final Charset DEFAULT = Charset.forName(CharsetCodec.DEFAULT_CHARSET);

    /** DB → 앱 */
    public static String toApp(String dbStr) {
        return CharsetCodec.getDefault().toApp(dbStr);
    }

    /** 앱 → DB(ISO-8859-1 포장). 저장할 수 없는 글자는 {@code ?}가 된다. */
    public static String toDb(String appStr) {
        return appStr == null ? null : new String(appStr.getBytes(DEFAULT), StandardCharsets.ISO_8859_1);
    }

    /** SQL의 비ASCII 리터럴을 {@code UTL_RAW} 호출로 바꾼다. */
    public static String transformSql(String sql) {
        try {
            return sql == null ? null : CharsetCodec.getDefault().transformSql(sql);
        } catch (SQLException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }

    /** 비ASCII가 든 {@code COMMENT ON}을 PL/SQL 블록으로 바꾼다. */
    public static String transformCommentOn(String sql) {
        try {
            return CharsetCodec.getDefault().transformCommentOn(sql);
        } catch (SQLException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }
}
