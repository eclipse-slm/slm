/**
 * Message of a failed request. The services name the cause there, e.g. the objects a user or group still owns (409).
 * `fallback` is used if the answer has no message.
 */
export function apiErrorMessage(error: unknown, fallback: string): string {
    const data = (error as {response?: {data?: unknown}} | undefined)?.response?.data;
    if (typeof data === 'string') {
        // A proxy answers with a page instead of a message
        return data.trim() === '' || data.trim().startsWith('<') ? fallback : data;
    }
    const {message, detail} = (data ?? {}) as {message?: string, detail?: string};
    return message || detail || fallback;
}
