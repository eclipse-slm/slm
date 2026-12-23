package org.eclipse.slm.resource_management.common.location;

import org.eclipse.slm.common.restserver.annotations.AuthorizedAsSlmAdmin;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import org.eclipse.slm.resource_management.common.exceptions.LocationNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;
import java.util.function.Function;

@RestController
@RequestMapping("/resources/locations")
@Tag(name = "Location")
public class LocationRestController {
    private final static Logger LOG = LoggerFactory.getLogger(LocationRestController.class);

    private final LocationHandler locationHandler;

    public LocationRestController(LocationHandler locationHandler) {
        this.locationHandler = locationHandler;
    }

    @RequestMapping(value = "", method = RequestMethod.GET)
    @Operation(summary = "Get locations")
    public List<Location> getLocations(
            @RequestParam(name = "id", required = false)    Optional<UUID> id
    ) throws LocationNotFoundException {
        if(id.isPresent()) {
            return List.of(locationHandler.getLocationById(id.get()));
        } else
            return locationHandler.getLocations();
    }

    @RequestMapping(value = "", method = RequestMethod.POST)
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Add new Location")
    public ResponseEntity<Location> addLocation(
            @RequestParam(name = "name", required = true)   String name,
            @RequestParam(name = "parentId", required = false) UUID parentId,
            @RequestParam(name = "level", required = false) LocationLevel level
    ){
        var addedLocation = this.locationHandler.addLocation(new Location(UUID.randomUUID(), name, parentId, level));

        return new ResponseEntity<>(addedLocation, HttpStatus.CREATED);
    }

    @RequestMapping(value = "/{locationId}", method = RequestMethod.PUT)
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Add new Location with id or change an existing one",
            description = "Without parentId or level, an existing location keeps its own. An empty value removes it: "
                    + "with an empty parentId the location becomes a top level one.")
    public ResponseEntity<Location> addLocation(
            @PathVariable(name = "locationId")  UUID locationId,
            @RequestParam(name = "name")        String name,
            @Parameter(description = "Id of the parent location, empty: top level")
            @RequestParam(name = "parentId", required = false) String parentId,
            @Parameter(description = "SITE, AREA or LINE, empty: none")
            @RequestParam(name = "level", required = false) String level
    ){
        var newParentId = parse("parentId", parentId, UUID::fromString);
        var newLevel = parse("level", level, LocationLevel::valueOf);
        var addedLocation = this.locationHandler.addOrUpdateLocation(locationId, name,
                current -> parentId == null ? current : newParentId,
                current -> level == null ? current : newLevel);

        return new ResponseEntity<>(addedLocation, HttpStatus.CREATED);
    }

    private static <T> T parse(String parameter, String value, Function<String, T> parser) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return parser.apply(value.strip());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid " + parameter + " '" + value + "'");
        }
    }

    @RequestMapping(value = "", method = RequestMethod.DELETE)
    @AuthorizedAsSlmAdmin
    @Operation(summary = "Delete Location",
            description = "Refused with 409 while other locations or devices are attached to it.")
    public ResponseEntity<Void> deleteLocation(
            @RequestParam(name = "id")    UUID id
    ) {
        this.locationHandler.deleteLocation(id);

        return ResponseEntity.ok().build();
    }
}
