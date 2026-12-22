package org.eclipse.slm.resource_management.common.resources.query;

import java.util.List;

/** @param total number of resources of all pages */
public record ResourcePage(List<ResourceQueryItem> items, long total, int page, int size) {
}
