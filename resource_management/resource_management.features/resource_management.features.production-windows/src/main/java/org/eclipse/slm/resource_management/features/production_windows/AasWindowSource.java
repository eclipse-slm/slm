package org.eclipse.slm.resource_management.features.production_windows;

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
import org.eclipse.slm.resource_management.common.aas.AasClientSupport;
import org.springframework.beans.factory.annotation.Autowired;
import org.eclipse.slm.common.keycloak.client.KeycloakServiceClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@link WindowSource} on the AAS Registry and the submodel endpoints it names. The registry can be written by every
 * user with write access to the AAS, so it is only a directory: a submodel counts only if one of the
 * {@code resource-management.production-windows.trusted-submodel-servers} (base URLs, default: none) serves it under its own id,
 * and if its id ends with the id of the resource. These servers must not let users write the submodels. Endpoints are
 * called without following redirects and with bounded responses, with the token of the service account of the resource
 * management.
 */
@Component
public class AasWindowSource implements WindowSource {

    /** Shell id of a resource, as Resource Management creates it. */
    static final String RESOURCE_AAS_ID_PREFIX = "Resource_";
    static final String CALENDAR_FILE = "calendar";
    static final String INHERITED_FROM = "inheritedFrom";
    static final int MAX_INHERITANCE_DEPTH = 5;
    static final long MAX_RESPONSE_SIZE = 5L * 1024 * 1024;

    private final AasRegistryClient aasRegistryClient;
    private final SubmodelRegistryClient submodelRegistryClient;
    private final Supplier<JwtAuthenticationToken> systemAuthentication;
    private final Set<String> trustedServers;
    private final Duration timeout;

    @Autowired
    public AasWindowSource(AasRegistryClientFactory aasRegistryClientFactory,
                         SubmodelRegistryClientFactory submodelRegistryClientFactory,
                         KeycloakServiceClient keycloakServiceClient,
                         @Value("${resource-management.production-windows.trusted-submodel-servers:}") Set<String> trustedServers,
                         @Value("${resource-management.production-windows.aas-timeout:10s}") Duration timeout) {
        this(AasClientSupport.aasRegistryClient(aasRegistryClientFactory),
                AasClientSupport.submodelRegistryClient(submodelRegistryClientFactory),
                () -> systemAuthentication(keycloakServiceClient), trustedServers, timeout);
    }

    /**
     * The base URLs in comparable form (see {@link #normalize}).
     *
     * @throws IllegalArgumentException if one is not a plain http(s) URL (a typo must not go unnoticed)
     */
    static Set<String> normalizeServers(Set<String> urls) {
        var servers = new HashSet<String>();
        for (var url : urls) {
            if (url.isBlank()) {
                continue;
            }
            var normalized = normalize(url);
            if (normalized == null) {
                throw new IllegalArgumentException("resource-management.production-windows.trusted-submodel-servers: '" + url
                        + "' is not an http(s) URL without user info, query and fragment");
            }
            servers.add(normalized);
        }
        return servers;
    }

    /**
     * {@link #origin} plus the raw path without trailing slashes; null if it is not an http(s) URL, or has a query, a
     * fragment or dot segments.
     */
    static String normalize(String url) {
        var origin = origin(url);
        if (origin == null) {
            return null;
        }
        var uri = URI.create(url.trim());
        if (uri.getRawQuery() != null || uri.getRawFragment() != null || !uri.normalize().equals(uri)) {
            return null;
        }
        return origin + (uri.getRawPath() == null ? "" : uri.getRawPath().replaceAll("/+$", ""));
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

    AasWindowSource(AasRegistryClient aasRegistryClient, SubmodelRegistryClient submodelRegistryClient,
                  Supplier<JwtAuthenticationToken> systemAuthentication, Set<String> trustedServers, Duration timeout) {
        this.aasRegistryClient = aasRegistryClient;
        this.submodelRegistryClient = submodelRegistryClient;
        this.systemAuthentication = systemAuthentication;
        this.trustedServers = normalizeServers(trustedServers);
        this.timeout = timeout;
    }

    private static JwtAuthenticationToken systemAuthentication(KeycloakServiceClient keycloakServiceClient) {
        try {
            return keycloakServiceClient.getJwtAuthentication();
        } catch (SSLException e) {
            throw new WindowSourceException("Failed to initialise TLS for the service account token request", e);
        }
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
                throw new WindowSourceException("Production calendar inheritance has a cycle at submodel '" + current.getId() + "'");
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
                    "submodel registry").orElseThrow(() -> new WindowSourceException(
                    "Production calendar '" + parentId.get() + "' (inheritedFrom) is not registered"));
        }
        throw new WindowSourceException("Production calendar inheritance is deeper than " + MAX_INHERITANCE_DEPTH);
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
        } catch (WindowSourceException e) {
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
            throw new WindowSourceException("Resource has " + matching.size() + " submodels with semantic id '"
                    + semanticId + "', expected one");
        }
        var descriptor = matching.stream().findFirst();
        if (descriptor.isPresent() && !belongsTo(descriptor.get().getId(), resourceId)) {
            // a trusted submodel of another resource, registered at this shell, must not decide the window
            throw new WindowSourceException("Submodel '" + descriptor.get().getId() + "' does not belong to resource '"
                    + resourceId + "': its id must end with the resource id");
        }
        return descriptor;
    }

    static boolean belongsTo(String submodelId, UUID resourceId) {
        return submodelId != null && submodelId.toLowerCase(Locale.ROOT).endsWith(resourceId.toString());
    }

    private Optional<String> readCalendarFile(SubmodelServiceClient client) {
        try {
            var attachment = this.call(() -> client.getAttachment(CALENDAR_FILE), "calendar file");
            if (attachment.size() == 0) {
                return Optional.empty();
            }
            return Optional.of(new String(attachment.content(), StandardCharsets.UTF_8));
        } catch (WindowSourceException e) {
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
        } catch (WindowSourceException e) {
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

    /**
     * The first endpoint of the descriptor, if it is {@code <trusted server>/submodels/<base64url(id)>}: the id in the
     * descriptor is then the id of the submodel that is read.
     */
    String trustedHref(SubmodelDescriptor descriptor) {
        var href = descriptor.getEndpoints() == null ? null : descriptor.getEndpoints().stream()
                .map(e -> e.getProtocolInformation() == null ? null : e.getProtocolInformation().getHref())
                .filter(h -> h != null && !h.isBlank())
                .findFirst().orElse(null);
        if (href == null) {
            throw new WindowSourceException("Submodel '" + descriptor.getId() + "' has no endpoint");
        }
        var normalized = normalize(href);
        var path = "/submodels/" + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(descriptor.getId().getBytes(StandardCharsets.UTF_8));
        if (normalized == null || this.trustedServers.stream()
                .noneMatch(server -> (server + path).equals(normalized.replaceAll("=+$", "")))) {
            throw new WindowSourceException("Submodel '" + descriptor.getId() + "' is served at '" + href
                    + "', which is not its URL on one of resource-management.production-windows.trusted-submodel-servers");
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
        } catch (WindowSourceException e) {
            throw e;
        } catch (RuntimeException e) {
            // Class name only: messages of client exceptions may contain URLs with tokens
            throw new WindowSourceException("Reading the " + what + " failed (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
