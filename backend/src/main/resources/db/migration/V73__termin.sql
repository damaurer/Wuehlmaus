-- Auch Termine lassen sich als erledigt kennzeichnen, siehe docs/entwicklung.md, Abschnitt "Kalender"
alter table frist_erledigt
  drop constraint frist_erledigt_art_check,
  add constraint frist_erledigt_art_check
    check (art in ('kuendigung', 'zahlung', 'einspruch', 'termin', 'sonstige'));
