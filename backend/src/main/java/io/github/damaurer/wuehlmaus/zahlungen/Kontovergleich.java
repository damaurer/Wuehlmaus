package io.github.damaurer.wuehlmaus.zahlungen;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import org.jspecify.annotations.Nullable;

/**
 * Ob das Konto zu dem passt, was der Absender bisher genannt hat.
 *
 * @param bisher Konto aus einem anderen Dokument, nur bei {@link Art#ABWEICHEND}
 * @param dokument dort steht es
 */
public record Kontovergleich(
        Art art, @Nullable String bisher, @Nullable Dokument dokument) {

    public enum Art {
        /** Stand schon in früheren Dokumenten oder ist dort bestätigt */
        BEKANNT,
        /** Zu diesem Absender gibt es sonst kein Dokument mit einem Konto */
        ERSTES,
        ABWEICHEND,
        /** Wer der Absender ist, steht nicht fest */
        OHNE_ABSENDER
    }
}
