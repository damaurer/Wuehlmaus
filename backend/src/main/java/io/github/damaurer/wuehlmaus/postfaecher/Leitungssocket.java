package io.github.damaurer.wuehlmaus.postfaecher;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import javax.net.SocketFactory;

/**
 * Gibt der Bibliothek für IMAP eine Verbindung, die schon steht. Der Abholer kann selbst keine aufbauen und soll es auch
 * nicht, egal wohin sie will.
 */
final class Leitungssocket extends Socket {

    private final Socket leitung;

    private Leitungssocket(Socket leitung) {
        this.leitung = leitung;
    }

    /** Für genau eine Verbindung. */
    static SocketFactory fuer(Socket leitung) {
        return new SocketFactory() {

            private boolean vergeben;

            @Override
            public synchronized Socket createSocket() throws IOException {
                if (vergeben) {
                    throw new SocketException("Je Abruf gibt es nur eine Verbindung");
                }
                vergeben = true;
                return new Leitungssocket(leitung);
            }

            @Override
            public Socket createSocket(String rechner, int port) throws IOException {
                return createSocket();
            }

            @Override
            public Socket createSocket(String rechner, int port, InetAddress eigene, int eigenerPort)
                    throws IOException {
                return createSocket();
            }

            @Override
            public Socket createSocket(InetAddress rechner, int port) throws IOException {
                return createSocket();
            }

            @Override
            public Socket createSocket(InetAddress rechner, int port, InetAddress eigene, int eigenerPort)
                    throws IOException {
                return createSocket();
            }
        };
    }

    @Override
    public void connect(SocketAddress ziel) {}

    @Override
    public void connect(SocketAddress ziel, int geduld) {}

    @Override
    public boolean isConnected() {
        return true;
    }

    @Override
    public boolean isClosed() {
        return leitung.isClosed();
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return leitung.getInputStream();
    }

    @Override
    public OutputStream getOutputStream() throws IOException {
        return leitung.getOutputStream();
    }

    @Override
    public InetAddress getInetAddress() {
        return leitung.getInetAddress();
    }

    @Override
    public void setSoTimeout(int millis) throws SocketException {
        leitung.setSoTimeout(millis);
    }

    @Override
    public int getSoTimeout() throws SocketException {
        return leitung.getSoTimeout();
    }

    @Override
    public void setTcpNoDelay(boolean an) throws SocketException {
        leitung.setTcpNoDelay(an);
    }

    @Override
    public void shutdownInput() throws IOException {
        leitung.shutdownInput();
    }

    @Override
    public void shutdownOutput() throws IOException {
        leitung.shutdownOutput();
    }

    @Override
    public void close() throws IOException {
        leitung.close();
    }
}
