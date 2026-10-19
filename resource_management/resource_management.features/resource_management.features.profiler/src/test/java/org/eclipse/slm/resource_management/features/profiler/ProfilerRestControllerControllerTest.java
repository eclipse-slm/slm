package org.eclipse.slm.resource_management.features.profiler;

import io.restassured.module.mockmvc.RestAssuredMockMvc;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.service.client.AnsibleJobRejectedException;
import org.junit.jupiter.api.*;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import static org.junit.Assert.assertNotNull;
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
    }
}
