/**
 * Yahoo's Fantasy API Personal Use agreement asks every app that shows Yahoo Fantasy data
 * to say where it comes from. Shared by the bridge's web pages.
 */
export const YAHOO_ATTRIBUTION = 'Fantasy data provided by Yahoo Fantasy';
export const YAHOO_FANTASY_URL = 'https://football.fantasysports.yahoo.com/';

/** A footer for a web page, with a link to Yahoo Fantasy. Static text, nothing to escape. */
export function yahooAttributionFooter(): string {
  return `<footer class="yahoo-attribution" style="margin:24px 0 8px;text-align:center;font-size:12px;opacity:.7">${YAHOO_ATTRIBUTION} · <a href="${YAHOO_FANTASY_URL}" rel="noopener noreferrer" style="color:inherit">yahoo.com/fantasy</a></footer>`;
}
