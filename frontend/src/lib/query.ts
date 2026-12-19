export type Query = Record<string, string | string[]>;

/**
 * Turns URL search parameters into the object form that language-aware links accept.
 * Repeated parameters stay together: category=a&category=b becomes { category: ["a", "b"] }.
 * Returns undefined when there are no parameters, so links get no trailing "?".
 */
export function toQuery(params: URLSearchParams): Query | undefined {
  const query: Query = {};
  for (const key of new Set(params.keys())) {
    const values = params.getAll(key);
    query[key] = values.length === 1 ? values[0] : values;
  }
  return Object.keys(query).length > 0 ? query : undefined;
}
