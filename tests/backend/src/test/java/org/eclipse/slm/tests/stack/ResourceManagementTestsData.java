package org.eclipse.slm.tests.stack;

public class ResourceManagementTestsData {

    public final static String DUMMY_DEPLOYMENT_CAPABILITY_JSON = """
            {
                "id": "40f2a3e0-c4c7-4abb-8385-cfc4934661d0",
                "capabilityClass": "DeploymentCapability",
                "name": "Dummy",
                "logo": "mdi-docker",
                "type": [
                  "SETUP",
                  "DEPLOY"
                ],
                "actions": {
                  "INSTALL": {
                    "actionClass": "AnsibleAction",
                    "actionType": "INSTALL",
                    "repo": "https://github.com/FabOS-AI/fabos-slm-dc-dummy.git",
                    "ref": "main",
                    "playbook": "install.yml"
                  },
                  "UNINSTALL": {
                    "actionClass": "AnsibleAction",
                    "actionType": "UNINSTALL",
                    "repo": "https://github.com/FabOS-AI/fabos-slm-dc-dummy.git",
                    "ref": "main",
                    "playbook": "uninstall.yml"
                  },
                  "DEPLOY": {
                    "actionClass": "AnsibleAction",
                    "actionType": "DEPLOY",
                    "repo": "https://github.com/FabOS-AI/fabos-slm-dc-dummy.git",
                    "ref": "main",
                    "playbook": "deploy.yml"
                  },
                  "UNDEPLOY": {
                    "actionClass": "AnsibleAction",
                    "actionType": "UNDEPLOY",
                    "repo": "https://github.com/FabOS-AI/fabos-slm-dc-dummy.git",
                    "ref": "main",
                    "playbook": "undeploy.yml"
                  }
                }
            }
            """;

}
