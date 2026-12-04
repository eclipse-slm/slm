package org.eclipse.slm.resource_management.features.profiler;

import io.restassured.module.mockmvc.RestAssuredMockMvc;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.eclipse.slm.resource_management.features.profiler.gitimport.ProfilerGitImportRequest;
import org.eclipse.slm.resource_management.features.profiler.gitimport.ProfilerGitImporter;
import org.eclipse.slm.resource_management.features.profiler.gitimport.ProfilerImportException;
import org.springframework.http.HttpStatus;
import org.junit.jupiter.api.*;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.util.UUID;

import static org.junit.Assert.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

import java.util.UUID;

@WebMvcTest(ProfilerRestController.class)
@ActiveProfiles("test")
@ContextConfiguration(classes = {
        ProfilerRestController.class
})
@TestClassOrder(ClassOrderer.OrderAnnotation.class)
public class ProfilerRestControllerControllerTest {

    @Autowired
    ProfilerRestController profilerRestController;

    @MockBean
    ProfilerService profilerService;

    @MockBean
    ProfilerGitImporter profilerGitImporter;

    @Nested
    @Order(10)
    @DisplayName("Pre tests")
    @TestMethodOrder(MethodOrderer.OrderAnnotation.class)
    public class PreTests {
        @Test
        @Order(10)
        public void testProfilerControllerNotNull() {
            assertNotNull(profilerRestController);
        }
    }

    @Nested
    @Order(20)
    @DisplayName("Controller tests")
    @TestMethodOrder(MethodOrderer.OrderAnnotation.class)
    public class ControllerTests {

        private String basePath = ProfilerRestApiConfig.BASE_PATH;

        @BeforeEach
        public void beforeEach() {
            RestAssuredMockMvc.standaloneSetup(profilerRestController);
            RestAssuredMockMvc.enableLoggingOfRequestAndResponseIfValidationFails();
        }

        @Test
        @Order(10)
        public void getAllProfilerAndExpectNone() throws Exception {
            RestAssuredMockMvc.get(basePath)
            .then()
                .statusCode(200)
                .assertThat()
                .body("", hasSize(0));
        }

        @Test
        @Order(20)
        public void runProfilerRejectedByAnsibleServiceReturnsMappedStatus() {
            var profilerId = UUID.randomUUID();
            Mockito.doThrow(ProfilerRunRejectedException.of(profilerId,
                            new AnsibleJobRejectedException(404, AnsibleJobErrorCode.RESOURCE_NOT_FOUND)))
                    .when(profilerService).runProfilerAction(eq(profilerId), any());

            RestAssuredMockMvc.post(basePath + "/" + profilerId + "/execute")
            .then()
                .statusCode(404);
        }

        @Test
        @Order(30)
        public void runProfilerWithUnavailableAnsibleServiceReturns503() {
            var profilerId = UUID.randomUUID();
            Mockito.doThrow(ProfilerRunRejectedException.of(profilerId,
                            new AnsibleJobRejectedException(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE)))
                    .when(profilerService).runProfilerAction(eq(profilerId), any());

            RestAssuredMockMvc.post(basePath + "/" + profilerId + "/execute")
            .then()
                .statusCode(503);
        }

        @Test
        @Order(35)
        public void importProfilerFromGitReturnsDefinitionWithoutStoringIt() {
            var imported = new ProfilerDTOApi(UUID.fromString("24729ce0-a405-4b54-ab42-0b71011ad900"));
            imported.setName("ansible-facts");
            imported.setPlaybookContract("1.0");
            when(profilerGitImporter.importProfiler(new ProfilerGitImportRequest(
                    "https://github.com/eclipse-slm/slm-pr-ansible-facts", "1.2.0", null))).thenReturn(imported);

            RestAssuredMockMvc.given()
                .contentType("application/json")
                .body("{\"repositoryUrl\": \"https://github.com/eclipse-slm/slm-pr-ansible-facts\", \"branch\": \"1.2.0\"}")
            .when()
                .post(basePath + "/import-from-git")
            .then()
                .statusCode(200)
                .body("id", equalTo("24729ce0-a405-4b54-ab42-0b71011ad900"))
                .body("playbookContract", equalTo("1.0"));

            Mockito.verifyNoInteractions(profilerService);
        }

        @Test
        @Order(36)
        public void importProfilerFromGitPassesImportErrorStatus() {
            when(profilerGitImporter.importProfiler(any()))
                    .thenThrow(new ProfilerImportException(HttpStatus.NOT_FOUND, "Branch or tag 'x' not found"));

            RestAssuredMockMvc.given()
                .contentType("application/json")
                .body("{\"repositoryUrl\": \"https://example.org/r.git\", \"branch\": \"x\"}")
            .when()
                .post(basePath + "/import-from-git")
            .then()
                .statusCode(404);
        }

        private String profilerBody(UUID id, String name) {
            return """
                    {
                      "id": "%s",
                      "name": "%s",
                      "action": {
                        "actionClass": "AnsibleAction",
                        "repo": "https://example.org/repo.git",
                        "ref": "main",
                        "playbook": "playbook.yml"
                      }
                    }
                    """.formatted(id, name);
        }

        @Test
        @Order(40)
        public void updateProfilerDelegatesAndReturnsResult() {
            var id = UUID.randomUUID();
            var updated = new Profiler();
            updated.setId(id);
            updated.setName("renamed");
            when(profilerService.updateProfiler(eq(id), any())).thenReturn(updated);

            RestAssuredMockMvc.given()
                .contentType("application/json")
                .accept("application/json")
                .body(profilerBody(id, "renamed"))
            .when()
                .put(basePath + "/" + id)
            .then()
                .statusCode(200)
                .body("name", equalTo("renamed"));
        }

        @Test
        @Order(50)
        public void updateProfilerUsesPathId() {
            var pathId = UUID.randomUUID();
            var bodyId = UUID.randomUUID();
            when(profilerService.updateProfiler(any(), any())).thenReturn(new Profiler());

            RestAssuredMockMvc.given()
                .contentType("application/json")
                .body(profilerBody(bodyId, "x"))
            .when()
                .put(basePath + "/" + pathId)
            .then()
                .statusCode(200);

            verify(profilerService).updateProfiler(eq(pathId), any());
        }

        @Test
        @Order(60)
        public void updateUnknownProfilerReturns404() {
            var id = UUID.randomUUID();
            when(profilerService.updateProfiler(eq(id), any()))
                    .thenThrow(new ProfilerNotFoundException(id));

            RestAssuredMockMvc.given()
                .contentType("application/json")
                .body(profilerBody(id, "x"))
            .when()
                .put(basePath + "/" + id)
            .then()
                .statusCode(404);
        }
    }
}
