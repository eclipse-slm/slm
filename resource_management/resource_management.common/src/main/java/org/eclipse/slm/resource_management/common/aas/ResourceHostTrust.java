package org.eclipse.slm.resource_management.common.aas;

import org.eclipse.slm.resource_management.common.resources.ResourceJpaRepository;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Trusts the submodel URLs that the resources serve themselves: a URL on one of the ports of the self-description
 * service whose host is the IP address or host name of a resource. The remote submodel provider sends the caller's
 * token to these URLs.
 *
 * <p>The answer per host is kept for {@code ttl}, since the provider asks for every remote call. A resource that
 * is added is trusted at the latest after {@code ttl}, a removed one is no longer trusted after it.
 */
public class ResourceHostTrust implements Predicate<URI> {

    private static final int MAX_CACHED_HOSTS = 10_000;

    private final ResourceJpaRepository resources;
    private final Set<Integer> ports;
    private final Duration ttl;
    private final Clock clock;
    private final ConcurrentHashMap<String, Answer> answers = new ConcurrentHashMap<>();

    private record Answer(boolean known, Instant until) {
    }

    public ResourceHostTrust(ResourceJpaRepository resources, Set<Integer> ports, Duration ttl, Clock clock) {
        this.resources = resources;
        this.ports = Set.copyOf(ports);
        this.ttl = ttl;
        this.clock = clock;
    }

    @Override
    public boolean test(URI url) {
        var host = url.getHost();
        if (host == null || !ports.contains(url.getPort())) {
            return false;
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        var now = clock.instant();
        var key = host.toLowerCase(Locale.ROOT);
        var answer = answers.get(key);
        if (answer == null || !now.isBefore(answer.until())) {
            if (answers.size() >= MAX_CACHED_HOSTS) {
                answers.clear();
            }
            answer = new Answer(resources.existsByIpOrHostnameIgnoreCase(host, host), now.plus(ttl));
            answers.put(key, answer);
        }
        return answer.known();
    }
}
