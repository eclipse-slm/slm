package org.eclipse.slm.service_management.features.service_offerings.api.serviceofferingversions;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.util.Date;
import java.util.UUID;

/**
 * Bill of materials (CycloneDX JSON document) of a service offering version, one-to-one by the version id.
 *
 * <p>Kept out of the {@code service_offering_version} row so that listing, ordering and dependency checks do not load
 * documents of several MB; only the bill of materials endpoints and the BillOfMaterials submodel read it. The row is
 * removed by the database together with its version ({@code ON DELETE CASCADE}).
 */
@Entity
@Table(name = "service_offering_version_bill_of_materials")
public class ServiceOfferingVersionBillOfMaterials {

    @Id
    @Column(name = "service_offering_version_id", nullable = false, updatable = false)
    private UUID serviceOfferingVersionId;

    /** Only maps the foreign key to the version (with ON DELETE CASCADE), never read */
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "service_offering_version_id", insertable = false, updatable = false,
            foreignKey = @ForeignKey(name = "FK_bill_of_materials_service_offering_version"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private ServiceOfferingVersion serviceOfferingVersion;

    @Column(name = "content", columnDefinition = "LONGTEXT", nullable = false)
    private String content;

    @Column(name = "updated", nullable = false)
    private Date updated;

    protected ServiceOfferingVersionBillOfMaterials() {
    }

    public ServiceOfferingVersionBillOfMaterials(UUID serviceOfferingVersionId, String content) {
        this.serviceOfferingVersionId = serviceOfferingVersionId;
        this.content = content;
        this.updated = new Date();
    }

    public UUID getServiceOfferingVersionId() {
        return serviceOfferingVersionId;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
        this.updated = new Date();
    }

    public Date getUpdated() {
        return updated;
    }
}
