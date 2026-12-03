package org.eclipse.slm.resource_management.features.capabilities;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.slm.resource_management.features.capabilities.dto.CapabilityDTOApi;
import org.eclipse.slm.resource_management.features.capabilities.dto.DeploymentCapabilityDTOApi;
import org.eclipse.slm.resource_management.features.capabilities.exceptions.InvalidPlaybookContractException;
import org.eclipse.slm.resource_management.features.capabilities.model.CapabilityMapper;
import org.eclipse.slm.resource_management.features.capabilities.model.DeploymentCapability;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.ActionType;
import org.eclipse.slm.resource_management.features.capabilities.model.actions.AnsibleAction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlaybookContractValidatorTest {

    private static final List<AnsibleAction> ANSIBLE = List.of(new AnsibleAction("https://h/r", "1.0.0", "install.yml"));

    @ParameterizedTest
    @ValueSource(strings = {"1.0", " 1.0 "})
    void acceptsCompatibleContract(String contract) {
        assertThat(PlaybookContractValidator.check("Docker", contract, ANSIBLE)).isEmpty();
    }

    @Test
    void rejectsMissingContract() {
        assertThat(PlaybookContractValidator.check("Docker", null, ANSIBLE)).contains(
                "Capability 'Docker' declares no playbookContract; this SLM supports playbook contract 1.x (up to 1.0)");
        assertThat(PlaybookContractValidator.check("Docker", " ", ANSIBLE)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.1", "2.0", "0.9"})
    void rejectsIncompatibleContractNamingBothVersions(String contract) {
        assertThat(PlaybookContractValidator.check("Docker", contract, ANSIBLE)).hasValueSatisfying(reason ->
                assertThat(reason).contains("requires playbook contract " + contract).contains("up to 1.0"));
    }

    @Test
    void rejectsMalformedContract() {
        assertThat(PlaybookContractValidator.check("Docker", "one", ANSIBLE))
                .hasValueSatisfying(reason -> assertThat(reason).contains("invalid playbookContract 'one'"));
    }

    @Test
    void capabilitiesWithoutAnsibleActionsNeedNoContract() {
        assertThat(PlaybookContractValidator.check("Plain", null, List.of())).isEmpty();
        assertThat(PlaybookContractValidator.check("Plain", null, null)).isEmpty();
        assertThat(PlaybookContractValidator.check("Plain", null, Arrays.asList((AnsibleAction) null))).isEmpty();
    }

    @Test
    void validateThrows422() {
        assertThatThrownBy(() -> PlaybookContractValidator.validate("Docker", "2.0", ANSIBLE))
                .isInstanceOf(InvalidPlaybookContractException.class)
                .satisfies(e -> assertThat(((InvalidPlaybookContractException) e).getStatusCode().value()).isEqualTo(422));
    }

    @Test
    void playbookContractRoundTripsThroughJsonAndMapper() throws Exception {
        var model = new DeploymentCapability();
        model.setCapabilityClass("DeploymentCapability");
        model.setName("Docker");
        model.setPlaybookContract("1.0");
        model.getActions().put(ActionType.INSTALL, ANSIBLE.get(0));

        var dto = CapabilityMapper.INSTANCE.toDto(model);
        assertThat(dto.getPlaybookContract()).isEqualTo("1.0");

        var mapper = new ObjectMapper().findAndRegisterModules();
        var json = mapper.writeValueAsString(dto);
        assertThat(json).contains("\"playbookContract\":\"1.0\"");
        var parsed = mapper.readValue(json, CapabilityDTOApi.class);
        assertThat(parsed).isInstanceOf(DeploymentCapabilityDTOApi.class);
        assertThat(parsed.getPlaybookContract()).isEqualTo("1.0");

        assertThat(CapabilityMapper.INSTANCE.toModel(parsed).getPlaybookContract()).isEqualTo("1.0");
    }
}
