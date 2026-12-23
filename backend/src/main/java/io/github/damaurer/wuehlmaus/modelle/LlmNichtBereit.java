package io.github.damaurer.wuehlmaus.modelle;

/** Es ist kein LLM eingestellt, oder es antwortet gerade nicht. Der Text ist für die Oberfläche. */
public class LlmNichtBereit extends Exception {

    LlmNichtBereit(String text) {
        super(text);
    }
}
