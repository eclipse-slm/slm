package org.eclipse.slm.service_management.features.service_rollouts.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** One page of rollouts, newest first. */
public class ServiceRolloutPage {

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private List<ServiceRollout> items;

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Page number, starting at 0")
    private int page;

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
    private int size;

    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Number of rollouts on all pages")
    private long totalElements;

    public ServiceRolloutPage() {
    }

    public ServiceRolloutPage(List<ServiceRollout> items, int page, int size, long totalElements) {
        this.items = items;
        this.page = page;
        this.size = size;
        this.totalElements = totalElements;
    }

    public List<ServiceRollout> getItems() { return items; }
    public void setItems(List<ServiceRollout> items) { this.items = items; }
    public int getPage() { return page; }
    public void setPage(int page) { this.page = page; }
    public int getSize() { return size; }
    public void setSize(int size) { this.size = size; }
    public long getTotalElements() { return totalElements; }
    public void setTotalElements(long totalElements) { this.totalElements = totalElements; }
}
