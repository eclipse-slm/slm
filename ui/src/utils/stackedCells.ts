/**
 * `cell-props` of a v-data-table with class `slm-stack`: on small screens the rows are stacked and each cell shows the
 * title of its column.
 */
export function stackedCells({column}: {column: {title?: string}}): Record<string, string | undefined> {
    return {'data-label': column.title || undefined};
}
