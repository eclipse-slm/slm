package org.eclipse.slm.resource_management.common.execution_targets;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

public interface ExecutionTargetsRestApi {

    @RequestMapping(value = "/execution-targets", method = RequestMethod.POST)
    @Operation(summary = "Resolve Ansible execution targets (hosts and secret references) of a resource or capability service")
    ResponseEntity<ExecutionTargetsDTO> resolveExecutionTargets(@RequestBody ExecutionTargetsRequestDTO request);
}
