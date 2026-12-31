package kr.doksam.oracle.us7ascii;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.sql.Clob;
import java.sql.NClob;
import java.sql.SQLException;

/**
 * US7ASCII Oracle DB의 CLOB을 접속별 문자셋으로 변환하는 래퍼.
 *
 * <p>DB는 1바이트를 1글자로 세지만 이 클래스의 위치와 길이는 모두 Java 글자 기준이다.
 * 그래서 나눠 읽어도 여러 바이트 글자가 중간에서 잘리지 않는다.
 * 대신 처음 읽을 때 전체 내용을 메모리에 올린다.</p>
 *
 * @author 덕삼이
 * @see CharsetCodec
 */
public class CharsetClob implements NClob {

    /** 실제 Oracle JDBC Clob */
    private final Clob delegate;

    /** 문자셋 변환기 */
    private final CharsetCodec codec;

    /** 변환한 전체 내용. 쓰기 뒤에는 비운다. */
    private String text;

    /**
     * 래퍼 Clob을 생성한다.
     *
     * @param delegate 실제 Oracle JDBC Clob
     */
    public CharsetClob(Clob delegate) {
        this(delegate, CharsetCodec.getDefault());
    }

    /**
     * @param delegate 실제 Oracle JDBC Clob
     * @param codec 문자셋 변환기
     */
    public CharsetClob(Clob delegate, CharsetCodec codec) {
        this.delegate = delegate;
        this.codec = codec;
    }

    private String text() throws SQLException {
        if (text == null) {
            long length = delegate.length();
            if (length > Integer.MAX_VALUE) {
                throw new SQLException("2GB를 넘는 CLOB은 변환할 수 없다: " + length);
            }
            String raw = length == 0 ? "" : delegate.getSubString(1, (int) length);
            text = raw == null ? "" : CharsetCodec.isLost(raw) ? codec.decode(readBytes()) : codec.toApp(raw);
        }
        return text;
    }

    private byte[] readBytes() throws SQLException {
        try (InputStream in = delegate.getAsciiStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) >= 0; ) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new SQLException("CLOB 읽기 실패", e);
        }
    }

    @Override
    public long length() throws SQLException {
        return text().length();
    }

    @Override
    public String getSubString(long pos, int length) throws SQLException {
        return slice(pos, length);
    }

    private String slice(long pos, long length) throws SQLException {
        if (pos < 1 || length < 0) {
            throw new SQLException("CLOB 위치 또는 길이가 잘못됐다: " + pos + ", " + length);
        }
        String all = text();
        int from = (int) Math.min(pos - 1, all.length());
        return all.substring(from, (int) Math.min(from + length, all.length()));
    }

    @Override
    public Reader getCharacterStream() throws SQLException {
        return new StringReader(text());
    }

    @Override
    public Reader getCharacterStream(long pos, long length) throws SQLException {
        return new StringReader(slice(pos, length));
    }

    /** DB에 저장된 바이트를 그대로 돌려준다. */
    @Override
    public InputStream getAsciiStream() throws SQLException {
        long length = delegate.length();
        String raw = length == 0 ? "" : delegate.getSubString(1, (int) length);
        if (CharsetCodec.isLost(raw)) {
            return new ByteArrayInputStream(readBytes());
        }
        return new ByteArrayInputStream(raw == null ? new byte[0] : CharsetCodec.rawBytes(raw));
    }

    @Override
    public long position(String searchstr, long start) throws SQLException {
        if (start < 1) {
            throw new SQLException("CLOB 위치가 잘못됐다: " + start);
        }
        int at = text().indexOf(searchstr, (int) Math.min(start - 1, Integer.MAX_VALUE));
        return at < 0 ? -1 : at + 1L;
    }

    @Override
    public long position(Clob searchstr, long start) throws SQLException {
        return position(CharsetCodec.readAll(searchstr.getCharacterStream(), -1), start);
    }

    /** {@code pos}부터 덮어쓴다. 글자마다 바이트 수가 달라 뒤쪽 내용까지 다시 쓴다. */
    @Override
    public int setString(long pos, String str) throws SQLException {
        String all = text();
        if (pos < 1 || pos > all.length() + 1L) {
            throw new SQLException("CLOB 위치가 잘못됐다: " + pos);
        }
        int from = (int) pos - 1;
        int rest = (int) Math.min((long) from + str.length(), all.length());
        byte[] tail = codec.encode(str + all.substring(rest));
        long rawPos = (from == all.length() ? delegate.length() : codec.encode(all.substring(0, from)).length) + 1L;
        text = null;
        writeRaw(rawPos, tail);
        if (delegate.length() > rawPos - 1 + tail.length) {
            delegate.truncate(rawPos - 1 + tail.length);
        }
        return str.length();
    }

    @Override
    public int setString(long pos, String str, int offset, int len) throws SQLException {
        return setString(pos, str.substring(offset, offset + len));
    }

    private void writeRaw(long rawPos, byte[] bytes) throws SQLException {
        if (bytes.length == 0) {
            return;
        }
        try {
            OutputStream out = delegate.setAsciiStream(rawPos);
            out.write(bytes);
            out.close();
        } catch (IOException e) {
            throw new SQLException("CLOB 쓰기 실패", e);
        }
    }

    /** DB 문자셋 바이트를 받아 닫을 때 저장한다. */
    @Override
    public OutputStream setAsciiStream(final long pos) throws SQLException {
        return new ByteArrayOutputStream() {
            private boolean closed;

            @Override
            public void close() throws IOException {
                if (!closed) {
                    closed = true;
                    store(pos, new String(toByteArray(), codec.getCharset()));
                }
            }
        };
    }

    /** 글자를 받아 닫을 때 저장한다. */
    @Override
    public Writer setCharacterStream(final long pos) throws SQLException {
        return new StringWriter() {
            private boolean closed;

            @Override
            public void close() throws IOException {
                if (!closed) {
                    closed = true;
                    store(pos, toString());
                }
            }
        };
    }

    private void store(long pos, String value) throws IOException {
        try {
            setString(pos, value);
        } catch (SQLException e) {
            throw new IOException(e);
        }
    }

    @Override
    public void truncate(long len) throws SQLException {
        long rawLength = codec.encode(slice(1, len)).length;
        text = null;
        delegate.truncate(rawLength);
    }

    @Override
    public void free() throws SQLException {
        text = null;
        delegate.free();
    }
}
