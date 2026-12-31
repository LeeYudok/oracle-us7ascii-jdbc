package kr.doksam.oracle.us7ascii;

import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.net.URL;
import java.sql.*;
import java.util.Calendar;

/**
 * US7ASCII Oracle DB의 문자열을 접속별 문자셋으로 변환하는 PreparedStatement 래퍼.
 *
 * <p>파라미터 바인딩 시 Oracle JDBC의 캐릭터셋 변환을 우회하여 한글을 안전하게 전송한다.</p>
 *
 * <h3>핵심 우회 기법</h3>
 * <ul>
 *   <li>{@link #setString(int, String)} — {@code setAsciiStream()}을 사용하여 DB 문자셋 바이트를
 *       "ASCII 스트림"으로 위장해 전송. Oracle JDBC의 캐릭터셋 변환을 완전히 우회함.</li>
 *   <li>{@link #setObject(int, Object)} — 문자열이면 {@code setString()}과 같은 방식으로 전송.</li>
 *   <li>{@link #setNString(int, String)} — NVARCHAR2용이라 변환하지 않는다.</li>
 * </ul>
 *
 * @author 덕삼이
 * @see CharsetCodec#toDb(String)
 */
public class CharsetPreparedStatement extends CharsetStatement implements PreparedStatement {

    /** 실제 Oracle JDBC PreparedStatement */
    private final PreparedStatement delegatePs;

    /**
     * 래퍼 PreparedStatement를 생성한다.
     *
     * @param delegate 실제 Oracle JDBC PreparedStatement
     */
    public CharsetPreparedStatement(PreparedStatement delegate) {
        this(delegate, null, CharsetCodec.getDefault());
    }

    /**
     * 래퍼 PreparedStatement를 생성한다 (Connection 참조 포함).
     *
     * @param delegate 실제 Oracle JDBC PreparedStatement
     * @param wrappedConnection 래핑된 Connection
     */
    public CharsetPreparedStatement(PreparedStatement delegate, java.sql.Connection wrappedConnection) {
        this(delegate, wrappedConnection, CharsetCodec.getDefault());
    }

    /**
     * @param delegate 실제 Oracle JDBC PreparedStatement
     * @param wrappedConnection 래핑된 Connection
     * @param codec 문자셋 변환기
     */
    public CharsetPreparedStatement(PreparedStatement delegate, java.sql.Connection wrappedConnection,
            CharsetCodec codec) {
        super(delegate, wrappedConnection, codec);
        this.delegatePs = delegate;
    }

    @Override
    public ResultSet executeQuery() throws SQLException {
        return new CharsetResultSet(delegatePs.executeQuery(), this, codec);
    }

    @Override
    public int executeUpdate() throws SQLException {
        return delegatePs.executeUpdate();
    }

    @Override
    public void setNull(int parameterIndex, int sqlType) throws SQLException {
        delegatePs.setNull(parameterIndex, sqlType);
    }

    @Override
    public void setBoolean(int parameterIndex, boolean x) throws SQLException {
        delegatePs.setBoolean(parameterIndex, x);
    }

    @Override
    public void setByte(int parameterIndex, byte x) throws SQLException {
        delegatePs.setByte(parameterIndex, x);
    }

    @Override
    public void setShort(int parameterIndex, short x) throws SQLException {
        delegatePs.setShort(parameterIndex, x);
    }

    @Override
    public void setInt(int parameterIndex, int x) throws SQLException {
        delegatePs.setInt(parameterIndex, x);
    }

    @Override
    public void setLong(int parameterIndex, long x) throws SQLException {
        delegatePs.setLong(parameterIndex, x);
    }

    @Override
    public void setFloat(int parameterIndex, float x) throws SQLException {
        delegatePs.setFloat(parameterIndex, x);
    }

    @Override
    public void setDouble(int parameterIndex, double x) throws SQLException {
        delegatePs.setDouble(parameterIndex, x);
    }

    @Override
    public void setBigDecimal(int parameterIndex, BigDecimal x) throws SQLException {
        delegatePs.setBigDecimal(parameterIndex, x);
    }

    /**
     * 문자열 파라미터를 DB 문자셋 바이트로 변환하여 {@code setAsciiStream()}으로 전송한다.
     *
     * <p>Oracle JDBC의 {@code setString()}은 클라이언트 캐릭터셋(US7ASCII)에 맞춰
     * 변환을 시도하여 한글이 손상된다. 이를 우회하기 위해 DB 문자셋 바이트를
     * ASCII 스트림으로 위장하여 raw bytes 그대로 DB에 전달한다.</p>
     *
     * @param parameterIndex 파라미터 인덱스 (1부터 시작)
     * @param x 바인딩할 문자열 (한글 포함 가능). {@code null}이면 SQL NULL 설정
     * @throws SQLException 인코딩 변환 또는 파라미터 설정 실패 시
     */
    @Override
    public void setString(int parameterIndex, String x) throws SQLException {
        if (x == null) {
            delegatePs.setNull(parameterIndex, Types.VARCHAR);
        } else {
            byte[] bytes = codec.encode(x);
            delegatePs.setAsciiStream(parameterIndex, new java.io.ByteArrayInputStream(bytes), bytes.length);
        }
    }

    @Override
    public void setBytes(int parameterIndex, byte[] x) throws SQLException {
        delegatePs.setBytes(parameterIndex, x);
    }

    @Override
    public void setDate(int parameterIndex, Date x) throws SQLException {
        delegatePs.setDate(parameterIndex, x);
    }

    @Override
    public void setTime(int parameterIndex, Time x) throws SQLException {
        delegatePs.setTime(parameterIndex, x);
    }

    @Override
    public void setTimestamp(int parameterIndex, Timestamp x) throws SQLException {
        delegatePs.setTimestamp(parameterIndex, x);
    }

    @Override
    public void setAsciiStream(int parameterIndex, InputStream x, int length) throws SQLException {
        delegatePs.setAsciiStream(parameterIndex, x, length);
    }

    @Override
    public void setUnicodeStream(int parameterIndex, InputStream x, int length) throws SQLException {
        delegatePs.setUnicodeStream(parameterIndex, x, length);
    }

    @Override
    public void setBinaryStream(int parameterIndex, InputStream x, int length) throws SQLException {
        delegatePs.setBinaryStream(parameterIndex, x, length);
    }

    @Override
    public void clearParameters() throws SQLException {
        delegatePs.clearParameters();
    }

    @Override
    public void setObject(int parameterIndex, Object x, int targetSqlType) throws SQLException {
        if (x instanceof String && CharsetCodec.isNationalType(targetSqlType)) {
            delegatePs.setNString(parameterIndex, (String) x);
        } else if (x instanceof String && isCharacterType(targetSqlType)) {
            setString(parameterIndex, (String) x);
        } else if (x instanceof CharsetClob) {
            setClob(parameterIndex, (Clob) x);
        } else {
            delegatePs.setObject(parameterIndex, x, targetSqlType);
        }
    }

    @Override
    public void setObject(int parameterIndex, Object x) throws SQLException {
        if (x instanceof String) {
            setString(parameterIndex, (String) x);
        } else if (x instanceof CharsetClob) {
            setClob(parameterIndex, (Clob) x);
        } else {
            delegatePs.setObject(parameterIndex, x);
        }
    }

    @Override
    public boolean execute() throws SQLException {
        return delegatePs.execute();
    }

    @Override
    public void addBatch() throws SQLException {
        delegatePs.addBatch();
    }

    @Override
    public void setCharacterStream(int parameterIndex, Reader reader, int length) throws SQLException {
        if (reader == null) {
            delegatePs.setNull(parameterIndex, Types.CLOB);
        } else {
            setString(parameterIndex, CharsetCodec.readAll(reader, length));
        }
    }

    @Override
    public void setRef(int parameterIndex, Ref x) throws SQLException {
        delegatePs.setRef(parameterIndex, x);
    }

    @Override
    public void setBlob(int parameterIndex, Blob x) throws SQLException {
        delegatePs.setBlob(parameterIndex, x);
    }

    @Override
    public void setClob(int parameterIndex, Clob x) throws SQLException {
        if (x == null) {
            delegatePs.setNull(parameterIndex, Types.CLOB);
        } else {
            setString(parameterIndex, CharsetCodec.readAll(x.getCharacterStream(), -1));
        }
    }

    @Override
    public void setArray(int parameterIndex, Array x) throws SQLException {
        delegatePs.setArray(parameterIndex, x);
    }

    @Override
    public ResultSetMetaData getMetaData() throws SQLException {
        return delegatePs.getMetaData();
    }

    @Override
    public void setDate(int parameterIndex, Date x, Calendar cal) throws SQLException {
        delegatePs.setDate(parameterIndex, x, cal);
    }

    @Override
    public void setTime(int parameterIndex, Time x, Calendar cal) throws SQLException {
        delegatePs.setTime(parameterIndex, x, cal);
    }

    @Override
    public void setTimestamp(int parameterIndex, Timestamp x, Calendar cal) throws SQLException {
        delegatePs.setTimestamp(parameterIndex, x, cal);
    }

    @Override
    public void setNull(int parameterIndex, int sqlType, String typeName) throws SQLException {
        delegatePs.setNull(parameterIndex, sqlType, typeName);
    }

    @Override
    public void setURL(int parameterIndex, URL x) throws SQLException {
        delegatePs.setURL(parameterIndex, x);
    }

    @Override
    public void setRowId(int parameterIndex, RowId x) throws SQLException {
        delegatePs.setRowId(parameterIndex, x);
    }

    @Override
    public void setNString(int parameterIndex, String value) throws SQLException {
        if (value == null) {
            delegatePs.setNull(parameterIndex, Types.NVARCHAR);
        } else {
            delegatePs.setNString(parameterIndex, value);
        }
    }

    @Override
    public void setNCharacterStream(int parameterIndex, Reader value, long length) throws SQLException {
        delegatePs.setNCharacterStream(parameterIndex, value, length);
    }

    @Override
    public void setNClob(int parameterIndex, NClob value) throws SQLException {
        delegatePs.setNClob(parameterIndex, value);
    }

    @Override
    public void setClob(int parameterIndex, Reader reader, long length) throws SQLException {
        if (reader == null) {
            delegatePs.setNull(parameterIndex, Types.CLOB);
        } else {
            setString(parameterIndex, CharsetCodec.readAll(reader, length));
        }
    }

    @Override
    public void setBlob(int parameterIndex, InputStream inputStream, long length) throws SQLException {
        delegatePs.setBlob(parameterIndex, inputStream, length);
    }

    @Override
    public void setNClob(int parameterIndex, Reader reader, long length) throws SQLException {
        delegatePs.setNClob(parameterIndex, reader, length);
    }

    @Override
    public void setSQLXML(int parameterIndex, SQLXML xmlObject) throws SQLException {
        delegatePs.setSQLXML(parameterIndex, xmlObject);
    }

    @Override
    public void setObject(int parameterIndex, Object x, int targetSqlType, int scaleOrLength) throws SQLException {
        if (x instanceof String && CharsetCodec.isNationalType(targetSqlType)) {
            delegatePs.setNString(parameterIndex, (String) x);
        } else if (x instanceof String && isCharacterType(targetSqlType)) {
            setString(parameterIndex, (String) x);
        } else if (x instanceof CharsetClob) {
            setClob(parameterIndex, (Clob) x);
        } else {
            delegatePs.setObject(parameterIndex, x, targetSqlType, scaleOrLength);
        }
    }

    @Override
    public void setAsciiStream(int parameterIndex, InputStream x, long length) throws SQLException {
        delegatePs.setAsciiStream(parameterIndex, x, length);
    }

    @Override
    public void setBinaryStream(int parameterIndex, InputStream x, long length) throws SQLException {
        delegatePs.setBinaryStream(parameterIndex, x, length);
    }

    @Override
    public void setCharacterStream(int parameterIndex, Reader reader, long length) throws SQLException {
        if (reader == null) {
            delegatePs.setNull(parameterIndex, Types.CLOB);
        } else {
            setString(parameterIndex, CharsetCodec.readAll(reader, length));
        }
    }

    @Override
    public void setAsciiStream(int parameterIndex, InputStream x) throws SQLException {
        delegatePs.setAsciiStream(parameterIndex, x);
    }

    @Override
    public void setBinaryStream(int parameterIndex, InputStream x) throws SQLException {
        delegatePs.setBinaryStream(parameterIndex, x);
    }

    @Override
    public void setCharacterStream(int parameterIndex, Reader reader) throws SQLException {
        if (reader == null) {
            delegatePs.setNull(parameterIndex, Types.CLOB);
        } else {
            setString(parameterIndex, CharsetCodec.readAll(reader, -1));
        }
    }

    @Override
    public void setNCharacterStream(int parameterIndex, Reader value) throws SQLException {
        delegatePs.setNCharacterStream(parameterIndex, value);
    }

    @Override
    public void setClob(int parameterIndex, Reader reader) throws SQLException {
        if (reader == null) {
            delegatePs.setNull(parameterIndex, Types.CLOB);
        } else {
            setString(parameterIndex, CharsetCodec.readAll(reader, -1));
        }
    }

    @Override
    public void setBlob(int parameterIndex, InputStream inputStream) throws SQLException {
        delegatePs.setBlob(parameterIndex, inputStream);
    }

    @Override
    public void setNClob(int parameterIndex, Reader reader) throws SQLException {
        delegatePs.setNClob(parameterIndex, reader);
    }

    @Override
    public ParameterMetaData getParameterMetaData() throws SQLException {
        return delegatePs.getParameterMetaData();
    }

    /** 문자열로 저장하는 형식인가. 숫자·날짜로 바꾸는 요청은 Oracle에 맡긴다. */
    static boolean isCharacterType(int sqlType) {
        return sqlType == Types.VARCHAR || sqlType == Types.CHAR || sqlType == Types.LONGVARCHAR
                || sqlType == Types.CLOB;
    }
}
