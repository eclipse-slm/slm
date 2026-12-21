package org.eclipse.slm.service_management.features.service_deployment.impl.provenance;

import org.eclipse.digitaltwin.aas4j.v3.model.*;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.*;
import org.eclipse.slm.aas.model.SubmodelUtils;
import org.eclipse.slm.service_management.features.service_deployment.api.provenance.StoredChangeLogEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Change-Log (provenance) submodel of a service instance. SLM specific, there is no IDTA template: one
 * SubmodelElementCollection per entry in a list, in sequence order, with the hash chain so that readers can verify it.
 */
public class ChangeLogSubmodel extends DefaultSubmodel {

    public static final String SUBMODEL_ID_PREFIX = "ChangeLog-";
    public static final String SEMANTIC_ID_VALUE = "https://eclipse.dev/slm/aas/sm/ChangeLog/1/0";
    private static final String ENTRY_SEMANTIC = SEMANTIC_ID_VALUE + "/Entry";

    public ChangeLogSubmodel(UUID serviceInstanceId, List<StoredChangeLogEntry> entries, long totalEntries,
                          boolean chainValid, String state) {
        this.id = SUBMODEL_ID_PREFIX + serviceInstanceId;
        this.idShort = "ChangeLog";
        this.semanticId = SubmodelUtils.generateSemanticId(SEMANTIC_ID_VALUE);

        var elements = new ArrayList<SubmodelElement>();
        elements.add(prop("InstanceState", state));
        elements.add(prop("ChainValid", String.valueOf(chainValid)));
        elements.add(prop("EntryCount", String.valueOf(totalEntries)));
        // only the newest entries are embedded; the REST API pages through the rest
        elements.add(prop("EntriesShown", String.valueOf(entries.size())));
        // head of the chain: store it elsewhere to detect that newest entries were removed
        elements.add(prop("HeadHash", entries.isEmpty() ? null : entries.get(entries.size() - 1).getHash()));

        var list = new ArrayList<SubmodelElement>();
        for (var stored : entries) {
            var e = stored.getEntry();
            var fields = new ArrayList<SubmodelElement>();
            fields.add(prop("Sequence", String.valueOf(stored.getSequence())));
            fields.add(prop("EntryId", e.getEntryId().toString()));
            fields.add(prop("OccurredAt", e.getOccurredAt().toString()));
            fields.add(prop("ReceivedAt", stored.getReceivedAt().toString()));
            fields.add(prop("Action", e.getAction()));
            fields.add(prop("Origin", stored.getOrigin()));
            if (e.getActor() != null) {
                fields.add(prop("ActorType", e.getActor().getType().name()));
                fields.add(prop("Actor", e.getActor().getSubject()));
                fields.add(prop("ActorSource", e.getActor().getSource()));
            }
            fields.add(prop("RequestRef", e.getRequestRef()));
            fields.add(prop("ChangeRequestId", e.getChangeRequestId() == null ? null : e.getChangeRequestId().toString()));
            if (e.getModel() != null) {
                fields.add(prop("ModelName", e.getModel().getName()));
                fields.add(prop("ModelVersion", e.getModel().getVersion()));
                fields.add(prop("ModelHash", e.getModel().getHash()));
            }
            fields.add(prop("DiffRef", e.getDiffRef()));
            fields.add(prop("JobId", e.getJobId()));
            fields.add(prop("OrderId", e.getOrderId() == null ? null : e.getOrderId().toString()));
            if (e.getPolicy() != null) {
                fields.add(prop("PolicyId", e.getPolicy().getId()));
                fields.add(prop("PolicyVersion", e.getPolicy().getVersion()));
                fields.add(prop("PolicyHash", e.getPolicy().getHash()));
            }
            fields.add(prop("FromVersion", e.getFromVersion()));
            fields.add(prop("ToVersion", e.getToVersion()));
            fields.add(prop("Summary", e.getSummary()));
            fields.add(prop("Evidence", join(e.getEvidenceRefs().stream()
                    .map(x -> x.getType() + (x.getStatus() == null ? "" : ":" + x.getStatus()) + (x.getRef() == null ? "" : "@" + x.getRef())).toList())));
            fields.add(prop("Approvals", join(e.getApprovals().stream()
                    .map(a -> a.getApproverType() + ":" + a.getApproverRef() + (a.getDecision() == null ? "" : "=" + a.getDecision())).toList())));
            int detailIndex = 0;
            for (var d : new java.util.TreeMap<>(e.getDetails()).entrySet()) {
                // idShort: sanitized, bounded and unique through the index (keys may come from devices)
                fields.add(prop("Detail_" + (detailIndex++) + "_" + sanitize(d.getKey()), d.getValue()));
            }
            fields.add(prop("PreviousHash", stored.getPreviousHash()));
            fields.add(prop("Hash", stored.getHash()));
            fields.removeIf(f -> f instanceof Property p && p.getValue() == null);
            list.add(new DefaultSubmodelElementCollection.Builder()
                    .idShort("Entry_" + stored.getSequence())
                    .semanticId(SubmodelUtils.generateSemanticId(ENTRY_SEMANTIC))
                    .value(fields).build());
        }
        elements.add(new DefaultSubmodelElementCollection.Builder().idShort("Entries").value(list).build());
        this.submodelElements = elements;
    }

    static Property prop(String idShort, String value) {
        return new DefaultProperty.Builder().idShort(idShort).valueType(DataTypeDefXsd.STRING).value(value).build();
    }

    private static String join(List<String> parts) {
        return parts.isEmpty() ? null : String.join("; ", parts);
    }

    private static String sanitize(String s) {
        var t = s.replaceAll("[^A-Za-z0-9_]", "_");
        return t.length() > 40 ? t.substring(0, 40) : t;
    }
}
