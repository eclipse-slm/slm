import {globals} from "@/main";
import updateToken from "@/utils/updateToken";
import AnsibleServiceClient from "@/api/ansible-service/ansible-service-client";

/**
 * Fetch based Server-Sent-Events client for the live log of a job (GET /jobs/{id}/logs/stream).
 * EventSource cannot send an Authorization header, so the stream is read from a fetch response body.
 * The access token is refreshed before every (re)connect; a dropped stream is re-opened with back-off until
 * the final 'status' event arrives or the stream is closed.
 */
export interface JobLogStreamHandlers {
    /** One log line. */
    onLog: (line: string) => void;
    /** Final status name; the stream is complete afterwards. */
    onStatus: (status: string) => void;
    /** Called before a re-connect: the server may replay the log, so the consumer should reset its buffer. */
    onReconnect?: () => void;
    onError?: (error: unknown) => void;
}

interface SseMessage {
    event: string;
    data: string;
}

/** Parses one SSE block (text between blank lines). Returns null for comment/keep-alive blocks. */
export function parseSseBlock(block: string): SseMessage | null {
    let event = 'message';
    const data: string[] = [];
    for (const rawLine of block.split('\n')) {
        const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine;
        if (line === '' || line.startsWith(':')) continue;
        const idx = line.indexOf(':');
        const field = idx === -1 ? line : line.slice(0, idx);
        let value = idx === -1 ? '' : line.slice(idx + 1);
        if (value.startsWith(' ')) value = value.slice(1);
        if (field === 'event') event = value;
        else if (field === 'data') data.push(value);
    }
    return data.length === 0 ? null : {event, data: data.join('\n')};
}

async function readStream(response: Response, signal: AbortSignal, dispatch: (m: SseMessage) => boolean): Promise<boolean> {
    const reader = response.body!.getReader();
    const decoder = new TextDecoder();
    let buffer = '';
    try {
        while (!signal.aborted) {
            const {done, value} = await reader.read();
            if (done) return false;
            buffer += decoder.decode(value, {stream: true}).replace(/\r\n/g, '\n');
            let sep: number;
            while ((sep = buffer.indexOf('\n\n')) !== -1) {
                const message = parseSseBlock(buffer.slice(0, sep));
                buffer = buffer.slice(sep + 2);
                if (message && dispatch(message)) return true;
            }
        }
        return false;
    } finally {
        reader.cancel().catch(() => undefined);
    }
}

const sleep = (ms: number, signal: AbortSignal) => new Promise<void>(resolve => {
    const timer = setTimeout(resolve, ms);
    signal.addEventListener('abort', () => { clearTimeout(timer); resolve(); }, {once: true});
});

/** Starts streaming; returns a function that closes the stream. */
export function streamJobLogs(jobId: string, handlers: JobLogStreamHandlers): () => void {
    const controller = new AbortController();
    const signal = controller.signal;

    const run = async () => {
        let attempt = 0;
        let connectedBefore = false;
        while (!signal.aborted) {
            try {
                await updateToken();
                const token = globals.$keycloak?.token;
                const response = await fetch(`${AnsibleServiceClient.api}/jobs/${encodeURIComponent(jobId)}/logs/stream`, {
                    headers: {
                        Accept: 'text/event-stream',
                        ...(token ? {Authorization: `Bearer ${token}`} : {}),
                    },
                    signal,
                });
                if (response.status === 401) {
                    // token expired while connecting: refresh happens at the top of the next attempt
                    throw new Error('Unauthorized');
                }
                if (response.status === 404 || response.status === 403) {
                    handlers.onError?.(new Error(`Log stream not available (${response.status})`));
                    return;
                }
                if (!response.ok || !response.body) {
                    throw new Error(`Log stream failed (${response.status})`);
                }
                if (connectedBefore) handlers.onReconnect?.();
                connectedBefore = true;
                attempt = 0;
                const finished = await readStream(response, signal, (message) => {
                    if (message.event === 'log') {
                        handlers.onLog(message.data);
                    } else if (message.event === 'status') {
                        handlers.onStatus(message.data);
                        return true;
                    }
                    return false;
                });
                if (finished) return;
            } catch (e) {
                if (signal.aborted) return;
                handlers.onError?.(e);
            }
            attempt++;
            await sleep(Math.min(1000 * 2 ** Math.min(attempt, 5), 30000), signal);
        }
    };
    run();

    return () => controller.abort();
}
