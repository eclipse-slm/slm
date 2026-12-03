package org.eclipse.slm.ansible_service.service.app.persistence;

/** Column length limits and helpers to keep values within them. */
final class Columns {

    static final int DEFAULT_LENGTH = 255;
    static final int TASK_LENGTH = 1000;
    static final int ERROR_MESSAGE_LENGTH = 4000;
    static final int IMAGE_LENGTH = 512;

    private Columns() {
    }

    /** Truncates {@code value} to at most {@code maxLength} chars without splitting a surrogate pair. */
    static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        var end = maxLength;
        if (Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(0, end);
    }
}
