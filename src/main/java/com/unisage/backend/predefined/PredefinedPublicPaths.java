package com.unisage.backend.predefined;

import java.util.List;

public final class PredefinedPublicPaths {
    private PredefinedPublicPaths() {}

    /** {@code method} is an HTTP method name, or "*" to match any method. */
    public record PublicPath(String method, String pattern) {}

    /**
     * Reachable by any authenticated, active user with a role — no {@code Permission} row needed.
     * For self-service endpoints whose subject is always the caller (id resolved from the JWT,
     * never from the request), so gating them per role would only lock out custom roles.
     */
    public static final List<PublicPath> AUTHENTICATED_ONLY_PATHS = List.of(
            new PublicPath("GET", "/users/me"),
            new PublicPath("PATCH", "/users/me/password"),
            // Support tickets: a user files and reads only their own (id from the JWT). Admin
            // list/detail/update stay on TICKET_* Permission rows.
            new PublicPath("POST", "/tickets"),
            new PublicPath("GET", "/tickets/my"),
            new PublicPath("GET", "/tickets/my/*"),
            // Conversation share links (UNISAGE-107): any signed-in user creates/lists/revokes their
            // own links and opens/continues any link they hold. Ownership is checked in
            // ConversationShareServiceImpl (identity from the JWT, never from the request).
            new PublicPath("*", "/shares/**")
    );

    public static final List<PublicPath> PUBLIC_PATHS = List.of(
            // Auth
            new PublicPath("*", "/auth/**"),
            // AI Agent
            new PublicPath("*", "/ai/**"),
            // Swagger / OpenAPI
            new PublicPath("*", "/swagger-ui/**"),
            new PublicPath("*", "/v3/api-docs/**"),
            new PublicPath("*", "/swagger-resources/**"),
            new PublicPath("*", "/webjars/**"),
            // Actuator health
            new PublicPath("*", "/actuator/health"),
            // Kubelet liveness/readiness probes (k3s): hit the pod directly, no JWT. Listed one by
            // one rather than /actuator/health/** so other health groups/components stay closed.
            new PublicPath("GET", "/actuator/health/liveness"),
            new PublicPath("GET", "/actuator/health/readiness"),
            // Guest chat — anonymous conversation/message creation & history read.
            // Everything else on these resources (list-by-user, delete, claim) stays RBAC-gated.
            new PublicPath("POST", "/conversations"),
            new PublicPath("GET", "/conversations/guest"),
            new PublicPath("POST", "/messages"),
            new PublicPath("POST", "/messages/turn"),
            // Đúng/Sai on a calculation result: guests may answer too; ownership (user or guest
            // session) is checked in CalculationFeedbackServiceImpl, like /messages/turn.
            new PublicPath("POST", "/messages/*/calculation-feedback"),
            new PublicPath("GET", "/messages/conversation/**"),
            // Public knowledge library: lists only public, published documents
            // (DocumentServiceImpl.getPublicLibrary).
            new PublicPath("GET", "/documents/public"),
            new PublicPath("GET", "/categories/public"),
            // Chat citations: open the file behind a cited source, for guests too. Returns only a
            // preview/download URL for one document (no admin fields); a private document is
            // refused unless the caller's department access clears it
            // (DocumentServiceImpl.getCitationById).
            new PublicPath("GET", "/documents/*/citation"),
            // Remaining usage quota: a signed-in user reads their own, a guest reads the one tied to
            // their session cookie. Identity is never taken from the request.
            new PublicPath("GET", "/usage-limits/me"),
            // unisage-agent (Python) streams the answer and calls back here to persist/finalize
            // the assistant Message row. No end-user JWT context on that call — it's public from
            // Spring Security's point of view, but InternalSecretFilter (see security package)
            // rejects it outright unless it carries a valid X-Internal-Secret header, so this is
            // gated by that shared secret rather than by user ownership.
            new PublicPath("PATCH", "/messages/*")
    );
}
