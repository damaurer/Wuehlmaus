package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.api.Text;
import org.jspecify.annotations.Nullable;

/**
 * @param wert fehlt, wenn dort nichts steht. Bei {@link Brieffeld#UNTERSCHRIFT} {@link #EINGESETZT}
 * @param herkunft fehlt nur zusammen mit {@code wert}
 * @param geaendert die Person hat es selbst geändert, auch wenn es jetzt leer ist
 * @param vorschlag was die App stattdessen einsetzen würde oder anbietet
 * @param vorschlagsherkunft fehlt nur zusammen mit {@code vorschlag}
 * @param hinweis warum sich ein zweiter Blick lohnt
 */
record Briefangabe(
        Brieffeld feld,
        Brieffeld.Form form,
        @Nullable String wert,
        @Nullable Briefherkunft herkunft,
        boolean geaendert,
        @Nullable String vorschlag,
        @Nullable Briefherkunft vorschlagsherkunft,
        @Nullable Text hinweis) {

    static final String EINGESETZT = "x";

    static Briefangabe von(Brieffeld feld, @Nullable String wert, Briefherkunft herkunft) {
        return von(feld, wert, herkunft, null);
    }

    static Briefangabe von(Brieffeld feld, @Nullable String wert, Briefherkunft herkunft, @Nullable Text hinweis) {
        return wert == null || wert.isBlank()
                ? leer(feld, hinweis)
                : new Briefangabe(feld, feld.form(), wert, herkunft, false, null, null, hinweis);
    }

    static Briefangabe leer(Brieffeld feld, @Nullable Text hinweis) {
        return new Briefangabe(feld, feld.form(), null, null, false, null, null, hinweis);
    }

    /** Steht nicht im Schreiben, lässt sich aber übernehmen. */
    static Briefangabe angeboten(Brieffeld feld, String wert, Briefherkunft herkunft, @Nullable Text hinweis) {
        return new Briefangabe(feld, feld.form(), null, null, false, wert, herkunft, hinweis);
    }

    /** @param eintrag was die Person selbst wollte, leer für nichts. {@code null}, wenn sie nichts geändert hat */
    Briefangabe mit(@Nullable String eintrag) {
        if (eintrag == null) {
            return this;
        }
        String moeglich = wert != null ? wert : vorschlag;
        Briefherkunft woher = wert != null ? herkunft : vorschlagsherkunft;
        if (eintrag.isEmpty()) {
            return new Briefangabe(feld, form, null, null, true, moeglich, woher, null);
        }
        return eintrag.equals(moeglich)
                ? new Briefangabe(feld, form, eintrag, woher, true, null, null, hinweis)
                : new Briefangabe(
                        feld, form, eintrag, Briefherkunft.von(Briefherkunft.Art.SELBST), true, moeglich, woher, null);
    }
}
