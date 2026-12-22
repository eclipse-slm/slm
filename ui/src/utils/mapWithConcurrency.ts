/**
 * Runs `fn` for every item with at most `limit` calls in flight at the same time.
 * Results keep the order of `items`. Used to avoid firing one request per resource at once.
 */
export async function mapWithConcurrency<T, R>(
    items: readonly T[],
    limit: number,
    fn: (item: T) => Promise<R>,
): Promise<R[]> {
    const results: R[] = new Array(items.length);
    let next = 0;
    const worker = async () => {
        while (next < items.length) {
            const index = next++;
            results[index] = await fn(items[index]);
        }
    };
    const workers = Array.from({length: Math.max(1, Math.min(limit, items.length))}, worker);
    await Promise.all(workers);
    return results;
}
