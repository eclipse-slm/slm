package org.eclipse.slm.resource_management.common.target_runtime;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.util.UUID;

/** Target runtime of a resource (paths below {@code /resources}). */
public interface TargetRuntimeRestApi {

    String TAG = "Target runtime";

    @RequestMapping(value = "/{resourceId}/target-runtime", method = RequestMethod.GET)
    @Operation(operationId = "getTargetRuntimeOfResource",
            summary = "Get the target runtime of the resource (Python interpreters, OS, init system); 404 if the "
                    + "resource was not probed yet")
    ResponseEntity<TargetRuntime> getTargetRuntime(@PathVariable(name = "resourceId") UUID resourceId);

    @RequestMapping(value = "/{resourceId}/target-runtime/probe", method = RequestMethod.POST)
    @Operation(operationId = "probeTargetRuntimeOfResource",
            summary = "Start the target runtime probe on the resource; the result is stored when the job is done")
    ResponseEntity<Void> probeTargetRuntime(@PathVariable(name = "resourceId") UUID resourceId);
}
