package org.eclipse.slm.ansible_service.service.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpServer;
import feign.Request;
import feign.Response;
import feign.Retryer;
import org.eclipse.slm.ansible_service.api.model.AnsibleActionDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobDTO;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobErrorCode;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobStatus;
import org.eclipse.slm.ansible_service.api.model.AnsibleJobTargetDTO;
import org.eclipse.slm.ansible_service.api.model.JobCorrelation;
import org.eclipse.slm.common.restclient.feign.FeignResponseException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.autoconfigure.http.HttpMessageConverters;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnsibleJobSubmitterTest {

    private static final String USER_TOKEN = "secret-token";
    private static final String SERVICE_TOKEN = "svc-secret-token";
    private static final UUID RESOURCE_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID JOB_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final AnsibleActionDTO ACTION = new AnsibleActionDTO("https://git.example/repo.git", "main",
            "install.yml", null, Set.of("ssh"), List.of(), null, false, null, null);
    private static final JobCorrelation CORRELATION = new JobCorrelation("CAPABILITY_JOB", "cj-1");

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final LoadBalancerClient loadBalancer = mock(LoadBalancerClient.class);
    private final List<Captured> requests = new CopyOnWriteArrayList<>();

    private HttpServer server;
    private volatile int responseStatus;
    private volatile String responseContentType;
    private volatile String responseBody;
    private volatile Map<String, String> responseHeaders = Map.of();

    private record Captured(String method, String path, Map<String, List<String>> headers, String body) {
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            var headers = new HashMap<String, List<String>>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), List.copyOf(v)));
            requests.add(new Captured(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), headers, body));
            responseHeaders.forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
            if (responseBody == null) {
                exchange.sendResponseHeaders(responseStatus, -1);
            } else {
                var bytes = responseBody.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", responseContentType);
                exchange.sendResponseHeaders(responseStatus, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
        var instance = mock(ServiceInstance.class);
        when(instance.getUri()).thenReturn(URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
        when(instance.getMetadata()).thenReturn(Map.of("contextPath", "/ansible-service"));
        when(loadBalancer.choose("ansible-service")).thenReturn(instance);
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private AnsibleJobSubmitter submitter(Supplier<String> serviceTokenSupplier) {
        var converter = new MappingJackson2HttpMessageConverter(objectMapper);
        var converters = new HttpMessageConverters(false, List.of(converter));
        return new AnsibleJobSubmitter(new AnsibleServiceClientFactory(loadBalancer, () -> converters),
                serviceTokenSupplier);
    }

    private AnsibleJobSubmitter submitter() {
        return submitter(() -> SERVICE_TOKEN);
    }

    private void respond(int status, String contentType, String body) {
        this.responseStatus = status;
        this.responseContentType = contentType;
        this.responseBody = body;
    }

    private void respondJob() throws IOException {
        var job = new AnsibleJobDTO(JOB_ID, "user", AnsibleJobStatus.PENDING, null, null, CORRELATION,
                List.of(RESOURCE_ID), null, "https://git.example/repo.git", "main", "install.yml", "img", Instant.parse("2026-10-16T10:00:00Z"),
                null, null, null, null);
        respond(201, "application/json", objectMapper.writeValueAsString(job));
    }

    private AnsibleJobDTO submitDefault(AnsibleJobSubmitter submitter) {
        return submitter.submit(USER_TOKEN, ACTION, RESOURCE_ID, null, Map.of("service_id", "s1"),
                Map.of("password", "pw"), CORRELATION);
    }

    // ---------------------------------------------------------------- success

    @Test
    void successReturnsJobAndSendsUserAndServiceAuthorization() throws IOException {
        respondJob();

        var job = submitDefault(submitter());

        assertThat(job.id()).isEqualTo(JOB_ID);
        assertThat(job.correlation()).isEqualTo(CORRELATION);
        assertThat(requests).hasSize(1);
        var request = requests.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/ansible-service/jobs");
        assertThat(request.headers().get("authorization")).containsExactly("Bearer " + USER_TOKEN);
        assertThat(request.headers().get("x-slm-service-authorization")).containsExactly("Bearer " + SERVICE_TOKEN);

        JsonNode body = objectMapper.readTree(request.body());
        assertThat(body.get("targets").get(0).get("resourceId").asText()).isEqualTo(RESOURCE_ID.toString());
        assertThat(body.get("action").get("playbook").asText()).isEqualTo("install.yml");
        assertThat(body.get("vars").get("service_id").asText()).isEqualTo("s1");
        assertThat(body.get("secretVars").get("password").asText()).isEqualTo("pw");
        assertThat(body.get("correlation").get("type").asText()).isEqualTo("CAPABILITY_JOB");
        assertThat(body.get("correlation").get("id").asText()).isEqualTo("cj-1");
    }

    @Test
    void secretOutputPathIsSentWhenGivenAndOmittedOtherwise() throws IOException {
        respondJob();
        submitter().submit(USER_TOKEN, ACTION, RESOURCE_ID, null, null, null, CORRELATION, "resources/c1");
        submitter().submit(USER_TOKEN, ACTION, RESOURCE_ID, null, null, null, CORRELATION);

        assertThat(objectMapper.readTree(requests.get(0).body()).get("secretOutputPath").asText())
                .isEqualTo("resources/c1");
        var without = objectMapper.readTree(requests.get(1).body()).get("secretOutputPath");
        assertThat(without == null || without.isNull()).isTrue();
    }

    @Test
    void severalTargetsAreSentWithTheirGroups() throws IOException {
        respondJob();
        var other = UUID.randomUUID();
        submitter().submitToTargets(USER_TOKEN, ACTION, List.of(AnsibleJobTargetDTO.of(RESOURCE_ID, "k3s_server"),
                AnsibleJobTargetDTO.of(other)), null, null, null, CORRELATION, null);

        var targets = objectMapper.readTree(requests.get(0).body()).get("targets");
        assertThat(targets).hasSize(2);
        assertThat(targets.get(0).get("resourceId").asText()).isEqualTo(RESOURCE_ID.toString());
        assertThat(targets.get(0).get("groups").get(0).asText()).isEqualTo("k3s_server");
        assertThat(targets.get(1).get("resourceId").asText()).isEqualTo(other.toString());
    }

    @Test
    void userTokenWithBearerPrefixIsNotPrefixedTwice() throws IOException {
        respondJob();

        submitter().submit("Bearer " + USER_TOKEN, ACTION, RESOURCE_ID, null, null, null, CORRELATION);

        assertThat(requests.get(0).headers().get("authorization")).containsExactly("Bearer " + USER_TOKEN);
    }

    @Test
    void nullVarsAndSecretVarsAreSentAsEmptyMaps() throws IOException {
        respondJob();

        submitter().submit(USER_TOKEN, ACTION, null, "svc-a", null, null, CORRELATION);

        JsonNode body = objectMapper.readTree(requests.get(0).body());
        assertThat(body.get("vars").isObject()).isTrue();
        assertThat(body.get("vars").size()).isZero();
        assertThat(body.get("secretVars").isObject()).isTrue();
        assertThat(body.get("secretVars").size()).isZero();
        assertThat(body.get("serviceName").asText()).isEqualTo("svc-a");
    }

    @Test
    void successWithoutBodyIsRejected() {
        respond(201, null, null);

        var e = catchThrowableOfType(() -> submitDefault(submitter()), AnsibleJobRejectedException.class);

        assertThat(e.getHttpStatus()).isEqualTo(201);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR);
        assertThat(e.isOutcomeUnknown()).isTrue();
        assertNoSecrets(e);
    }

    @Test
    void undecodableSuccessIsOutcomeUnknown() {
        respond(202, "application/json", "{not json Bearer " + USER_TOKEN);

        var e = catchThrowableOfType(() -> submitDefault(submitter()), AnsibleJobRejectedException.class);

        assertThat(e.getHttpStatus()).isEqualTo(202);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INTERNAL_ERROR);
        assertThat(e.isOutcomeUnknown()).isTrue();
        assertThat(requests).hasSize(1);
        assertNoSecrets(e);
    }

    // ---------------------------------------------------------------- error mapping

    static Stream<Arguments> problemDetailErrors() {
        return Stream.of(
                Arguments.of(400, "INVALID_REQUEST", AnsibleJobErrorCode.INVALID_REQUEST),
                Arguments.of(403, "SECRET_ACCESS_DENIED", AnsibleJobErrorCode.SECRET_ACCESS_DENIED),
                Arguments.of(403, "AUTHORIZATION_FAILED", AnsibleJobErrorCode.AUTHORIZATION_FAILED),
                Arguments.of(404, "RESOURCE_NOT_FOUND", AnsibleJobErrorCode.RESOURCE_NOT_FOUND),
                Arguments.of(400, "TOKEN_ACCESS_NOT_SUPPORTED", AnsibleJobErrorCode.TOKEN_ACCESS_NOT_SUPPORTED),
                Arguments.of(503, "DEPENDENCY_UNAVAILABLE", AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE),
                Arguments.of(500, "INTERNAL_ERROR", AnsibleJobErrorCode.INTERNAL_ERROR),
                // unknown / missing code in the problem detail -> derived from the status
                Arguments.of(404, "SOMETHING_NEW", AnsibleJobErrorCode.RESOURCE_NOT_FOUND),
                Arguments.of(500, null, AnsibleJobErrorCode.INTERNAL_ERROR));
    }

    @ParameterizedTest
    @MethodSource("problemDetailErrors")
    void problemDetailErrorIsMapped(int status, String errorCode, AnsibleJobErrorCode expected) {
        var problem = "{\"type\":\"about:blank\",\"title\":\"x\",\"status\":" + status
                + ",\"detail\":\"Bearer " + USER_TOKEN + " leaked\""
                + (errorCode == null ? "" : ",\"errorCode\":\"" + errorCode + "\"") + "}";
        respond(status, "application/problem+json", problem);
        if (status == 503) {
            responseHeaders = Map.of("Retry-After", "30");
        }

        var e = catchThrowableOfType(() -> submitDefault(submitter()), AnsibleJobRejectedException.class);

        assertThat(e.getHttpStatus()).isEqualTo(status);
        assertThat(e.getErrorCode()).isEqualTo(expected);
        assertThat(e.getMessage()).isEqualTo("Ansible service rejected the job (HTTP " + status + ", " + expected + ")");
        assertThat(e.isOutcomeUnknown()).isFalse();
        assertThat(requests).hasSize(1);
        assertNoSecrets(e);
    }

    static Stream<Arguments> statusOnlyErrors() {
        return Stream.of(
                Arguments.of(400, AnsibleJobErrorCode.INVALID_REQUEST),
                Arguments.of(403, AnsibleJobErrorCode.AUTHORIZATION_FAILED),
                Arguments.of(404, AnsibleJobErrorCode.RESOURCE_NOT_FOUND),
                Arguments.of(500, AnsibleJobErrorCode.INTERNAL_ERROR),
                Arguments.of(502, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE),
                Arguments.of(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE),
                Arguments.of(409, null));
    }

    @ParameterizedTest
    @MethodSource("statusOnlyErrors")
    void errorWithoutBodyIsMappedByStatus(int status, AnsibleJobErrorCode expected) {
        respond(status, null, null);

        var e = catchThrowableOfType(() -> submitDefault(submitter()), AnsibleJobRejectedException.class);

        assertThat(e.getHttpStatus()).isEqualTo(status);
        assertThat(e.getErrorCode()).isEqualTo(expected);
        assertThat(e.isOutcomeUnknown()).isFalse();
        assertNoSecrets(e);
    }

    @Test
    void unauthorizedWithChallengeIsAuthorizationFailed() {
        respond(401, null, null);
        responseHeaders = Map.of("WWW-Authenticate", "Bearer error=\"invalid_token\"");

        var e = catchThrowableOfType(() -> submitDefault(submitter()), AnsibleJobRejectedException.class);

        assertThat(e.getHttpStatus()).isEqualTo(401);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.AUTHORIZATION_FAILED);
        assertNoSecrets(e);
    }

    @Test
    void errorWithNonJsonBodyIsMappedByStatus() {
        respond(404, "text/html", "<html>Bearer " + USER_TOKEN + "</html>");

        var e = catchThrowableOfType(() -> submitDefault(submitter()), AnsibleJobRejectedException.class);

        assertThat(e.getHttpStatus()).isEqualTo(404);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.RESOURCE_NOT_FOUND);
        assertNoSecrets(e);
    }

    @Test
    void errorWithNonTextualErrorCodeIsMappedByStatus() {
        respond(400, "application/problem+json", "{\"status\":400,\"errorCode\":{\"x\":1}}");

        var e = catchThrowableOfType(() -> submitDefault(submitter()), AnsibleJobRejectedException.class);

        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.INVALID_REQUEST);
    }

    // ---------------------------------------------------------------- no token leak (mocked Feign exception)

    @Test
    void feignExceptionContainingTokensIsSanitized() {
        var factory = mock(AnsibleServiceClientFactory.class);
        var client = mock(AnsibleServiceClient.class);
        var jobs = mock(AnsibleJobsApiClient.class);
        when(factory.create(anyString(), any())).thenReturn(client);
        when(client.jobs()).thenReturn(jobs);
        var request = Request.create(Request.HttpMethod.POST, "http://ansible/ansible-service/jobs",
                Map.<String, Collection<String>>of("Authorization", List.of("Bearer " + USER_TOKEN),
                        "X-Slm-Service-Authorization", List.of("Bearer " + SERVICE_TOKEN)),
                "{}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8, null);
        var response = Response.builder().status(404).reason("Not Found").request(request)
                .headers(Map.of()).build();
        var body = "{\"status\":404,\"errorCode\":\"RESOURCE_NOT_FOUND\",\"detail\":\"Bearer " + USER_TOKEN + "\"}";
        var feignException = new FeignResponseException("AnsibleJobsApiClient#createJob", response, body);
        assertThat(feignException.getMessage()).contains(USER_TOKEN); // precondition: the raw exception leaks
        when(jobs.createJob(any(), any())).thenThrow(feignException);

        var submitter = new AnsibleJobSubmitter(factory, () -> SERVICE_TOKEN);
        var e = catchThrowableOfType(() -> submitDefault(submitter), AnsibleJobRejectedException.class);

        assertThat(e.getHttpStatus()).isEqualTo(404);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.RESOURCE_NOT_FOUND);
        assertThat(e.getMessage()).isEqualTo("Ansible service rejected the job (HTTP 404, RESOURCE_NOT_FOUND)");
        assertThat(e.getCause()).isNull();
        assertNoSecrets(e);
    }

    // ---------------------------------------------------------------- unreachable

    @Test
    void unreachableServiceIsDependencyUnavailable() {
        server.stop(0);
        server = null;

        var e = catchThrowableOfType(() -> submitDefault(submitter()), AnsibleJobRejectedException.class);

        assertThat(e.getHttpStatus()).isEqualTo(503);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        assertThat(e.isOutcomeUnknown()).as("connection refused: nothing was sent").isFalse();
        assertNoSecrets(e);
    }

    @Test
    void noServiceInstanceIsDependencyUnavailable() {
        when(loadBalancer.choose("ansible-service")).thenReturn(null);

        var e = catchThrowableOfType(() -> submitDefault(submitter()), AnsibleJobRejectedException.class);

        assertThat(e.getHttpStatus()).isEqualTo(503);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        assertThat(e.isOutcomeUnknown()).isFalse();
        assertThat(requests).isEmpty();
    }

    @Test
    void failingServiceTokenSupplierIsDependencyUnavailable() {
        var submitter = submitter(() -> {
            throw new IllegalStateException("Fetching service account token failed (WebClientResponseException)");
        });

        var e = catchThrowableOfType(() -> submitDefault(submitter), AnsibleJobRejectedException.class);

        assertThat(e.getHttpStatus()).isEqualTo(503);
        assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
        assertThat(e.isOutcomeUnknown()).isFalse();
        assertThat(requests).isEmpty();
        assertNoSecrets(e);
    }

    @Test
    void missingUserTokenIsRejectedWithoutCall() {
        assertThatThrownBy(() -> submitter().submit(" ", ACTION, RESOURCE_ID, null, null, null, CORRELATION))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(requests).isEmpty();
    }

    // ---------------------------------------------------------------- timeouts, no retry, unknown outcome

    /** Accepts connections and never answers, or closes them after reading the request. */
    private static final class SilentServer implements AutoCloseable {
        final ServerSocket socket;
        final AtomicInteger connections = new AtomicInteger();
        final List<Socket> open = new CopyOnWriteArrayList<>();

        SilentServer(boolean closeAfterRequest) throws IOException {
            socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            var acceptor = new Thread(() -> {
                while (!socket.isClosed()) {
                    try {
                        var s = socket.accept();
                        connections.incrementAndGet();
                        if (closeAfterRequest) {
                            s.getInputStream().read(new byte[16384]);
                            s.close();
                        } else {
                            open.add(s);
                        }
                    } catch (IOException e) {
                        return;
                    }
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
        }

        @Override
        public void close() throws IOException {
            socket.close();
            for (var s : open) {
                s.close();
            }
        }
    }

    private AnsibleJobSubmitter submitterFor(SilentServer silent, feign.Request.Options options) {
        var instance = mock(ServiceInstance.class);
        when(instance.getUri()).thenReturn(URI.create("http://127.0.0.1:" + silent.socket.getLocalPort()));
        when(instance.getMetadata()).thenReturn(Map.of("contextPath", "/ansible-service"));
        var balancer = mock(LoadBalancerClient.class);
        when(balancer.choose("ansible-service")).thenReturn(instance);
        var converters = new HttpMessageConverters(false, List.of(new MappingJackson2HttpMessageConverter(objectMapper)));
        return new AnsibleJobSubmitter(new AnsibleServiceClientFactory(balancer, () -> converters, options),
                () -> SERVICE_TOKEN);
    }

    @Test
    void jobsClientUsesBoundedTimeoutsAndNeverRetries() {
        assertThat(AnsibleServiceClient.JOBS_OPTIONS.connectTimeoutMillis()).isEqualTo(3_000);
        assertThat(AnsibleServiceClient.JOBS_OPTIONS.readTimeoutMillis()).isEqualTo(60_000);
        assertThat(AnsibleServiceClient.JOBS_RETRYER).isSameAs(Retryer.NEVER_RETRY);
    }

    @Test
    void readTimeoutIsOutcomeUnknownAndTheJobIsNotSentTwice() throws Exception {
        try (var silent = new SilentServer(false)) {
            var submitter = submitterFor(silent, new feign.Request.Options(1, TimeUnit.SECONDS, 1, TimeUnit.SECONDS, true));

            var start = System.nanoTime();
            var e = catchThrowableOfType(() -> submitDefault(submitter), AnsibleJobRejectedException.class);
            var elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            assertThat(e.getHttpStatus()).isEqualTo(503);
            assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
            assertThat(e.isOutcomeUnknown()).isTrue();
            assertThat(elapsedMillis).isBetween(900L, 5000L);
            assertThat(silent.connections).hasValue(1);
            assertNoSecrets(e);
        }
    }

    @Test
    void connectionClosedAfterSendingIsOutcomeUnknownAndNotResent() throws Exception {
        try (var silent = new SilentServer(true)) {
            var submitter = submitterFor(silent, new feign.Request.Options(1, TimeUnit.SECONDS, 1, TimeUnit.SECONDS, true));

            var e = catchThrowableOfType(() -> submitDefault(submitter), AnsibleJobRejectedException.class);

            assertThat(e.isOutcomeUnknown()).isTrue();
            assertThat(e.getErrorCode()).isEqualTo(AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE);
            assertThat(silent.connections).hasValue(1);
        }
    }

    @Test
    void exceptionConstructorsAreBackwardCompatible() {
        var definite = new AnsibleJobRejectedException(404, AnsibleJobErrorCode.RESOURCE_NOT_FOUND);
        assertThat(definite.isOutcomeUnknown()).isFalse();
        assertThat(definite.getMessage()).isEqualTo("Ansible service rejected the job (HTTP 404, RESOURCE_NOT_FOUND)");

        var unknown = new AnsibleJobRejectedException(503, AnsibleJobErrorCode.DEPENDENCY_UNAVAILABLE, true);
        assertThat(unknown.isOutcomeUnknown()).isTrue();
        assertThat(unknown.getMessage())
                .isEqualTo("Outcome of the ansible job submission is unknown (HTTP 503, DEPENDENCY_UNAVAILABLE)");
        assertThat(unknown.getCause()).isNull();
    }

    // ---------------------------------------------------------------- helpers

    /** Walks the whole cause / suppressed chain: neither messages nor toString may contain a token. */
    private static void assertNoSecrets(Throwable e) {
        var seen = new ArrayList<Throwable>();
        var queue = new ArrayList<Throwable>(List.of(e));
        while (!queue.isEmpty()) {
            var t = queue.remove(0);
            if (seen.stream().anyMatch(s -> s == t)) {
                continue;
            }
            seen.add(t);
            assertThat(String.valueOf(t.getMessage())).doesNotContain(USER_TOKEN).doesNotContain("Bearer");
            assertThat(t.toString()).doesNotContain(USER_TOKEN).doesNotContain(SERVICE_TOKEN);
            if (t.getCause() != null) {
                queue.add(t.getCause());
            }
            queue.addAll(List.of(t.getSuppressed()));
        }
    }

    private static String jwtWithIssuer(String issuer) {
        var enc = java.util.Base64.getUrlEncoder().withoutPadding();
        return enc.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + enc.encodeToString(("{\"iss\":\"" + issuer + "\"}").getBytes(StandardCharsets.UTF_8)) + ".sig";
    }

    private AnsibleJobSubmitter submitterPerIssuer(java.util.function.Function<String, Supplier<String>> perIssuer) {
        var converter = new MappingJackson2HttpMessageConverter(objectMapper);
        var converters = new HttpMessageConverters(false, List.of(converter));
        return new AnsibleJobSubmitter(new AnsibleServiceClientFactory(loadBalancer, () -> converters), perIssuer);
    }

    @Test
    void serviceTokenIsTakenFromTheIssuerOfTheUserToken() throws Exception {
        respondJob();
        var asked = new CopyOnWriteArrayList<String>();
        var submitter = submitterPerIssuer(issuer -> {
            asked.add(issuer);
            return () -> "svc-" + issuer;
        });

        submitter.submit(jwtWithIssuer("https://kc/realms/b"), ACTION, RESOURCE_ID, null, null, null, CORRELATION);

        assertThat(asked).containsExactly("https://kc/realms/b");
        assertThat(requests.get(0).headers().get("x-slm-service-authorization"))
                .containsExactly("Bearer svc-https://kc/realms/b");
    }

    @Test
    void unknownIssuerOrNonJwtUserTokenIsRejectedWithoutSendingAndWithoutFallback() throws Exception {
        respondJob();
        var submitter = submitterPerIssuer(issuer -> {
            throw new IllegalStateException("No service account configured for the issuer");
        });

        for (var token : List.of(jwtWithIssuer("https://evil/realms/x"), USER_TOKEN)) {
            var e = catchThrowableOfType(AnsibleJobRejectedException.class,
                    () -> submitter.submit(token, ACTION, RESOURCE_ID, null, null, null, CORRELATION));
            assertThat(e).isNotNull();
            assertThat(e.isOutcomeUnknown()).isFalse();
        }
        assertThat(requests).isEmpty();
    }
}
