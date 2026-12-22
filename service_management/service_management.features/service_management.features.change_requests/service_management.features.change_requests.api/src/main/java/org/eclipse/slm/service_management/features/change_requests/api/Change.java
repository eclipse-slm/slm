package org.eclipse.slm.service_management.features.change_requests.api;

/**
 * One structured change, e.g. a parameter: key, value before and after, and who stated it. The service derives the
 * changes it can see itself ({@code version}, {@code option.<id>}, {@code resource.<id>.<kind>}) as {@link RecordedBy#SLM}; changes declared by the
 * requester are kept as {@link RecordedBy#REQUESTER} unless they contradict a derived one.
 */
public record Change(String key, String oldValue, String newValue, RecordedBy recordedBy) {

    public static final String KEY_VERSION = "version";

    public static final String KEY_OPTION_PREFIX = "option.";

    /** Change of a resource itself: {@code resource.<resource id>.<kind of job>}. */
    public static final String KEY_RESOURCE_PREFIX = "resource.";

    public Change(String key, String oldValue, String newValue) {
        this(key, oldValue, newValue, RecordedBy.REQUESTER);
    }

    public Change withRecordedBy(RecordedBy recordedBy) {
        return new Change(key, oldValue, newValue, recordedBy);
    }
}
