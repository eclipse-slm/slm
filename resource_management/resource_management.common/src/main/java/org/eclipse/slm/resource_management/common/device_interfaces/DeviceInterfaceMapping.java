package org.eclipse.slm.resource_management.common.device_interfaces;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.eclipse.digitaltwin.aas4j.v3.model.DataTypeDefXsd;
import org.eclipse.digitaltwin.aas4j.v3.model.impl.DefaultQualifier;
import org.eclipse.slm.aas.submodeltemplates.aid.AidDataPoint;
import org.eclipse.slm.aas.submodeltemplates.aid.AidInterfaceSpec;
import org.eclipse.slm.aas.submodeltemplates.aid.AidProtocol;
import org.eclipse.slm.aas.submodeltemplates.aid.AidSecurityScheme;
import org.eclipse.slm.common.providedservices.ProvidedServicesAid;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Validation of {@link DeviceInterface}s and the mapping to the entity and to {@link AidInterfaceSpec}. */
final class DeviceInterfaceMapping {

    /** Value of the {@value ProvidedServicesAid#SOURCE_QUALIFIER_TYPE} qualifier of these interfaces. */
    static final String SOURCE = "resource-api";
    /** Prefix of the idShort in the AID, so that the names cannot collide with {@code <service>__<interface>}. */
    static final String ID_SHORT_PREFIX = "device__";
    /**
     * Purposes in this namespace tell SLM services what to do with an interface (e.g. the monitoring scrapes interfaces
     * with the purpose prometheus-metrics). They are reserved for interfaces that capabilities report: whoever can see a
     * resource must not be able to make the monitoring request arbitrary addresses.
     */
    static final String RESERVED_PURPOSE_PREFIX = "https://eclipse.dev/slm/";
    static final int MAX_TEXT = 255;
    static final int MAX_PURPOSES = 20;
    static final int MAX_DATA_POINTS = 200;
    static final int MAX_INTERFACES = 50;
    /** The column holds 64 KB of JSON. */
    static final int MAX_DATA_POINTS_JSON = 60_000;
    static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,31}");

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    /** Unknown fields are errors: a misspelled field must not silently drop part of the interface. */
    private static final ObjectMapper STRICT = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private static final Map<String, AidProtocol> PROTOCOLS = Map.of(
            "http", AidProtocol.HTTP, "https", AidProtocol.HTTPS, "mqtt", AidProtocol.MQTT, "mqtts", AidProtocol.MQTTS,
            "modbus-tcp", AidProtocol.MODBUS_TCP, "opcua", AidProtocol.OPCUA, "tcp", AidProtocol.TCP);

    private DeviceInterfaceMapping() {
    }

    /** The AID interface; {@code defaultHost} is used if the interface has no host. @throws IllegalArgumentException if invalid */
    static AidInterfaceSpec toSpec(DeviceInterface itf, String defaultHost) {
        if (itf == null) {
            throw new IllegalArgumentException("The interface is missing");
        }
        validateName(itf.name());
        if (itf.port() == null) {
            throw new IllegalArgumentException("port is required");
        }
        var protocol = PROTOCOLS.get(itf.protocol() == null ? "" : itf.protocol());
        if (protocol == null) {
            throw new IllegalArgumentException("Unknown protocol '" + itf.protocol() + "', one of " + PROTOCOLS.keySet());
        }
        var securityName = itf.security() == null ? "nosec" : itf.security();
        var security = AidSecurityScheme.ofScheme(securityName).orElseThrow(() ->
                new IllegalArgumentException("Unknown security '" + securityName + "', one of nosec, basic, bearer"));
        limit("title", itf.title(), MAX_TEXT);
        limit("host", itf.host(), MAX_TEXT);
        limit("path", itf.path(), MAX_TEXT);
        limit("contentType", itf.contentType(), MAX_TEXT);
        var purposes = itf.purposes() == null ? List.<String>of() : itf.purposes();
        if (purposes.size() > MAX_PURPOSES) {
            throw new IllegalArgumentException("At most " + MAX_PURPOSES + " purposes");
        }
        for (var purpose : purposes) {
            if (purpose == null || purpose.isBlank()) {
                throw new IllegalArgumentException("A purpose must not be blank");
            }
            limit("purpose", purpose, MAX_TEXT);
            if (purpose.startsWith(RESERVED_PURPOSE_PREFIX)) {
                throw new IllegalArgumentException("The purpose '" + purpose + "' is reserved for interfaces that capabilities report");
            }
        }
        if (itf.dataPoints() != null && itf.dataPoints().size() > MAX_DATA_POINTS) {
            throw new IllegalArgumentException("At most " + MAX_DATA_POINTS + " data points per interface");
        }
        var host = itf.host() != null && !itf.host().isBlank() ? itf.host() : defaultHost;
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("The interface has no host and the resource has neither IP nor host name");
        }
        var dataPoints = new ArrayList<AidDataPoint>();
        if (itf.dataPoints() != null && write(itf.dataPoints()).length() > MAX_DATA_POINTS_JSON) {
            throw new IllegalArgumentException("The data points are too large (more than " + MAX_DATA_POINTS_JSON + " characters)");
        }
        for (var dp : itf.dataPoints() == null ? List.<DeviceInterface.DataPoint>of() : itf.dataPoints()) {
            if (dp == null || dp.name() == null || dp.address() == null) {
                throw new IllegalArgumentException("Every data point needs a name and an address");
            }
            limit("data point address", dp.address(), MAX_TEXT);
            limit("data point unit", dp.unit(), 32);
            dataPoints.add(new AidDataPoint(dp.name(), dp.address(), dp.valueType(), dp.unit(), Boolean.TRUE.equals(dp.writable())));
        }
        var qualifier = new DefaultQualifier.Builder().type(ProvidedServicesAid.SOURCE_QUALIFIER_TYPE)
                .valueType(DataTypeDefXsd.STRING).value(SOURCE).build();
        return new AidInterfaceSpec(ID_SHORT_PREFIX + itf.name(), itf.title() == null || itf.title().isBlank() ? itf.name() : itf.title(),
                protocol, host, itf.port(), itf.path(), itf.contentType(), itf.purposes(), security, List.of(qualifier), dataPoints);
    }

    /** Parses a request body; @throws IllegalArgumentException if it is not valid JSON of this shape or has unknown fields */
    static DeviceInterface parse(String json) {
        try {
            var result = STRICT.readValue(json, DeviceInterface.class);
            if (result == null) {
                throw new IllegalArgumentException("Invalid interface: the body is empty");
            }
            return result;
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Invalid interface: " + e.getOriginalMessage(), e);
        }
    }

    static List<DeviceInterface> parseList(String json) {
        try {
            var result = STRICT.readValue(json, new TypeReference<List<DeviceInterface>>() { });
            if (result == null || result.stream().anyMatch(java.util.Objects::isNull)) {
                throw new IllegalArgumentException("Invalid interfaces: a list without empty entries is expected");
            }
            return result;
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Invalid interfaces: " + e.getOriginalMessage(), e);
        }
    }

    private static void limit(String what, String value, int max) {
        if (value != null && value.length() > max) {
            throw new IllegalArgumentException(what + " is longer than " + max + " characters");
        }
    }

    static void validateName(String name) {
        if (name == null || !NAME.matcher(name).matches() || name.contains("__")) {
            throw new IllegalArgumentException("Invalid interface name '" + name
                    + "': ^[a-z][a-z0-9_]{0,31}$ and no '__'");
        }
    }

    static DeviceInterfaceEntity toEntity(java.util.UUID resourceId, DeviceInterface itf, DeviceInterfaceEntity entity) {
        entity.setResourceId(resourceId);
        entity.setName(itf.name());
        entity.setTitle(itf.title());
        entity.setProtocol(itf.protocol());
        entity.setHost(itf.host() == null || itf.host().isBlank() ? null : itf.host());
        entity.setPort(itf.port());
        entity.setPath(itf.path());
        entity.setContentType(itf.contentType());
        entity.setSecurity(itf.security() == null ? "nosec" : itf.security());
        entity.setPurposes(write(itf.purposes() == null ? List.of() : itf.purposes()));
        entity.setDataPoints(write(itf.dataPoints() == null ? List.of() : itf.dataPoints()));
        return entity;
    }

    static DeviceInterface toDto(DeviceInterfaceEntity e) {
        return new DeviceInterface(e.getName(), e.getTitle(), e.getProtocol(), e.getHost(), e.getPort(), e.getPath(),
                e.getContentType(), read(e.getPurposes(), new TypeReference<List<String>>() { }), e.getSecurity(),
                read(e.getDataPoints(), new TypeReference<List<DeviceInterface.DataPoint>>() { }));
    }

    private static String write(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
    }

    private static <T> List<T> read(String json, TypeReference<List<T>> type) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return JSON.readValue(json, type);
        } catch (JacksonException e) {
            throw new IllegalStateException("Stored interface data is invalid: " + e.getMessage(), e);
        }
    }
}
