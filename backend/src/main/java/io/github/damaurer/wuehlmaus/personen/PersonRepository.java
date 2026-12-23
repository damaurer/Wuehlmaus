package io.github.damaurer.wuehlmaus.personen;

import java.util.UUID;
import org.springframework.data.repository.ListCrudRepository;

/** Nur mit {@code Zugriff.alsDienst}: Die Personenrolle darf den Passwort-Hash nicht lesen. */
public interface PersonRepository extends ListCrudRepository<Person, UUID> {}
