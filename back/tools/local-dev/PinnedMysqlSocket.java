package local;

import com.mysql.cj.log.Log;
import com.mysql.cj.protocol.ServerSession;
import com.mysql.cj.protocol.SocketConnection;
import com.mysql.cj.protocol.StandardSocketFactory;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;
import java.io.Closeable;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.HexFormat;

/** Compare the configured leaf certificate before Connector/J sends credentials. */
public final class PinnedMysqlSocket extends StandardSocketFactory {
    @Override
    public <T extends Closeable> T performTlsHandshake(SocketConnection connection, ServerSession session, Log log)
            throws IOException {
        T transport = super.performTlsHandshake(connection, session, log);
        try {
            var tls = (SSLSocket) transport;
            var leaf = (X509Certificate)tls.getSession().getPeerCertificates()[0];
            leaf.checkValidity();
            var actual = MessageDigest.getInstance("SHA-256").digest(leaf.getEncoded());
            var expected = HexFormat.of().parseHex(System.getProperty("local.mysql.fingerprint", ""));
            if (!MessageDigest.isEqual(actual, expected)) throw new SSLHandshakeException("MySQL 证书指纹不一致，已中止认证");
            return transport;
        } catch (GeneralSecurityException | RuntimeException | IOException failure) {
            transport.close();
            throw new IOException("无法确认 MySQL 服务器证书", failure);
        }
    }
}
