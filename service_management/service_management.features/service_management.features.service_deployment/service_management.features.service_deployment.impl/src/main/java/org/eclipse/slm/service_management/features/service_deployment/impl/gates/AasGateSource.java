package org.eclipse.slm.service_management.features.service_deployment.impl.gates;

import org.eclipse.digitaltwin.aas4j.v3.model.KeyTypes;
import org.eclipse.digitaltwin.aas4j.v3.model.Reference;
import org.eclipse.digitaltwin.aas4j.v3.model.ReferenceElement;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.eclipse.slm.aas.clients.core.auth.AuthRequestInterceptor;
import org.eclipse.slm.aas.clients.core.error.NotFoundException;
import org.eclipse.slm.aas.clients.core.http.AasClientConfig;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClient;
import org.eclipse.slm.aas.clients.shellregistry.AasRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClient;
import org.eclipse.slm.aas.clients.submodelregistry.SubmodelRegistryClientFactory;
import org.eclipse.slm.aas.clients.submodelservice.SubmodelEndpoints;
import org.eclipse.slm.aas.clients.submodelservice.SubmodelServiceClient;
import org.eclipse.slm.aas.core.valueonly.ValueNode;
import org.eclipse.slm.service_management.features.service_offerings.impl.aas.AasClientSupport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@link GateAasSource} on the AAS Registry and the submodel endpoints it names. Endpoints are called only on the
 * origins (scheme, host and port) of {@code service-management.job-gates.trusted-origins} (default
 * {@code http://aas-environment:8081,http://resource-management:9010}) and of {@code deployment.url},
 * without following redirects and with bounded responses, with the token of the service account of the service
 * management (role slm-system).
 */
@Component
public class AasGateSource implements GateAasSource {

    /** Shell id of a resource, as Resource Management creates it. */
    static final String RESOURCE_AAS_ID_PREFIX = "Resource_";
    static final String CALENDAR_FILE = "calendar";
    static final String INHERITED_FROM = "inheritedFrom";
    static final int MAX_INHERITANCE_DEPTH = 5;
    static final long MAX_RESPONSE_SIZE = 5L * 1024 * 1024;

    private final AasRegistryClient aasRegistryClient;
    private final SubmodelRegistryClient submodelRegistryClient;
    private final Supplier<JwtAuthenticationToken> systemAuthentication;
    private final Set<String> trustedOrigins;
    private final Duration timeout;

    @Autowired
    public AasGateSource(AasRegistryClientFactory aasRegistryClientFactory,
                         SubmodelRegistryClientFactory submodelRegistryClientFactory,
                         @Qualifier("systemAuthenticationSupplier") Supplier<JwtAuthenticationToken> systemAuthentication,
                         @Value("${service-management.job-gates.trusted-origins:http://aas-environment:8081,http://resource-management:9010}") Set<String> trustedOrigins,
                         @Value("${service-management.job-gates.aas-timeout:10s}") Duration timeout,
                         @Value("${deployment.url:}") String deploymentUrl) {
        this(AasClientSupport.aasRegistryClient(aasRegistryClientFactory),
                AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory),
                systemAuthentication, withOriginOf(trustedOrigins, deploymentUrl), timeout);
    }

    /**
     * The trusted origins plus the origin of the public URL of this SLM: the AAS components of the SLM register their
     * submodels with their external URL (e.g. BaSyx with {@code BASYX_EXTERNALURL}).
     */
    static Set<String> withOriginOf(Set<String> trustedOrigins, String url) {
        var origins = new HashSet<String>();
        for (var origin : trustedOrigins) {
            var normalized = origin(origin);
            if (normalized != null) {
                origins.add(normalized);
            }
        }
        var own = origin(url);
        if (own != null) {
            origins.add(own);
        }
        return origins;
    }

    /** {@code scheme://host:port} in lower case with the default port of http / https, null if not an http(s) URL. */
    static String origin(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            var uri = URI.create(url.trim());
            var scheme = uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT);
            if (uri.getHost() == null || !("http".equals(scheme) || "https".equals(scheme)) || uri.getUserInfo() != null) {
                return null;
            }
            var port = uri.getPort() != -1 ? uri.getPort() : ("https".equals(scheme) ? 443 : 80);
            return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    AasGateSource(AasRegistryClient aasRegistryClient, SubmodelRegistryClient submodelRegistryClient,
                  Supplier<JwtAuthenticationToken> systemAuthentication, Set<String> trustedOrigins, Duration timeout) {
        this.aasRegistryClient = aasRegistryClient;
        this.submodelRegistryClient = submodelRegistryClient;
        this.systemAuthentication = systemAuthentication;
        this.trustedOrigins = withOriginOf(trustedOrigins, null);
        this.timeout = timeout;
    }

    @Override
    public Optional<CalendarDocument> readCalendar(UUID resourceId, String calendarSemanticId) {
        var descriptor = this.findSubmodelOfResource(resourceId, calendarSemanticId);
        if (descriptor.isEmpty()) {
            return Optional.empty();
        }
        var visited = new HashSet<String>();
        var current = descriptor.get();
        for (int depth = 0; depth <= MAX_INHERITANCE_DEPTH; depth++) {
            if (!visited.add(current.getId())) {
                throw new GateSourceException("Production calendar inheritance has a cycle at submodel '" + current.getId() + "'");
            }
            var client = this.client(current);
            var ics = this.readCalendarFile(client);
            if (ics.isPresent()) {
                return Optional.of(new CalendarDocument(ics.get(), current.getId()));
            }
            var parentId = this.readInheritedFrom(client);
            if (parentId.isEmpty()) {
                return Optional.empty();
            }
            current = this.call(() -> this.submodelRegistryClient.findSubmodelDescriptor(parentId.get()),
                    "submodel registry").orElseThrow(() -> new GateSourceException(
                    "Production calendar '" + parentId.get() + "' (inheritedFrom) is not registered"));
        }
        throw new GateSourceException("Production calendar inheritance is deeper than " + MAX_INHERITANCE_DEPTH);
    }

    @Override
    public Optional<String> readValue(UUID resourceId, String submodelSemanticId, String idShortPath) {
        var descriptor = this.findSubmodelOfResource(resourceId, submodelSemanticId);
        if (descriptor.isEmpty()) {
            return Optional.empty();
        }
        var client = this.client(descriptor.get());
        try {
            var value = this.call(() -> client.getSubmodelElementValue(idShortPath), "submodel " + descriptor.get().getId());
            return text(value.root());
        } catch (GateSourceException e) {
            if (e.getCause() instanceof NotFoundException) {
                return Optional.empty();
            }
            throw e;
        }
    }

    Optional<SubmodelDescriptor> findSubmodelOfResource(UUID resourceId, String semanticId) {
        var aasId = RESOURCE_AAS_ID_PREFIX + resourceId;
        var shell = this.call(() -> this.aasRegistryClient.findShellDescriptor(aasId), "AAS registry");
        if (shell.isEmpty() || shell.get().getSubmodelDescriptors() == null) {
            return Optional.empty();
        }
        var matching = shell.get().getSubmodelDescriptors().stream()
                .filter(d -> hasSemanticId(d.getSemanticId(), semanticId))
                .toList();
        if (matching.size() > 1) {
            // ambiguous: whoever registered a second one could decide the window; fail closed
            throw new GateSourceException("Resource has " + matching.size() + " submodels with semantic id '"
                    + semanticId + "', expected one");
        }
        return matching.stream().findFirst();
    }

    private Optional<String> readCalendarFile(SubmodelServiceClient client) {
        try {
            var attachment = this.call(() -> client.getAttachment(CALENDAR_FILE), "calendar file");
            if (attachment.size() == 0) {
                return Optional.empty();
            }
            return Optional.of(new String(attachment.content(), StandardCharsets.UTF_8));
        } catch (GateSourceException e) {
            if (e.getCause() instanceof NotFoundException) {
                return Optional.empty();
            }
            throw e;
        }
    }

    private Optional<String> readInheritedFrom(SubmodelServiceClient client) {
        try {
            var element = this.call(() -> client.getSubmodelElement(INHERITED_FROM), "inheritedFrom");
            if (!(element instanceof ReferenceElement reference) || reference.getValue() == null) {
                return Optional.empty();
            }
            return submodelIdOf(reference.getValue());
        } catch (GateSourceException e) {
            if (e.getCause() instanceof NotFoundException) {
                return Optional.empty();
            }
            throw e;
        }
    }

    static Optional<String> submodelIdOf(Reference reference) {
        if (reference.getKeys() == null) {
            return Optional.empty();
        }
        return reference.getKeys().stream()
                .filter(k -> k.getType() == KeyTypes.SUBMODEL)
                .map(k -> k.getValue())
                .findFirst();
    }

    static boolean hasSemanticId(Reference reference, String semanticId) {
        return reference != null && reference.getKeys() != null
                && reference.getKeys().stream().anyMatch(k -> semanticId.equals(k.getValue()));
    }

    static Optional<String> text(ValueNode node) {
        if (node instanceof ValueNode.TextValue text) {
            return Optional.ofNullable(text.value());
        }
        if (node instanceof ValueNode.NumberValue number) {
            return Optional.of(number.value().toPlainString());
        }
        if (node instanceof ValueNode.BooleanValue bool) {
            return Optional.of(Boolean.toString(bool.value()));
        }
        if (node instanceof ValueNode.ObjectValue object && object.members().size() == 1) {
            // ValueOnly of an element read by path: {"<idShort>": value}
            return text(object.members().values().iterator().next());
        }
        return Optional.empty();
    }

    private SubmodelServiceClient client(SubmodelDescriptor descriptor) {
        return this.openClient(descriptor, this.trustedHref(descriptor));
    }

    /** The first endpoint of the descriptor, if its origin (scheme, host, port) is trusted. */
    String trustedHref(SubmodelDescriptor descriptor) {
        var href = descriptor.getEndpoints() == null ? null : descriptor.getEndpoints().stream()
                .map(e -> e.getProtocolInformation() == null ? null : e.getProtocolInformation().getHref())
                .filter(h -> h != null && !h.isBlank())
                .findFirst().orElse(null);
        if (href == null) {
            throw new GateSourceException("Submodel '" + descriptor.getId() + "' has no endpoint");
        }
        var origin = origin(href);
        if (origin == null || !this.trustedOrigins.contains(origin)) {
            throw new GateSourceException("Submodel '" + descriptor.getId() + "' is served by '" + origin
                    + "', which is not in service-management.job-gates.trusted-origins");
        }
        return href;
    }

    /** Client for a trusted submodel endpoint (overridden in tests). */
    SubmodelServiceClient openClient(SubmodelDescriptor descriptor, String href) {
        var token = this.systemAuthentication.get().getToken().getTokenValue();
        var auth = new AuthRequestInterceptor() {
            @Override
            public String getAuthorizationHeaderValue() {
                return "Bearer " + token;
            }
        };
        var template = new AasClientConfig(href, auth, false, this.timeout, this.timeout,
                AasClientSupport.API_VERSION, null);
        return SubmodelEndpoints.forDescriptor(descriptor, template, MAX_RESPONSE_SIZE, false);
    }

    private <T> T call(Supplier<T> call, String what) {
        try {
            return call.get();
        } catch (GateSourceException e) {
            throw e;
        } catch (RuntimeException e) {
            // Class name only: messages of client exceptions may contain URLs with tokens
            throw new GateSourceException("Reading the " + what + " failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
