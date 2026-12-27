package io.github.damaurer.wuehlmaus.texte;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Überspringt Tests, wenn die Programme zur Texterkennung fehlen. Beim Pull Request müssen sie laufen,
 * dort scheitern sie stattdessen.
 */
public class MitProgrammen implements ExecutionCondition {

    private static final boolean VORHANDEN = Tesseract.vorhanden()
            && Stream.of("heif-convert", "opj_decompress")
                    .allMatch(programm -> Files.isExecutable(Path.of("/usr/bin", programm)));

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext test) {
        return VORHANDEN || System.getenv("CI") != null
                ? ConditionEvaluationResult.enabled("")
                : ConditionEvaluationResult.disabled("Es fehlen Programme, siehe docs/entwicklung.md");
    }
}
