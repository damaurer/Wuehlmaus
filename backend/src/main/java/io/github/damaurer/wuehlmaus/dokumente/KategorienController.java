package io.github.damaurer.wuehlmaus.dokumente;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class KategorienController {

    private final Dokumente dokumente;

    KategorienController(Dokumente dokumente) {
        this.dokumente = dokumente;
    }

    @GetMapping("/kategorien")
    List<String> kategorien() {
        return dokumente.kategorien();
    }
}
