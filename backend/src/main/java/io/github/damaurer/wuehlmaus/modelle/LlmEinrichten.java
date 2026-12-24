package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.einrichtung.Einrichtungsschritt;
import org.springframework.stereotype.Component;

/** Ob das LLM gerade antwortet, zählt nicht: Sein PC darf auch aus sein. Dafür gibt es {@link Llm#hinweis()}. */
@Component
class LlmEinrichten implements Einrichtungsschritt {

    private final Speicher speicher;

    LlmEinrichten(Speicher speicher) {
        this.speicher = speicher;
    }

    @Override
    public Art art() {
        return Art.LLM;
    }

    @Override
    public boolean erledigt() {
        return speicher.lies().isPresent();
    }
}
