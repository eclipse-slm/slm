package org.eclipse.slm.ansible_service.service.app.targets;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

/** Client view of the resource management endpoint POST /resources/execution-targets. */
public interface ExecutionTargetsApi {

    @RequestMapping(value = "/execution-targets", method = RequestMethod.POST)
    ExecutionTargets resolve(@RequestBody ExecutionTargetsRequest request);
}
