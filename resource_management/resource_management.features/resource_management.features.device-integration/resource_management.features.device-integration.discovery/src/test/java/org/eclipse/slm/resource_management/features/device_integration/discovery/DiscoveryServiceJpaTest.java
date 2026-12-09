package org.eclipse.slm.resource_management.features.device_integration.discovery;

import io.grpc.ManagedChannel;
import org.eclipse.slm.resource_management.common.exceptions.ResourceNotFoundException;
import org.eclipse.slm.resource_management.common.resources.BasicResource;
import org.eclipse.slm.resource_management.common.resources.ResourcesManager;
import org.eclipse.slm.resource_management.features.device_integration.common.discovery.driver.DriverInfo;
import org.eclipse.slm.resource_management.features.device_integration.common.discovery.driver.DriverRegistryClient;
import org.eclipse.slm.resource_management.features.device_integration.discovery.driver.DiscoverResponseStreamObserver;
import org.eclipse.slm.resource_management.features.device_integration.discovery.driver.DiscoveryDriverClientFactory;
import org.eclipse.slm.resource_management.features.device_integration.discovery.dto.DiscoveredResourceDTO;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveredResource;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveryJob;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.DiscoveryJobState;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.DiscoveredResourceRepository;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.DiscoveryJobRepository;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.IgnoredDiscoveredResourceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Calendar;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Discovery inbox against the real JPA repositories (MariaDB testcontainer). Runs without a test transaction, so that
 * the service methods use their own transactions like in production.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(DiscoveryService.class)
class DiscoveryServiceJpaTest {

    private static final String DRIVER_A = "driver-a";
    private static final String DRIVER_B = "driver-b";

    @Autowired
    private DiscoveryService discoveryService;

    @Autowired
    private DiscoveryJobRepository discoveryJobRepository;

    @Autowired
    private DiscoveredResourceRepository discoveredResourceRepository;

    @Autowired
    private IgnoredDiscoveredResourceRepository ignoredDiscoveredResourceRepository;

    @MockitoBean
    private DriverRegistryClient driverRegistryClient;

    @MockitoBean
    private DiscoveryDriverClientFactory discoveryDriverClientFactory;

    @MockitoBean
    private DiscoveryEventMessageSender discoveryEventMessageSender;

    @MockitoBean
    private ResourcesManager resourcesManager;

    private final JwtAuthenticationToken token = new JwtAuthenticationToken(Jwt.withTokenValue("token")
            .header("alg", "none")
            .claim("sub", "user")
            .claim("groups", List.of())
            .build());

    private final UUID deviceA = UUID.randomUUID();
    private final UUID deviceB = UUID.randomUUID();

    @BeforeEach
    void setUp() throws Exception {
        discoveredResourceRepository.deleteAll();
        ignoredDiscoveredResourceRepository.deleteAll();
        discoveryJobRepository.deleteAll();
        when(resourcesManager.getResourceByIdOrThrow(any(), any())).thenThrow(new ResourceNotFoundException(UUID.randomUUID()));
    }

    private DiscoveryJob job(String driverId, int minutesAgo, DiscoveryJobState state) {
        var job = new DiscoveryJob(driverId);
        var calendar = Calendar.getInstance();
        calendar.add(Calendar.MINUTE, -minutesAgo);
        job.setStartDate(calendar.getTime());
        job.setState(state);
        return discoveryJobRepository.save(job);
    }

    private DiscoveredResource result(DiscoveryJob job, UUID resourceId, String ip) {
        var result = new DiscoveredResource.Builder()
                .assetId("asset-" + resourceId)
                .resourceId(resourceId)
                .name("device-" + resourceId)
                .ipAddress(ip)
                .build();
        result.setDiscoveryJobId(job.getId());
        return discoveredResourceRepository.save(result);
    }

    private Collection<DiscoveredResourceDTO> inbox(boolean removeDuplicate, boolean onlyLatestJobs, boolean includeIgnored) {
        return discoveryService.getDiscoveredResources(token, removeDuplicate, onlyLatestJobs, includeIgnored, false);
    }

    @Test
    void inboxListsTheResultsOfAllJobsWithResultIds() {
        var job1 = job(DRIVER_A, 10, DiscoveryJobState.COMPLETED);
        var job2 = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        var r1 = result(job1, deviceA, "10.0.0.1");
        var r2 = result(job2, deviceA, "10.0.0.2");

        var inbox = inbox(false, false, false);

        assertThat(inbox).extracting(DiscoveredResourceDTO::getResultId)
                .containsExactly(r2.getResultId().toString(), r1.getResultId().toString());
        assertThat(inbox).extracting(DiscoveredResourceDTO::getId).containsOnly("asset-" + deviceA);
        assertThat(inbox).extracting(DiscoveredResourceDTO::getDiscoveryJobId).containsExactly(job2.getId(), job1.getId());
    }

    @Test
    void removeDuplicatesKeepsTheResultOfTheNewestJob() {
        var older = job(DRIVER_A, 10, DiscoveryJobState.COMPLETED);
        var newer = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        var oldest = job(DRIVER_A, 20, DiscoveryJobState.COMPLETED);
        result(older, deviceA, "10.0.0.1");
        var newest = result(newer, deviceA, "10.0.0.2");
        result(oldest, deviceA, "10.0.0.3");

        var inbox = inbox(true, false, false);

        assertThat(inbox).singleElement().satisfies(dto -> {
            assertThat(dto.getResultId()).isEqualTo(newest.getResultId().toString());
            assertThat(dto.getIpAddress()).isEqualTo("10.0.0.2");
        });
    }

    @Test
    void onlyLatestJobsUsesTheLatestCompletedJobOfEachDriver() {
        var completedA = job(DRIVER_A, 10, DiscoveryJobState.COMPLETED);
        job(DRIVER_A, 1, DiscoveryJobState.IN_PROGRESS);
        job(DRIVER_A, 2, DiscoveryJobState.FAILED);
        var olderA = job(DRIVER_A, 20, DiscoveryJobState.COMPLETED);
        var completedB = job(DRIVER_B, 30, DiscoveryJobState.COMPLETED);
        var rA = result(completedA, deviceA, "10.0.0.1");
        result(olderA, deviceA, "10.0.0.9");
        var rB = result(completedB, deviceB, "10.0.1.1");

        var inbox = inbox(false, true, false);

        assertThat(inbox).extracting(DiscoveredResourceDTO::getResultId)
                .containsExactlyInAnyOrder(rA.getResultId().toString(), rB.getResultId().toString());
    }

    @Test
    void deleteSingleResultKeepsTheJobAndOtherResults() {
        var job = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        var rA = result(job, deviceA, "10.0.0.1");
        var rB = result(job, deviceB, "10.0.0.2");

        var deleted = discoveryService.deleteDiscoveredResources(List.of(rA.getResultId().toString()), true);

        assertThat(deleted).isEqualTo(1);
        assertThat(discoveryJobRepository.existsById(job.getId())).isTrue();
        assertThat(inbox(false, false, false)).extracting(DiscoveredResourceDTO::getResultId)
                .containsExactly(rB.getResultId().toString());
    }

    @Test
    void deleteAllOccurrencesRemovesTheDeviceFromAllJobs() throws Exception {
        var job1 = job(DRIVER_A, 10, DiscoveryJobState.COMPLETED);
        var job2 = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        result(job1, deviceA, "10.0.0.1");
        var latestA = result(job2, deviceA, "10.0.0.1");
        var rB = result(job2, deviceB, "10.0.0.2");

        // The de-duplicated inbox shows only the newest result of device A, deleting it must not bring up the older one
        var deleted = discoveryService.deleteDiscoveredResources(List.of(latestA.getResultId().toString()), true);

        assertThat(deleted).isEqualTo(2);
        assertThat(inbox(true, false, false)).extracting(DiscoveredResourceDTO::getResultId)
                .containsExactly(rB.getResultId().toString());
        assertThat(discoveryService.getDiscoveryJob(job1.getId()).getDiscoveryResult()).isEmpty();
    }

    @Test
    void deleteOnlyGivenResultKeepsOtherOccurrences() {
        var job1 = job(DRIVER_A, 10, DiscoveryJobState.COMPLETED);
        var job2 = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        var older = result(job1, deviceA, "10.0.0.1");
        var newer = result(job2, deviceA, "10.0.0.1");

        var deleted = discoveryService.deleteDiscoveredResources(List.of(newer.getResultId().toString()), false);

        assertThat(deleted).isEqualTo(1);
        assertThat(inbox(false, false, false)).extracting(DiscoveredResourceDTO::getResultId)
                .containsExactly(older.getResultId().toString());
    }

    @Test
    void deleteSkipsUnknownAndMalformedResultIds() {
        var job = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        result(job, deviceA, "10.0.0.1");

        var deleted = discoveryService.deleteDiscoveredResources(
                List.of(UUID.randomUUID().toString(), "not-a-uuid", job.getId() + ":" + deviceA), true);

        assertThat(deleted).isZero();
        assertThat(inbox(false, false, false)).hasSize(1);
    }

    @Test
    void ignoreAppliesToTheDeviceInAllJobsAndLaterJobs() throws Exception {
        var job1 = job(DRIVER_A, 10, DiscoveryJobState.COMPLETED);
        var rA = result(job1, deviceA, "10.0.0.1");
        result(job1, deviceB, "10.0.0.2");

        discoveryService.ignore(List.of(rA.getResultId().toString()), true);
        var job2 = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        result(job2, deviceA, "10.0.0.1");

        assertThat(inbox(false, false, false)).extracting(DiscoveredResourceDTO::getResourceId).containsOnly(deviceB);
        assertThat(inbox(false, false, true)).filteredOn(DiscoveredResourceDTO::isIgnored)
                .extracting(DiscoveredResourceDTO::getResourceId).containsExactly(deviceA, deviceA);

        discoveryService.ignore(List.of(rA.getResultId().toString()), false);
        assertThat(inbox(false, false, false)).hasSize(3);
    }

    @Test
    void ignoreTwiceAndUnignoreTwiceIsHarmless() throws Exception {
        var job = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        var rA = result(job, deviceA, "10.0.0.1");

        discoveryService.ignore(List.of(rA.getResultId().toString()), true);
        discoveryService.ignore(List.of(rA.getResultId().toString()), true);
        assertThat(ignoredDiscoveredResourceRepository.count()).isEqualTo(1);

        discoveryService.ignore(List.of(rA.getResultId().toString()), false);
        discoveryService.ignore(List.of(rA.getResultId().toString()), false);
        assertThat(ignoredDiscoveredResourceRepository.count()).isZero();
    }

    @Test
    void ignoreSkipsUnknownAndMalformedResultIds() {
        var job = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        var rA = result(job, deviceA, "10.0.0.1");

        var count = discoveryService.ignore(List.of(UUID.randomUUID().toString(), "garbage", rA.getResultId().toString()), true);

        assertThat(count).isEqualTo(1);
        assertThat(ignoredDiscoveredResourceRepository.findAll()).extracting(r -> r.getResourceId()).containsExactly(deviceA);
    }

    @Test
    void ignoreSeveralResultsAtOnceAndShowThemAgain() {
        var job1 = job(DRIVER_A, 10, DiscoveryJobState.COMPLETED);
        var job2 = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        var rA1 = result(job1, deviceA, "10.0.0.1");
        var rA2 = result(job2, deviceA, "10.0.0.1");
        var rB = result(job2, deviceB, "10.0.0.2");

        // Two results of the same device count as one device
        var count = discoveryService.ignore(List.of(rA1.getResultId().toString(), rA2.getResultId().toString(),
                rB.getResultId().toString()), true);

        assertThat(count).isEqualTo(2);
        assertThat(inbox(false, false, false)).isEmpty();

        discoveryService.ignore(List.of(rA2.getResultId().toString(), rB.getResultId().toString()), false);
        assertThat(inbox(false, false, false)).hasSize(3);
    }

    @Test
    void ignoredDeviceStaysIgnoredAfterItsResultsWereDeleted() throws Exception {
        var job1 = job(DRIVER_A, 10, DiscoveryJobState.COMPLETED);
        var rA = result(job1, deviceA, "10.0.0.1");
        discoveryService.ignore(List.of(rA.getResultId().toString()), true);
        discoveryService.deleteDiscoveredResources(List.of(rA.getResultId().toString()), true);

        var job2 = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        result(job2, deviceA, "10.0.0.1");

        assertThat(inbox(false, false, false)).isEmpty();
        assertThat(inbox(false, false, true)).hasSize(1);
    }

    @Test
    void onboardedDevicesAreHiddenUnlessRequested() throws Exception {
        var job = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        result(job, deviceA, "10.0.0.1");
        result(job, deviceB, "10.0.0.2");
        doReturn(mock(BasicResource.class)).when(resourcesManager).getResourceByIdOrThrow(eq(deviceA), any());

        assertThat(inbox(false, false, false)).extracting(DiscoveredResourceDTO::getResourceId).containsExactly(deviceB);
        assertThat(discoveryService.getDiscoveredResources(token, false, false, false, true))
                .filteredOn(DiscoveredResourceDTO::isOnboarded)
                .extracting(DiscoveredResourceDTO::getResourceId).containsExactly(deviceA);
    }

    @Test
    void deleteJobDeletesItsResults() throws Exception {
        var job1 = job(DRIVER_A, 10, DiscoveryJobState.COMPLETED);
        var job2 = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        result(job1, deviceA, "10.0.0.1");
        var kept = result(job2, deviceB, "10.0.0.2");

        discoveryService.deleteDiscoveryJob(job1.getId());

        assertThat(discoveryJobRepository.existsById(job1.getId())).isFalse();
        assertThat(discoveredResourceRepository.findAll()).extracting(DiscoveredResource::getResultId)
                .containsExactly(kept.getResultId());
    }

    @Test
    void jobsContainTheirResults() {
        var job = job(DRIVER_A, 5, DiscoveryJobState.COMPLETED);
        result(job, deviceA, "10.0.0.1");
        result(job, deviceB, "10.0.0.2");
        job(DRIVER_B, 5, DiscoveryJobState.IN_PROGRESS);

        var jobs = discoveryService.getDiscoveryJobs();

        assertThat(jobs).hasSize(2);
        assertThat(jobs).filteredOn(dto -> dto.getId().equals(job.getId())).singleElement()
                .satisfies(dto -> assertThat(dto.getDiscoveryResult()).extracting(DiscoveredResourceDTO::getResourceId)
                        .containsExactlyInAnyOrder(deviceA, deviceB));
    }

    //region Response observer
    private DiscoverResponseStreamObserver observer() {
        var driverInfo = new DriverInfo();
        driverInfo.setInstanceId(DRIVER_A);
        return new DiscoverResponseStreamObserver(driverInfo, discoveryJobRepository, discoveredResourceRepository,
                mock(ManagedChannel.class));
    }

    @SuppressWarnings("unchecked")
    private static void addResult(DiscoverResponseStreamObserver observer, UUID resourceId) {
        var results = (List<DiscoveredResource>) ReflectionTestUtils.getField(observer, "discoveredResources");
        results.add(new DiscoveredResource.Builder().assetId("asset").resourceId(resourceId).build());
    }

    @Test
    void observerStoresTheResultsWhenTheDriverHasFinished() {
        var observer = observer();
        var jobId = observer.getDiscoveryJob().getId();
        assertThat(discoveryJobRepository.findById(jobId)).get()
                .extracting(DiscoveryJob::getState).isEqualTo(DiscoveryJobState.IN_PROGRESS);

        addResult(observer, deviceA);
        addResult(observer, deviceB);
        observer.onCompleted();

        assertThat(discoveryJobRepository.findById(jobId)).get().satisfies(job -> {
            assertThat(job.getState()).isEqualTo(DiscoveryJobState.COMPLETED);
            assertThat(job.getFinishDate()).isNotNull();
        });
        assertThat(discoveredResourceRepository.findByDiscoveryJobId(jobId)).extracting(DiscoveredResource::getResourceId)
                .containsExactlyInAnyOrder(deviceA, deviceB);
    }

    @Test
    void observerDropsTheResultsOfAJobDeletedWhileRunning() throws Exception {
        var observer = observer();
        var jobId = observer.getDiscoveryJob().getId();
        discoveryService.deleteDiscoveryJob(jobId);

        addResult(observer, deviceA);
        observer.onCompleted();

        assertThat(discoveryJobRepository.existsById(jobId)).isFalse();
        assertThat(discoveredResourceRepository.count()).isZero();
    }

    @Test
    void observerDoesNotRecreateAFailedJobDeletedWhileRunning() throws Exception {
        var observer = observer();
        var jobId = observer.getDiscoveryJob().getId();
        discoveryService.deleteDiscoveryJob(jobId);

        observer.onError(new RuntimeException("driver gone"));

        assertThat(discoveryJobRepository.existsById(jobId)).isFalse();
    }
    //endregion
}
