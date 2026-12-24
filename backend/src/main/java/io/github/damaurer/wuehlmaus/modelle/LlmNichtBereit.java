package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.api.Text;

/** Es ist kein LLM eingestellt, oder es antwortet gerade nicht. Der Text ist für die Oberfläche. */
public class LlmNichtBereit extends Exception {

    private final Text text;

    LlmNichtBereit(Text text) {
        super(text.schluessel());
        this.text = text;
    }

    public Text text() {
        return text;
    }
}
