package org.eclipse.slm.service_management.features.change_requests.impl;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "change_risk_class")
class RiskClassEntity {

    @Id
    int level;

    @Column(nullable = false)
    String name;

    @Column(length = 2048)
    String description;

    int requiredApprovals;

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.StringListConverter.class)
    List<String> approverRoles = new ArrayList<>();

    @Lob
    @Column(columnDefinition = "LONGTEXT")
    @Convert(converter = Converters.StringListConverter.class)
    List<String> approverGroups = new ArrayList<>();

    boolean agentsMayPropose;

    boolean autoApprove;

    protected RiskClassEntity() {
    }

    RiskClassEntity(int level) {
        this.level = level;
    }
}
