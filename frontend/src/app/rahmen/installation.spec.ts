import { TestBed } from '@angular/core/testing';
import { Installation } from './installation';

describe('Installation', () => {
  it('hebt das Angebot des Browsers auf und löst es genau einmal ein', async () => {
    const installation = TestBed.inject(Installation);
    installation.beobachte();
    const ohneAngebot = installation.stand();
    const prompt = vi.fn().mockResolvedValue({ outcome: 'dismissed' });

    window.dispatchEvent(Object.assign(new Event('beforeinstallprompt'), { prompt }));
    expect(installation.stand()).toBe('angeboten');

    await installation.installiere();
    expect(prompt).toHaveBeenCalledTimes(1);
    expect(installation.stand()).toBe(ohneAngebot);

    window.dispatchEvent(new Event('appinstalled'));
    expect(installation.stand()).toBe('installiert');
  });
});
