import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Ziele } from './ziele';
import { wortlaut } from '../sprache/wortlaut.testhilfe';

describe('Ziele', () => {
  it('zeigt jedes Ziel außerhalb und was dorthin fließt, auch nach einer Änderung', async () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const ansicht = TestBed.createComponent(Ziele);
    const seite = ansicht.nativeElement as HTMLElement;
    ansicht.detectChanges();
    http.expectOne('/api/ziele/ausserhalb').flush([]);
    await ansicht.whenStable();
    expect(seite.textContent).toContain('Kein eingestelltes Ziel liegt außerhalb');

    ansicht.componentInstance.aktualisiere();
    ansicht.detectChanges();
    http
      .expectOne('/api/ziele/ausserhalb')
      .flush([
        { zweck: wortlaut('LLM'), adresse: 'llm.example:443', inhalt: wortlaut('Deine Fragen.') },
      ]);
    await ansicht.whenStable();
    expect(seite.querySelector('li')?.textContent).toMatch(
      /LLM: llm\.example:443.*Deine Fragen\./s,
    );
  });
});
