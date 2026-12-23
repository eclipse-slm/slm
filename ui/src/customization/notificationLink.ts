import type {Notification} from '@/api/notification-service/client';

/** Hook for consumers: shadow this file to link notifications to a page, e.g. of an extension. */
export default function notificationLink(_notification: Notification): string | undefined {
    return undefined;
}
