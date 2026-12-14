import { describe, expect, it } from 'vitest';
import { child, members, number, resource, text, type Json } from '../src/yahoo/json.js';

describe("Yahoo's JSON", () => {
  it('merges a resource from its pieces, [] between them included', () => {
    const team: Json = [[{ team_key: '470.l.10001.t.3' }, [], { name: 'Couch Potatoes' }], { team_points: { total: '85.90' } }];
    expect(resource(team)).toEqual({ team_key: '470.l.10001.t.3', name: 'Couch Potatoes', team_points: { total: '85.90' } });
    expect(resource({ week: '14' })).toEqual({ week: '14' });
    expect(resource(undefined)).toEqual({});
    expect(resource('text')).toEqual({});
  });

  it('reads a collection in order, from numbered keys or an array', () => {
    const numbered: Json = { '1': { team: [{ team_id: '8' }] }, '0': { team: [{ team_id: '3' }] }, count: 2 };
    expect(members(numbered, 'team')).toEqual([{ team_id: '3' }, { team_id: '8' }]);
    expect(members([{ stat: { stat_id: 11 } }, { other: {} }], 'stat')).toEqual([{ stat_id: 11 }]);
    expect(members(undefined, 'team')).toEqual([]);
  });

  it('finds sub-resources under a numbered key, as a matchup keeps its teams', () => {
    const matchup = { week: '14', '0': { teams: { count: 0 } } };
    expect(child(matchup, 'week')).toBe('14');
    expect(child(matchup, 'teams')).toEqual({ count: 0 });
    expect(child(matchup, 'nothing')).toBeUndefined();
  });

  it('reads numbers and text, which Yahoo sends either way', () => {
    expect(number('85.90')).toBe(85.9);
    expect(number(14)).toBe(14);
    expect(number('')).toBeUndefined();
    expect(number('n/a')).toBeUndefined();
    expect(number(null)).toBeUndefined();
    expect(text(3)).toBe('3');
    expect(text('Phi')).toBe('Phi');
    expect(text(false)).toBeUndefined();
  });
});
