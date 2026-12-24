package io.github.damaurer.wuehlmaus.dokumente;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class KategorienController {

    private final Kategorien kategorien;

    KategorienController(Kategorien kategorien) {
        this.kategorien = kategorien;
    }

    @GetMapping("/kategorien")
    List<String> kategorien() {
        return kategorien.alle();
    }
}
