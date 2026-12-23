package org.eclipse.slm.resource_management.common.location;

import org.eclipse.slm.resource_management.common.exceptions.LocationNotFoundException;
import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

@Component
public class LocationHandler {

    static final int MAX_NAME_LENGTH = 255;

    private final LocationJpaRepository locationJpaRepository;

    private final ResourceJpaRepository resourceJpaRepository;

    /** Checks of the tree (names, cycles) and the write that follows them belong together (single replica). */
    private final Object writeLock = new Object();

    public LocationHandler(LocationJpaRepository locationJpaRepository, ResourceJpaRepository resourceJpaRepository) {
        this.locationJpaRepository = locationJpaRepository;
        this.resourceJpaRepository = resourceJpaRepository;
    }

    public List<Location> getLocations() {
        return this.locationJpaRepository.findAll();
    }

    public Location getLocationById(UUID id) throws LocationNotFoundException {
        return locationJpaRepository.findById(id).orElseThrow(() -> new LocationNotFoundException(id));
    }

    /**
     * Adds the location, or renames the existing one with this id: its parent and level stay as they are unless the
     * given location names others (the Excel importer only knows ids and names).
     */
    public Location addLocation(Location location) {
        return this.addOrUpdateLocation(location.getId(), location.getName(),
                parent -> location.getParentId() != null ? location.getParentId() : parent,
                level -> location.getLevel() != null ? location.getLevel() : level);
    }

    /**
     * Adds a location with this id or changes the existing one.
     *
     * @param parentId gets the current parent (null for a new location) and returns the new one
     * @param level    gets the current level (null for a new location) and returns the new one
     */
    public Location addOrUpdateLocation(UUID id, String name, UnaryOperator<UUID> parentId, UnaryOperator<LocationLevel> level) {
        if (name == null || name.isBlank() || name.strip().length() > MAX_NAME_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The name of a location must have 1 to " + MAX_NAME_LENGTH + " characters");
        }
        synchronized (this.writeLock) {
            var location = this.locationJpaRepository.findById(id).orElseGet(() -> new Location(id, ""));
            location.setName(name.strip());
            location.setParentId(parentId.apply(location.getParentId()));
            location.setLevel(level.apply(location.getLevel()));
            this.checkParent(location);
            this.checkName(location);
            return this.locationJpaRepository.saveAndFlush(location);
        }
    }

    private void checkParent(Location location) {
        if (location.getParentId() == null) {
            return;
        }
        var parents = new HashMap<UUID, UUID>();
        this.locationJpaRepository.findAll().forEach(l -> parents.put(l.getId(), l.getParentId()));
        if (!parents.containsKey(location.getParentId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Parent location '" + location.getParentId() + "' does not exist");
        }
        var visited = new HashSet<UUID>();
        for (var ancestor = location.getParentId(); ancestor != null && visited.add(ancestor); ancestor = parents.get(ancestor)) {
            if (ancestor.equals(location.getId())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Location '" + location.getName() + "' cannot be moved below itself");
            }
        }
    }

    private void checkName(Location location) {
        var sameName = location.getParentId() == null
                ? this.locationJpaRepository.findByParentIdIsNullAndName(location.getName())
                : this.locationJpaRepository.findByParentIdAndName(location.getParentId(), location.getName());
        if (sameName.stream().anyMatch(l -> !l.getId().equals(location.getId()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "There is already a location '" + location.getName()
                    + "' " + (location.getParentId() == null ? "at the top level" : "below the same parent"));
        }
    }

    /** Deletes the location. Refused (409) while other locations or devices are attached to it. */
    public void deleteLocation(UUID id) {
        synchronized (this.writeLock) {
            var children = this.locationJpaRepository.countByParentId(id);
            if (children > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "There are locations below this location");
            }
            // Without their number: the caller may not have access to all of them
            if (this.resourceJpaRepository.countByLocationId(id) > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Devices are assigned to this location");
            }
            this.locationJpaRepository.deleteById(id);
        }
    }

    /** The location and all locations below it; empty if it does not exist. */
    public Set<UUID> getSubtreeIds(UUID id) {
        var children = new HashMap<UUID, List<UUID>>();
        var exists = false;
        for (var location : this.locationJpaRepository.findAll()) {
            exists |= location.getId().equals(id);
            if (location.getParentId() != null) {
                children.computeIfAbsent(location.getParentId(), k -> new ArrayList<>()).add(location.getId());
            }
        }
        var subtree = new LinkedHashSet<UUID>();
        if (exists) {
            var open = new ArrayDeque<>(List.of(id));
            while (!open.isEmpty()) {
                var current = open.pop();
                if (subtree.add(current)) {
                    open.addAll(children.getOrDefault(current, List.of()));
                }
            }
        }
        return subtree;
    }

    /** The location and its ancestors, the location first and the top level one last; empty if it does not exist. */
    public List<Location> getPath(UUID id) {
        var path = new ArrayList<Location>();
        var visited = new HashSet<UUID>();
        for (var next = id; next != null && visited.add(next); ) {
            var location = this.locationJpaRepository.findById(next).orElse(null);
            if (location == null) {
                break;
            }
            path.add(location);
            next = location.getParentId();
        }
        return path;
    }
}
