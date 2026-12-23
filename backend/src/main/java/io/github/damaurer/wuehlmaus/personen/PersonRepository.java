package io.github.damaurer.wuehlmaus.personen;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.repository.ListCrudRepository;

/** Nur mit {@code Zugriff.alsDienst}: Die Personenrolle darf den Passwort-Hash nicht lesen. */
public interface PersonRepository extends ListCrudRepository<Person, UUID> {

    @Query("select * from person where lower(anmeldename) = lower(:anmeldename)")
    Optional<Person> findeZumAnmelden(String anmeldename);
}
