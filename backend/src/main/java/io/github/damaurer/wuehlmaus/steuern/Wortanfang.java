package io.github.damaurer.wuehlmaus.steuern;

import java.util.BitSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sucht einen Ausdruck nur dort, wo ein Wort beginnt, und nur, wenn schon dessen erste beiden Zeichen passen. Das geht
 * viel schneller als mit {@link Matcher#find()}: Der Überblick prüft damit jedes Mal alle Dokumente mehrerer Jahre.
 */
final class Wortanfang {

    /** Reicht für alles, womit deutsche Wörter beginnen. Bei anderen Zeichen entscheidet der Ausdruck. */
    private static final int ZEICHEN = 0x180;

    private final Pattern muster;
    private final BitSet anfaenge = new BitSet(ZEICHEN * ZEICHEN);

    /** @param ausdruck für Text in Kleinbuchstaben */
    Wortanfang(String ausdruck) {
        muster = Pattern.compile(ausdruck);
        for (char erstes = 0; erstes < ZEICHEN; erstes++) {
            if (beginnt(String.valueOf(erstes))) {
                for (char zweites = 0; zweites < ZEICHEN; zweites++) {
                    anfaenge.set(erstes * ZEICHEN + zweites, beginnt("" + erstes + zweites));
                }
            }
        }
    }

    private boolean beginnt(String anfang) {
        Matcher treffer = muster.matcher(anfang);
        return treffer.lookingAt() || treffer.hitEnd();
    }

    boolean stehtIn(String text) {
        Matcher treffer = muster.matcher(text);
        boolean imWort = false;
        for (int i = 0; i < text.length(); i++) {
            char zeichen = text.charAt(i);
            boolean buchstabe = Character.isLetter(zeichen);
            if (buchstabe && !imWort && kannBeginnen(text, i, zeichen)) {
                treffer.region(i, text.length());
                if (treffer.lookingAt()) {
                    return true;
                }
            }
            imWort = buchstabe;
        }
        return false;
    }

    private boolean kannBeginnen(String text, int stelle, char erstes) {
        char zweites = stelle + 1 < text.length() ? text.charAt(stelle + 1) : ' ';
        return erstes >= ZEICHEN || zweites >= ZEICHEN || anfaenge.get(erstes * ZEICHEN + zweites);
    }
}
