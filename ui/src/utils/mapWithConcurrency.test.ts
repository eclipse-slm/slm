import {describe, expect, it} from "vitest";
import {mapWithConcurrency} from "@/utils/mapWithConcurrency";

describe("mapWithConcurrency", () => {
    it("never exceeds the limit and keeps order", async () => {
        let running = 0;
        let max = 0;
        const result = await mapWithConcurrency([1, 2, 3, 4, 5, 6, 7, 8, 9], 4, async (n) => {
            running++;
            max = Math.max(max, running);
            await new Promise(r => setTimeout(r, 5));
            running--;
            return n * 2;
        });
        expect(max).toBe(4);
        expect(result).toEqual([2, 4, 6, 8, 10, 12, 14, 16, 18]);
    });

    it("handles an empty list", async () => {
        expect(await mapWithConcurrency([], 4, async (n) => n)).toEqual([]);
    });
});
