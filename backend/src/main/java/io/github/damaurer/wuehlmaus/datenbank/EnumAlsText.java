package io.github.damaurer.wuehlmaus.datenbank;

import java.util.Locale;
import org.springframework.core.convert.converter.Converter;
import org.springframework.data.convert.WritingConverter;

/** Schreibt {@code VERWALTER} als {@code verwalter}, so stehen feste Werte in den Tabellen. */
@WritingConverter
class EnumAlsText implements Converter<Enum<?>, String> {

    @Override
    public String convert(Enum<?> wert) {
        return wert.name().toLowerCase(Locale.ROOT);
    }
}
