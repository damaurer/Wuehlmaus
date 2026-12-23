package io.github.damaurer.wuehlmaus.betrieb;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;
import java.util.Arrays;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.logging.logback.WhitespaceThrowableProxyConverter;

/**
 * Schreibt Ausnahmen mit Art und Fundstelle ins Protokoll, aber ohne ihre Meldung.
 *
 * <p>In Meldungen stecken oft Werte, etwa die abgelehnte Tabellenzeile oder ein Stück der Anfrage.
 * Scheitert der Start, bleibt die Meldung stehen: Da sind noch keine Dokumente im Spiel, und ohne
 * sie ließe sich eine falsche Einstellung kaum finden. Eingetragen in {@code logback-spring.xml}.
 */
public class FehlerOhneMeldung extends WhitespaceThrowableProxyConverter {

    private static final String START = SpringApplication.class.getName();

    @Override
    public String convert(ILoggingEvent ereignis) {
        IThrowableProxy fehler = ereignis.getThrowableProxy();
        if (fehler == null) {
            return "";
        }
        return throwableProxyToString(START.equals(ereignis.getLoggerName()) ? fehler : ohneMeldung(fehler));
    }

    private static IThrowableProxy ohneMeldung(IThrowableProxy fehler) {
        return fehler == null ? null : new OhneMeldung(fehler);
    }

    private record OhneMeldung(IThrowableProxy fehler) implements IThrowableProxy {

        @Override
        public String getMessage() {
            return "(Meldung ausgelassen)";
        }

        @Override
        public String getClassName() {
            return fehler.getClassName();
        }

        @Override
        public StackTraceElementProxy[] getStackTraceElementProxyArray() {
            return fehler.getStackTraceElementProxyArray();
        }

        @Override
        public int getCommonFrames() {
            return fehler.getCommonFrames();
        }

        @Override
        public IThrowableProxy getCause() {
            return ohneMeldung(fehler.getCause());
        }

        @Override
        public IThrowableProxy[] getSuppressed() {
            return Arrays.stream(fehler.getSuppressed())
                    .map(FehlerOhneMeldung::ohneMeldung)
                    .toArray(IThrowableProxy[]::new);
        }

        @Override
        public boolean isCyclic() {
            return fehler.isCyclic();
        }
    }
}
