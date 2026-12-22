package org.eclipse.slm.resource_management.common.jobguard;

import org.eclipse.slm.common.access.UserContext;
import org.eclipse.slm.common.utils.keycloak.KeycloakTokenUtil;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Objects;
import java.util.Set;

/**
 * Token of the resource management's own service account that starts a job for a user whose token no longer exists,
 * because the job waited (e.g. for a production window). The user's rights were checked before; the job belongs to the
 * user: they get its notifications and may read its log.
 *
 * <p>Job start methods take the token of the caller and ask the static methods, which work for both kinds of token.
 */
public final class DelayedJobToken extends JwtAuthenticationToken {

    private final String requesterId;

    private DelayedJobToken(JwtAuthenticationToken serviceAccount, String requesterId) {
        super(serviceAccount.getToken(), serviceAccount.getAuthorities(), serviceAccount.getName());
        this.requesterId = Objects.requireNonNull(requesterId, "requesterId");
    }

    public static DelayedJobToken of(JwtAuthenticationToken serviceAccount, String requesterId) {
        return new DelayedJobToken(serviceAccount, requesterId);
    }

    /** Subject of the user the job belongs to: the caller, or the requester of a delayed job. */
    public static String userIdOf(JwtAuthenticationToken token) {
        return token instanceof DelayedJobToken delayed ? delayed.requesterId : KeycloakTokenUtil.getUserUuid(token);
    }

    /** The user a service account runs the job for, {@code null} if the caller starts it with the own token. */
    public static String onBehalfOf(JwtAuthenticationToken token) {
        return token instanceof DelayedJobToken delayed ? delayed.requesterId : null;
    }

    /** Access of the caller; a delayed job has full access, because the access of its requester was checked before. */
    public static UserContext accessOf(JwtAuthenticationToken token) {
        return token instanceof DelayedJobToken
                ? new UserContext(Set.of(), true, KeycloakTokenUtil.getToken(token))
                : UserContext.fromJwt(token);
    }

    @Override
    public boolean equals(Object other) {
        return super.equals(other) && other instanceof DelayedJobToken delayed
                && this.requesterId.equals(delayed.requesterId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), this.requesterId);
    }
}
