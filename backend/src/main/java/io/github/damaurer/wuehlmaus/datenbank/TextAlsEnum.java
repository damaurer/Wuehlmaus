package io.github.damaurer.wuehlmaus.datenbank;

import java.util.Locale;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.convert.converter.ConverterFactory;
import org.springframework.data.convert.ReadingConverter;

/** Gegenstück zu {@link EnumAlsText}. */
@ReadingConverter
@SuppressWarnings({"rawtypes", "unchecked"})
class TextAlsEnum implements ConverterFactory<String, Enum> {

    @Override
    public <T extends Enum> Converter<String, T> getConverter(Class<T> art) {
        return text -> (T) Enum.valueOf(art, text.toUpperCase(Locale.ROOT));
    }
}
