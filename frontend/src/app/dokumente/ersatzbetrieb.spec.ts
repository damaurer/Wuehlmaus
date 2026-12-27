import { TestBed } from '@angular/core/testing';
import type { components } from '../api/beschreibung';
import { Ersatzbetrieb } from './ersatzbetrieb';

describe('Ersatzbetrieb', () => {
  const stand = { uebernommen: false, einordnen: 2, auslesen: 0, nachpruefen: 1 };

  function saetze(llmPc: components['schemas']['LlmPc']) {
    const ansicht = TestBed.createComponent(Ersatzbetrieb);
    ansicht.componentRef.setInput('stand', { ...stand, llmPc });
    ansicht.detectChanges();
    return [...ansicht.nativeElement.querySelectorAll('p')].map((e: Element) =>
      e.textContent?.trim(),
    );
  }

  it('sagt, wann wartende Dokumente den schlafenden PC wecken', () => {
    expect(saetze({ faehrtHoch: false, weckenAb: 10, taeglichUm: '18:00' })).toEqual([
      'Der LLM-PC schläft.',
      'Er wird geweckt, sobald 10 Dokumente warten, sonst um 18:00 Uhr.',
      '2 Dokumente warten auf einen Ordner.',
      '1 Dokument vom Ersatzmodell prüft das LLM nach, sobald es zurück ist.',
    ]);
  });

  it('nennt einen PC, den nur Fragen wecken oder der schon hochfährt', () => {
    expect(saetze({ faehrtHoch: false })[1]).toBe('Ihn weckt nur eine Frage im Chat.');
    expect(saetze({ faehrtHoch: true })[0]).toBe('Der LLM-PC fährt gerade hoch.');
  });
});
