import { defineConfig } from 'vitepress'

const repo = 'https://github.com/damaurer/Wuehlmaus'

export default defineConfig({
  lang: 'de-DE',
  title: 'Wühlmaus',
  titleTemplate: ':title | Wühlmaus-Wiki',
  description: 'Wiki zu Wühlmaus: starten, benutzen und einstellen.',
  base: '/Wuehlmaus/',
  srcDir: 'seiten',
  cleanUrls: true,
  lastUpdated: true,
  head: [['link', { rel: 'icon', type: 'image/webp', href: '/Wuehlmaus/kopf.webp' }]],
  themeConfig: {
    logo: { src: '/kopf.webp', alt: '' },
    nav: [
      { text: 'Starten', link: '/start/installation', activeMatch: '^/start/' },
      { text: 'Benutzen', link: '/benutzung/assistent', activeMatch: '^/benutzung/' },
      { text: 'Einstellungen', link: '/einstellungen/', activeMatch: '^/einstellungen/' },
      { text: 'Stand', link: '/hintergrund/stand' },
    ],
    sidebar: [
      {
        text: 'Starten',
        items: [
          { text: 'Was ist Wühlmaus?', link: '/start/ueberblick' },
          { text: 'Voraussetzungen', link: '/start/voraussetzungen' },
          { text: 'Installation', link: '/start/installation' },
          { text: 'Erste Schritte', link: '/start/erste-schritte' },
          { text: 'Aktualisieren und sichern', link: '/start/aktualisieren-sichern' },
        ],
      },
      {
        text: 'Benutzen',
        items: [
          { text: 'Assistent', link: '/benutzung/assistent' },
          { text: 'Dokumente hinzufügen', link: '/benutzung/hinzufuegen' },
          { text: 'Eingang und Einordnung', link: '/benutzung/eingang' },
          { text: 'Papieroriginale', link: '/benutzung/papieroriginale' },
          { text: 'Passende Aktenschränke', link: '/benutzung/aktenschraenke' },
          { text: 'Formulare', link: '/benutzung/formulare' },
          { text: 'Kündigungen und Schreiben', link: '/benutzung/schreiben' },
          { text: 'E-Mails verschicken', link: '/benutzung/emails' },
          { text: 'Überblick im Alltag', link: '/benutzung/alltag' },
          { text: 'Notfallmappe', link: '/benutzung/notfallmappe' },
        ],
      },
      {
        text: 'Einstellungen',
        items: [
          { text: 'Alle Einstellungen', link: '/einstellungen/' },
          { text: 'Sprachmodell', link: '/einstellungen/sprachmodell' },
          { text: 'Zugriff im Heimnetz', link: '/einstellungen/heimnetz' },
          { text: 'Speicherort', link: '/einstellungen/speicherort' },
          { text: 'Quellen', link: '/einstellungen/quellen' },
          { text: 'Personen und Zugriff', link: '/einstellungen/personen' },
          { text: 'Anmeldedienst', link: '/einstellungen/anmeldedienst' },
          { text: 'LLM-PC einschalten', link: '/einstellungen/llm-pc' },
          { text: 'Websuche', link: '/einstellungen/websuche' },
        ],
      },
      {
        text: 'Hintergrund',
        items: [
          { text: 'Datenschutz und Sicherheit', link: '/hintergrund/datenschutz' },
          { text: 'Technischer Aufbau', link: '/hintergrund/technik' },
          { text: 'Stand des Projekts', link: '/hintergrund/stand' },
          { text: 'Häufige Fragen', link: '/hintergrund/fragen' },
        ],
      },
    ],
    socialLinks: [{ icon: 'github', link: repo, ariaLabel: 'Wühlmaus auf GitHub' }],
    editLink: { pattern: `${repo}/edit/develop/wiki/seiten/:path`, text: 'Diese Seite bearbeiten' },
    footer: { message: 'Quelloffen für nichtkommerzielle Nutzung.' },
    outline: { level: [2, 3], label: 'Auf dieser Seite' },
    docFooter: { prev: 'Zurück', next: 'Weiter' },
    lastUpdated: { text: 'Zuletzt geändert', formatOptions: { dateStyle: 'long' } },
    darkModeSwitchLabel: 'Darstellung',
    lightModeSwitchTitle: 'Helle Darstellung',
    darkModeSwitchTitle: 'Dunkle Darstellung',
    sidebarMenuLabel: 'Menü',
    returnToTopLabel: 'Nach oben',
    skipToContentLabel: 'Zum Inhalt springen',
    notFound: {
      title: 'Seite nicht gefunden',
      quote: 'Hier hat die Wühlmaus nichts gefunden.',
      linkText: 'Zur Startseite',
      linkLabel: 'Zur Startseite',
    },
    search: {
      provider: 'local',
      options: {
        translations: {
          button: { buttonText: 'Suchen', buttonAriaLabel: 'Wiki durchsuchen' },
          modal: {
            displayDetails: 'Einzelheiten zeigen',
            resetButtonTitle: 'Suche leeren',
            backButtonTitle: 'Suche schließen',
            noResultsText: 'Nichts gefunden für',
            footer: {
              selectText: 'öffnen',
              navigateText: 'auswählen',
              closeText: 'schließen',
            },
          },
        },
      },
    },
  },
  markdown: {
    container: {
      tipLabel: 'Tipp',
      warningLabel: 'Achtung',
      dangerLabel: 'Wichtig',
      infoLabel: 'Hinweis',
      detailsLabel: 'Mehr dazu',
    },
  },
})
