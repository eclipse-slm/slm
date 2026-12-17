package org.eclipse.slm.service_management.features.change_requests.impl;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** The single row ({@link #SINGLETON_ID}) with the global settings of the change control. */
@Entity
@Table(name = "change_control_settings")
class ChangeControlSettingsEntity {

    static final int SINGLETON_ID = 1;

    @Id
    int id = SINGLETON_ID;

    boolean enabledGlobally;

    boolean executeOnApproval = true;

    int defaultRiskClass = 1;

    int approvalValidityHours = 72;

    int agentRollbacksPerDay = 1;
}
