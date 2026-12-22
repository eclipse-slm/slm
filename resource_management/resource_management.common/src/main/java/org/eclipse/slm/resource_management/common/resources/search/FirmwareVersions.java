package org.eclipse.slm.resource_management.common.resources.search;

import org.eclipse.digitaltwin.aas4j.v3.model.Property;
import org.eclipse.digitaltwin.aas4j.v3.model.Submodel;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelElementCollection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** The firmware versions the software nameplates of a device offer, and which of them is an update. */
public final class FirmwareVersions {

    private static final Logger LOG = LoggerFactory.getLogger(FirmwareVersions.class);

    /**
     * Release dates ({@code yyyy-MM-dd}) from new to old. Dates that are missing or cannot be read count as equal to
     * every other one.
     */
    public static final Comparator<String> RELEASE_DATE_NEWEST_FIRST = (date1, date2) -> {
        if (date1 == null || date1.isEmpty() || date2 == null || date2.isEmpty()) {
            return 0;
        }
        try {
            var format = new SimpleDateFormat("yyyy-MM-dd");
            return format.parse(date2).compareTo(format.parse(date1));
        } catch (ParseException e) {
            LOG.error("Error parsing date: {}", e.getMessage());
            return 0;
        }
    };

    private FirmwareVersions() {
    }

    private record Release(String version, String date) {
    }

    /**
     * The latest version, if the installed one is a known older version; empty if the installed version is the latest
     * or not among the known ones (then nobody can tell whether it is older).
     */
    public static Optional<String> availableUpdate(Collection<Submodel> softwareNameplates, String installedVersion) {
        var releases = new ArrayList<Release>();
        for (var softwareNameplate : softwareNameplates) {
            if (softwareNameplate.getSubmodelElements() == null) {
                continue;
            }
            softwareNameplate.getSubmodelElements().stream()
                    .filter(e -> "SoftwareNameplateType".equals(e.getIdShort()) && e instanceof SubmodelElementCollection)
                    .findAny()
                    .ifPresent(type -> releases.add(new Release(value((SubmodelElementCollection) type, "Version"),
                            value((SubmodelElementCollection) type, "ReleaseDate"))));
        }
        releases.sort(Comparator.comparing(Release::date, RELEASE_DATE_NEWEST_FIRST));
        return availableUpdate(releases.stream().map(Release::version).toList(), installedVersion);
    }

    /** As above, with the known versions from new to old. */
    static Optional<String> availableUpdate(List<String> newestFirst, String installedVersion) {
        if (installedVersion == null || newestFirst.lastIndexOf(installedVersion) <= 0) {
            return Optional.empty();
        }
        return Optional.ofNullable(newestFirst.get(0));
    }

    private static String value(SubmodelElementCollection collection, String idShort) {
        return collection.getValue().stream()
                .filter(e -> idShort.equals(e.getIdShort()) && e instanceof Property)
                .map(e -> ((Property) e).getValue())
                .findAny().orElse(null);
    }
}
