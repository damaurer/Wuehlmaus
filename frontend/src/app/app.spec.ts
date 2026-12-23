import { TestBed } from '@angular/core/testing';
import { App } from './app';

describe('App', () => {
  it('zeigt den Namen der Anwendung', async () => {
    const ansicht = TestBed.createComponent(App);
    await ansicht.whenStable();

    const seite = ansicht.nativeElement as HTMLElement;
    expect(seite.querySelector('h1')?.textContent).toBe('Absichtlich falsch');
  });
});
