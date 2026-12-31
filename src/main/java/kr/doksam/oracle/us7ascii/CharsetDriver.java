package kr.doksam.oracle.us7ascii;

import java.sql.*;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * US7ASCII Oracle DB의 문자열을 지정한 문자셋으로 변환하는 JDBC 드라이버 래퍼.
 *
 * <p>{@code jdbc:oracle:us7ascii:} 접두어가 붙은 URL을 가로채서,
 * 실제 Oracle JDBC 드라이버로 연결한 뒤 {@link CharsetConnection}으로 래핑하여 반환한다.</p>
 *
 * <h3>사용법</h3>
 * <pre>
 * Class.forName("kr.doksam.oracle.us7ascii.CharsetDriver");
 * Connection conn = DriverManager.getConnection("jdbc:oracle:us7ascii:thin:@host:1521:SID", user, pass);
 * </pre>
 *
 * <h3>문자셋 지정</h3>
 * <p>DB에 저장된 문자셋을 정한다. 앞의 것이 우선하고, 모두 없으면 MS949다.</p>
 * <ol>
 *   <li>URL: {@code jdbc:oracle:us7ascii:charset=UTF-8:thin:@host:1521:SID}</li>
 *   <li>접속 속성: {@code us7ascii.charset=UTF-8}</li>
 *   <li>시스템 속성: {@code -Dus7ascii.charset=UTF-8}</li>
 * </ol>
 * <p>저장할 수 없는 글자는 오류를 낸다. {@code unmappable=replace}를 같은 방법으로 주면 {@code ?}로 저장한다.</p>
 *
 * @author 덕삼이
 * @see CharsetConnection
 */
public class CharsetDriver implements Driver {

    /** 이 드라이버가 처리하는 JDBC URL 접두어 */
    private static final String URL_PREFIX = "jdbc:oracle:us7ascii:";

    /** 실제 Oracle JDBC 드라이버에 전달할 URL 접두어 (us7ascii: 제거 후) */
    private static final String REAL_URL_PREFIX = "jdbc:oracle:";

    /** URL에 적는 옵션. {@code charset=UTF-8:} 형식이다. */
    private static final java.util.regex.Pattern OPTION = java.util.regex.Pattern.compile(
            "(charset|unmappable)=([^:@/]+):", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** 클래스 로딩 시 DriverManager에 자동 등록 */
    static {
        try {
            java.sql.DriverManager.registerDriver(new CharsetDriver());
        } catch (SQLException e) {
            throw new RuntimeException("Can't register driver!");
        }
    }

    /**
     * 지정된 URL로 Oracle DB에 연결하고, {@link CharsetConnection}으로 래핑하여 반환한다.
     *
     * <p>URL이 {@code jdbc:oracle:us7ascii:}로 시작하지 않으면 {@code null}을 반환하여
     * DriverManager가 다른 드라이버를 시도하도록 한다.</p>
     *
     * @param url  JDBC URL ({@code jdbc:oracle:us7ascii:thin:@host:port:SID})
     * @param info 연결 속성 (user, password 등)
     * @return 래핑된 Connection, 또는 URL이 맞지 않으면 {@code null}
     * @throws SQLException 연결 실패 시
     */
    @Override
    public Connection connect(String url, Properties info) throws SQLException {
        if (!acceptsURL(url)) {
            return null;
        }
        Target target = Target.parse(url, info);
        Connection real = oracleDriver(target.url).connect(target.url, target.info);
        if (real == null) {
            throw new SQLException("Oracle JDBC 드라이버가 받지 않는 URL: " + REAL_URL_PREFIX + "...");
        }
        return new CharsetConnection(real, target.codec);
    }

    /**
     * 실제 Oracle 드라이버를 찾는다. Tomcat은 WEB-INF/lib의 드라이버를 자동 등록하지 않으므로
     * 등록된 것이 없으면 클래스를 직접 불러온다.
     */
    private static Driver oracleDriver(String realUrl) throws SQLException {
        try {
            return DriverManager.getDriver(realUrl);
        } catch (SQLException notRegistered) {
            ClassLoader[] loaders = {CharsetDriver.class.getClassLoader(), Thread.currentThread().getContextClassLoader()};
            for (ClassLoader loader : loaders) {
                try {
                    return (Driver) Class.forName("oracle.jdbc.OracleDriver", true, loader).newInstance();
                } catch (ReflectiveOperationException tryNext) {
                    // 다음 클래스로더에서 찾는다
                }
            }
            throw new SQLException("Oracle JDBC 드라이버(ojdbc)를 찾을 수 없다. 이 JAR와 같은 폴더에 넣는다.", notRegistered);
        }
    }

    @Override
    public boolean acceptsURL(String url) throws SQLException {
        return url != null && url.startsWith(URL_PREFIX);
    }

    @Override
    public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) throws SQLException {
        Target target = Target.parse(url, info);
        DriverPropertyInfo[] real = oracleDriver(target.url).getPropertyInfo(target.url, target.info);
        DriverPropertyInfo[] all = java.util.Arrays.copyOf(real, real.length + 2);
        all[real.length] = new DriverPropertyInfo(CharsetCodec.PROP_CHARSET, target.codec.getCharset().name());
        all[real.length].description = "DB에 저장된 문자셋 (기본 MS949)";
        all[real.length + 1] = new DriverPropertyInfo(CharsetCodec.PROP_UNMAPPABLE, target.unmappable);
        all[real.length + 1].description = "저장할 수 없는 글자 처리";
        all[real.length + 1].choices = new String[] {"error", "replace"};
        return all;
    }

    @Override
    public int getMajorVersion() {
        return 1;
    }

    @Override
    public int getMinorVersion() {
        return 0;
    }

    @Override
    public boolean jdbcCompliant() {
        return false;
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        return Logger.getLogger("CharsetDriver");
    }

    /** URL과 속성에서 이 드라이버의 옵션을 떼어 낸 결과. 비밀번호가 든 속성은 복사만 하고 원본을 바꾸지 않는다. */
    static final class Target {
        final String url;
        final Properties info;
        final CharsetCodec codec;
        final String unmappable;

        private Target(String url, Properties info, CharsetCodec codec, String unmappable) {
            this.url = url;
            this.info = info;
            this.codec = codec;
            this.unmappable = unmappable;
        }

        static Target parse(String url, Properties source) throws SQLException {
            Properties info = new Properties();
            if (source != null) {
                for (String name : source.stringPropertyNames()) {
                    info.setProperty(name, source.getProperty(name));
                }
                info.putAll(source);
            }
            String charset = take(info, CharsetCodec.PROP_CHARSET);
            String unmappable = take(info, CharsetCodec.PROP_UNMAPPABLE);

            String rest = url.substring(URL_PREFIX.length());
            java.util.regex.Matcher m = OPTION.matcher(rest);
            while (m.lookingAt()) {
                if ("charset".equalsIgnoreCase(m.group(1))) {
                    charset = m.group(2);
                } else {
                    unmappable = m.group(2);
                }
                rest = rest.substring(m.end());
                m = OPTION.matcher(rest);
            }
            CharsetCodec codec = CharsetCodec.of(charset, unmappable);
            return new Target(REAL_URL_PREFIX + rest, info, codec, unmappable == null ? "error" : unmappable);
        }

        private static String take(Properties info, String name) {
            Object value = info.remove(name);
            return value == null ? System.getProperty(name) : value.toString();
        }
    }
}
