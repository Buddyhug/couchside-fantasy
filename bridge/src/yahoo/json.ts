/**
 * Reading Yahoo's fantasy JSON (`?format=json`). Yahoo documents only XML, and its JSON
 * is that XML turned over mechanically, which gives it two odd shapes:
 *
 * - A collection is an object keyed "0", "1", … with a "count":
 *   `{"0": {"team": …}, "1": {"team": …}, "count": 2}`.
 * - A resource is an array of pieces that together make one object: plain objects, and
 *   arrays of one-key objects with `[]` between them. Its sub-resources come as more
 *   objects in the same array: `"team": [[{"team_key": …}, {"name": …}, []], {"roster": …}]`.
 *
 * Some sub-resources sit one level down, under a numbered key, as a matchup's teams do:
 * `"matchup": {"week": "14", "0": {"teams": …}}`. These helpers read all of it and
 * tolerate either form, since nothing official pins the JSON down.
 */
export type Json = string | number | boolean | null | Json[] | JsonObject;
export type JsonObject = { [key: string]: Json };

export function isObject(value: Json | undefined): value is JsonObject {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/** A resource's pieces merged into one object. A plain object comes back as it is. */
export function resource(node: Json | undefined): JsonObject {
  const merged: JsonObject = {};
  const add = (piece: Json | undefined): void => {
    if (Array.isArray(piece)) for (const part of piece) add(part);
    else if (isObject(piece)) Object.assign(merged, piece);
  };
  add(node);
  return merged;
}

/** A property of an object, or of one of its numbered children, where Yahoo sometimes puts sub-resources. */
export function child(node: JsonObject, key: string): Json | undefined {
  if (key in node) return node[key];
  for (const [k, value] of Object.entries(node)) {
    if (isIndex(k) && isObject(value) && key in value) return value[key];
  }
  return undefined;
}

/**
 * The members of a collection, each merged with resource(): `members(teams, 'team')`.
 * Takes Yahoo's numbered-key collections and plain arrays of `{"team": …}` alike.
 */
export function members(collection: Json | undefined, key: string): JsonObject[] {
  let entries: Json[] = [];
  if (Array.isArray(collection)) {
    entries = collection;
  } else if (isObject(collection)) {
    entries = Object.keys(collection)
      .filter(isIndex)
      .sort((a, b) => Number(a) - Number(b))
      .map((k) => collection[k]!);
  }
  return entries.flatMap((entry) => (isObject(entry) && key in entry ? [resource(entry[key])] : []));
}

/** A string or a number as text. */
export function text(value: Json | undefined): string | undefined {
  if (typeof value === 'string') return value;
  if (typeof value === 'number' && Number.isFinite(value)) return String(value);
  return undefined;
}

/** A number, which Yahoo often sends as a string ("85.90"). */
export function number(value: Json | undefined): number | undefined {
  const n = typeof value === 'number' ? value : typeof value === 'string' && value.trim() !== '' ? Number(value) : Number.NaN;
  return Number.isFinite(n) ? n : undefined;
}

function isIndex(key: string): boolean {
  return /^\d+$/.test(key);
}
