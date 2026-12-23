package org.eclipse.slm.resource_management.features.device_integration.discovery.driver;

import com.google.protobuf.ByteString;
import org.eclipse.slm.resource_management.features.device_integration.common.discovery.driver.DriverInfo;
import org.eclipse.slm.resource_management.features.device_integration.discovery.model.*;
import org.eclipse.slm.resource_management.features.device_integration.common.discovery.driver.AbstractDriverClient;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.DiscoveredResourceRepository;
import org.eclipse.slm.resource_management.features.device_integration.discovery.persistence.DiscoveryJobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import siemens.common.filters.v1.CommonFilters;
import siemens.common.types.v1.CommonVariant;

public class DiscoveryDriverClient extends AbstractDriverClient {

    private final static Logger LOG = LoggerFactory.getLogger(DiscoveryDriverClient.class);

    private final DiscoveryJobRepository discoveryJobRepository;

    private final DiscoveredResourceRepository discoveredResourceRepository;

    public DiscoveryDriverClient(DriverInfo driverInfo, DiscoveryJobRepository discoveryJobRepository,
                                 DiscoveredResourceRepository discoveredResourceRepository) {
        super(driverInfo);
        this.discoveryJobRepository = discoveryJobRepository;
        this.discoveredResourceRepository = discoveredResourceRepository;
    }

    public DiscoveryJob discover(DiscoveryJobListener discoveryJobListener, DiscoveryRequest discoveryRequest) {
        var discoverRequestBuilder = siemens.industrialassethub.discover.v1.IahDiscover.DiscoverRequest.newBuilder();

        for (var filterValue : discoveryRequest.getFilterValues().entrySet()) {
            var encodedValue = CommonVariant.Variant.newBuilder().setRawData(ByteString.copyFromUtf8(filterValue.getValue()));
            var filter = CommonFilters.ActiveFilter.newBuilder()
                    .setKey(filterValue.getKey())
                    .setValue(encodedValue)
                    .build();
            discoverRequestBuilder.addFilters(filter);
        }

        for (var filterValue : discoveryRequest.getOptionValues().entrySet()) {
            if (filterValue.getValue() != null) {
                var encodedValue = CommonVariant.Variant.newBuilder().setRawData(ByteString.copyFromUtf8(filterValue.getValue()));
                var option = CommonFilters.ActiveOption.newBuilder()
                        .setKey(filterValue.getKey())
                        .setValue(encodedValue)
                        .build();
                discoverRequestBuilder.addOptions(option);
            }
        }

        var asyncStub = siemens.industrialassethub.discover.v1.DeviceDiscoverApiGrpc.newStub(this.channel);

        var discoverResponseStreamObserver = new DiscoverResponseStreamObserver(this.driverInfo, this.discoveryJobRepository,
                this.discoveredResourceRepository, this.channel);
        discoverResponseStreamObserver.addListener(discoveryJobListener);

        LOG.info("Starting discovery job '{}' for driver '{}'", discoverResponseStreamObserver.getDiscoveryJob().getId(), this.driverInfo);

        // The call is asynchronous: the observer persists the job and its results when the driver has finished. The job
        // must not be saved here again, a fast driver may already have completed it and the state would be reset.
        asyncStub.discoverDevices(discoverRequestBuilder.build(), discoverResponseStreamObserver);

        return discoverResponseStreamObserver.getDiscoveryJob();
    }
}
