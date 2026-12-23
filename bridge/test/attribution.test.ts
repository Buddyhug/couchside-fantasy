import { describe, expect, it } from 'vitest';
import { YAHOO_ATTRIBUTION, yahooAttributionFooter } from '../src/attribution.js';
import { chatWebPage } from '../src/chat/page.js';
import { commissionerWebPage } from '../src/commissioner/page.js';
import { page } from '../src/pairing/pages.js';

describe('Yahoo attribution (Yahoo Fantasy API Personal Use agreement)', () => {
  it('uses the wording Yahoo asks for, with a link', () => {
    expect(YAHOO_ATTRIBUTION).toBe('Fantasy data provided by Yahoo Fantasy');
    expect(yahooAttributionFooter()).toContain('https://football.fantasysports.yahoo.com/');
  });

  it.each([
    ['pairing page', () => page('Pair', ['x'])],
    ['chat page', () => chatWebPage({ demoLeague: false, yahooAuth: true })],
    ['commissioner page', () => commissionerWebPage({ pinRequired: true, enabled: true })],
  ])('the %s carries it', (_name, render) => {
    expect(render()).toContain('Fantasy data provided by Yahoo Fantasy');
  });
});
