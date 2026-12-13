/*
 * Copyright 2024 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package nu.fgv.register.server.util.security;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads the current authentication and the claims of its Keycloak token. Missing claims read as an empty string.
 *
 * @author Anders Jacobsson
 * @since 2.0
 */
public class SecurityUtil {

    public static final String ROLE_ADMIN = "ROLE_fgv-spexregister_ADMIN";
    public static final String ROLE_EDITOR = "ROLE_fgv-spexregister_EDITOR";
    public static final String ROLE_USER = "ROLE_fgv-spexregister_USER";
    public static final String ROLE_REVIVAL = "ROLE_fgv-spexregister_REVIVAL";
    public static final String ROLE_SPEXIPEDIA = "ROLE_fgv-spexregister_SPEXIPEDIA";
    public static final String ROLE_NOTIFY = "ROLE_fgv-spexregister_NOTIFY";
    public static final String ROLE_MEDIA = "ROLE_fgv-spexregister_MEDIA";
    public static final List<String> ROLES = List.of(ROLE_ADMIN, ROLE_EDITOR, ROLE_USER);

    private SecurityUtil() {
    }

    public static String getCurrentUserSubClaim() {
        return getCurrentUserClaim(JwtClaimNames.SUB)
                .map(String.class::cast)
                .orElse("");
    }

    public static String getCurrentUserEmailClaim() {
        return getCurrentUserClaim("email")
                .map(String.class::cast)
                .orElse("");
    }

    public static String getCurrentUserPreferredUsernameClaim() {
        return getCurrentUserClaim("preferred_username")
                .map(String.class::cast)
                .orElse("");
    }

    public static String getCurrentAuthorizedPartyClaim() {
        return getCurrentUserClaim("azp")
                .map(String.class::cast)
                .orElse("");
    }

    public static String getCurrentUserNameClaim() {
        return getCurrentUserClaim("name")
                .map(String.class::cast)
                .orElse("");
    }

    public static boolean isAdministrator() {
        return hasRole(SecurityUtil.ROLE_ADMIN);
    }

    public static boolean isEditor() {
        return hasRole(SecurityUtil.ROLE_EDITOR);
    }

    public static boolean isAdministratorOrEditor() {
        return isAdministrator() || isEditor();
    }

    public static boolean isRevival() {
        return hasRole(SecurityUtil.ROLE_REVIVAL);
    }

    private static boolean hasRole(final String role) {
        return Optional.ofNullable(SecurityContextHolder.getContext().getAuthentication())
                .map(Authentication::getAuthorities)
                .stream()
                .flatMap(Collection::stream)
                .anyMatch(grantedAuthority -> role.equals(grantedAuthority.getAuthority()));
    }

    /**
     * Runs as an administrator named {@code system}, for work without a caller such as start-up and scheduled jobs, and
     * restores the previous authentication afterwards.
     *
     * @param runnable the work
     */
    public static void runAsSystem(final Runnable runnable) {
        runAs("system", runnable);
    }

    /**
     * Runs as an administrator with the given name, which the audit trail records as who made the changes, e.g.
     * {@code spexipedia} for the sync of base data, and restores the previous authentication afterwards.
     *
     * @param name     who the changes are made by
     * @param runnable the work
     */
    public static void runAs(final String name, final Runnable runnable) {
        final Authentication originalAuth = SecurityContextHolder.getContext().getAuthentication();
        try {
            final UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                    name,
                    null,
                    List.of(new SimpleGrantedAuthority(ROLE_ADMIN))
            );

            SecurityContextHolder.getContext().setAuthentication(auth);
            runnable.run();
        } finally {
            SecurityContextHolder.getContext().setAuthentication(originalAuth);
        }
    }

    private static Optional<Object> getCurrentUserClaim(final String claim) {
        return getJwtToken()
                .map(token -> token.getClaims()
                        .entrySet()
                        .stream()
                        .filter(c -> claim.equals(c.getKey()))
                        .findFirst()
                        .map(Map.Entry::getValue)
                )
                .filter(Optional::isPresent)
                .flatMap(o -> o);
    }

    private static Optional<Jwt> getJwtToken() {
        return Optional.of(SecurityContextHolder.getContext())
                .map(SecurityContext::getAuthentication)
                .filter(Authentication::isAuthenticated)
                .map(Authentication::getPrincipal)
                .filter(Jwt.class::isInstance)
                .map(Jwt.class::cast);
    }

}
