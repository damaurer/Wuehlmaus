package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.fakten.Rechnungsvergleich.Widerspruch;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Ob die Daten einer E-Rechnung zu dem passen, was auf ihr zu sehen ist. */
@RestController
class RechnungsvergleichController {

    private final Rechnungsvergleich vergleich;

    RechnungsvergleichController(Rechnungsvergleich vergleich) {
        this.vergleich = vergleich;
    }

    /** Leer, wenn alles passt oder es keine E-Rechnung ist. */
    @GetMapping("/dokumente/{nummer}/widersprueche")
    List<Widerspruch> widersprueche(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return vergleich.widersprueche(ich.id(), nummer);
    }
}
