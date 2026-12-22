package org.eclipse.slm.resource_management.common.resources.query;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.resource_management.common.resources.ResourcesRestApiConfig;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Search and mass changes for lists with thousands of resources; {@code GET /resources} returns all at once. */
@RestController
@RequestMapping(ResourcesRestApiConfig.BASE_PATH)
@Tag(name = ResourcesRestApiConfig.TAG)
public class ResourceQueryRestController {

    private static final String Q = "Text in hostname, IP address, product or manufacturer";
    private static final String LOCATION = "The location or one below it";
    private static final String FILTER = "Filters of extensions, each as key:value; the keys and values are the ones of the facets";

    private final ResourceQueryService resourceQueryService;

    public ResourceQueryRestController(ResourceQueryService resourceQueryService) {
        this.resourceQueryService = resourceQueryService;
    }

    private static UserContext currentUserContext() {
        return UserContext.fromJwt((JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication());
    }

    private static Map<String, String> extensions(List<String> filters) {
        var extensions = new HashMap<String, String>();
        for (var filter : filters == null ? List.<String>of() : filters) {
            var parts = filter.split(":", 2);
            if (parts.length != 2 || extensions.put(parts[0], parts[1]) != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "filter must be key:value, each key at most once");
            }
        }
        return extensions;
    }

    @GetMapping("/query")
    @Operation(summary = "Get one page of the resources that match a filter")
    public ResponseEntity<ResourcePage> queryResources(
            @Parameter(description = Q) @RequestParam(name = "q", required = false) String q,
            @Parameter(description = LOCATION) @RequestParam(name = "locationId", required = false) UUID locationId,
            @RequestParam(name = "product", required = false) String product,
            @RequestParam(name = "manufacturer", required = false) String manufacturer,
            @RequestParam(name = "capabilityId", required = false) UUID capabilityId,
            @RequestParam(name = "state", required = false) ResourceState state,
            @Parameter(description = FILTER) @RequestParam(name = "filter", required = false) List<String> filters,
            @Parameter(description = "hostname, ip, product, firmwareVersion, location or the sort key of an extension")
            @RequestParam(name = "sort", defaultValue = "hostname") String sort,
            @RequestParam(name = "direction", defaultValue = "asc") SortDirection direction,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @Parameter(description = "At most " + ResourceQueryService.MAX_PAGE_SIZE)
            @RequestParam(name = "size", defaultValue = "50") int size
    ) {
        return ResponseEntity.ok(this.resourceQueryService.query(
                new ResourceFilter(q, locationId, product, manufacturer, capabilityId, state, extensions(filters)),
                sort, direction, page, size, currentUserContext()));
    }

    @GetMapping("/query/facets")
    @Operation(summary = "Get the number of resources per filter value",
            description = "Each facet is counted with all filters except its own.")
    public ResponseEntity<ResourceFacets> getResourceFacets(
            @Parameter(description = Q) @RequestParam(name = "q", required = false) String q,
            @Parameter(description = LOCATION) @RequestParam(name = "locationId", required = false) UUID locationId,
            @RequestParam(name = "product", required = false) String product,
            @RequestParam(name = "manufacturer", required = false) String manufacturer,
            @RequestParam(name = "capabilityId", required = false) UUID capabilityId,
            @RequestParam(name = "state", required = false) ResourceState state,
            @Parameter(description = FILTER) @RequestParam(name = "filter", required = false) List<String> filters
    ) {
        return ResponseEntity.ok(this.resourceQueryService.facets(
                new ResourceFilter(q, locationId, product, manufacturer, capabilityId, state, extensions(filters)), currentUserContext()));
    }

    @GetMapping("/query/ids")
    @Operation(summary = "Get the ids of all resources that match a filter",
            description = "At most " + ResourceQueryService.MAX_IDS + " ids.")
    public ResponseEntity<ResourceIds> getResourceIds(
            @Parameter(description = Q) @RequestParam(name = "q", required = false) String q,
            @Parameter(description = LOCATION) @RequestParam(name = "locationId", required = false) UUID locationId,
            @RequestParam(name = "product", required = false) String product,
            @RequestParam(name = "manufacturer", required = false) String manufacturer,
            @RequestParam(name = "capabilityId", required = false) UUID capabilityId,
            @RequestParam(name = "state", required = false) ResourceState state,
            @Parameter(description = FILTER) @RequestParam(name = "filter", required = false) List<String> filters
    ) {
        return ResponseEntity.ok(this.resourceQueryService.ids(
                new ResourceFilter(q, locationId, product, manufacturer, capabilityId, state, extensions(filters)), currentUserContext()));
    }

    @PostMapping("/lookup")
    @Operation(summary = "Get hostname and IP address of the given resources",
            description = "Resources that do not exist or are not accessible are left out. At most "
                    + ResourceLookupRequest.MAX_IDS + " ids.")
    public ResponseEntity<List<ResourceLookupItem>> lookupResources(@RequestBody ResourceLookupRequest request) {
        return ResponseEntity.ok(this.resourceQueryService.lookup(request.ids(), currentUserContext()));
    }

    @GetMapping("/summary")
    @Operation(summary = "Get the numbers of all accessible resources, per location and per available update")
    public ResponseEntity<ResourceSummary> getResourceSummary() {
        return ResponseEntity.ok(this.resourceQueryService.summary(currentUserContext()));
    }

    @PutMapping("/bulk/location")
    @Operation(summary = "Set or remove the location of many resources",
            description = "For the resources with the given ids or the ones that match the filter when the request "
                    + "arrives. Without locationId the location is removed.")
    public ResponseEntity<BulkResult> setLocationOfResources(@RequestBody BulkLocationRequest request) {
        return ResponseEntity.ok(this.resourceQueryService.setLocation(request, currentUserContext()));
    }
}
