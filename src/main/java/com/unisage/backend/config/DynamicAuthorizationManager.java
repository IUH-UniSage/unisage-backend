package com.unisage.backend.config;

import com.unisage.backend.entity.User;
import com.unisage.backend.repository.UserRepository;
import com.unisage.backend.security.UserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import lombok.AccessLevel;
import lombok.experimental.FieldDefaults;
import lombok.experimental.NonFinal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.AntPathMatcher;

import com.unisage.backend.predefined.PredefinedPublicPaths.PublicPath;
import com.unisage.backend.security.InternalSecretFilter;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static com.unisage.backend.predefined.PredefinedPublicPaths.AUTHENTICATED_ONLY_PATHS;
import static com.unisage.backend.predefined.PredefinedPublicPaths.PUBLIC_PATHS;

@Component
@Slf4j
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class DynamicAuthorizationManager implements AuthorizationManager<RequestAuthorizationContext> {

    UserRepository userRepository;
    /**
     * Read-only transaction for the user/permission lookup only. Not {@code @Transactional} on
     * {@link #check}: opening a JPA transaction takes a DB connection, so public paths (the
     * kubelet liveness probe in particular) would fail with a 500 whenever the database is down.
     */
    TransactionOperations readOnlyTransaction;
    AntPathMatcher pathMatcher = new AntPathMatcher();

    @NonFinal
    @Value("${server.servlet.context-path:}")
    String contextPath;

    @Autowired
    public DynamicAuthorizationManager(UserRepository userRepository,
                                       PlatformTransactionManager transactionManager) {
        this(userRepository, readOnly(transactionManager));
    }

    DynamicAuthorizationManager(UserRepository userRepository, TransactionOperations readOnlyTransaction) {
        this.userRepository = userRepository;
        this.readOnlyTransaction = readOnlyTransaction;
    }

    private static TransactionOperations readOnly(PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        return template;
    }

    @Override
    public AuthorizationDecision check(Supplier<Authentication> authSupplier,
                                       RequestAuthorizationContext context) {

        HttpServletRequest request = context.getRequest();
        String fullPath = request.getRequestURI();
        final String normalizedPath = fullPath.replace(contextPath, "");
        String httpMethod = request.getMethod();

        log.debug("DynamicAuthZ → {} {}", httpMethod, normalizedPath);

        try {
            // /internal/** needs a verified X-Internal-Secret, never RBAC — even for a valid JWT.
            if (pathMatcher.match("/internal/**", normalizedPath)) {
                boolean trustedInternalCaller = Boolean.TRUE.equals(
                        request.getAttribute(InternalSecretFilter.TRUSTED_INTERNAL_CALLER_ATTRIBUTE));
                if (!trustedInternalCaller) {
                    log.warn("Denied /internal/** without verified caller: {}", normalizedPath);
                }
                return new AuthorizationDecision(trustedInternalCaller);
            }

            if (isPublicPath(normalizedPath, httpMethod)) {
                log.debug("Public path — granted: {}", normalizedPath);
                return new AuthorizationDecision(true);
            }
        } catch (Exception e) {
            log.error("Error during dynamic authorization check", e);
            return new AuthorizationDecision(false);
        }

        // As before, a failure to open the transaction (DB down) propagates; errors inside it deny.
        return readOnlyTransaction.execute(status -> checkPermission(authSupplier, normalizedPath, httpMethod));
    }

    private AuthorizationDecision checkPermission(Supplier<Authentication> authSupplier,
                                                  String normalizedPath, String httpMethod) {
        try {
            Authentication auth = authSupplier.get();
            if (auth == null || !auth.isAuthenticated()
                    || "anonymousUser".equals(auth.getPrincipal())) {
                log.debug("Unauthenticated — denied: {}", normalizedPath);
                return new AuthorizationDecision(false);
            }

            UUID userId;
            try {
                UserPrincipal principal = (UserPrincipal) auth.getPrincipal();
                userId = principal.getUserId();
            } catch (Exception e) {
                log.warn("Cannot resolve UserPrincipal: {}", e.getMessage());
                return new AuthorizationDecision(false);
            }

            User user = userRepository.findByIdWithPermissions(userId).orElse(null);

            if (user == null) {
                log.warn("User not found for id: {}", userId);
                return new AuthorizationDecision(false);
            }

            if (!user.getIsActive()) {
                log.warn("User {} is inactive — denied", userId);
                return new AuthorizationDecision(false);
            }

            if (user.getRole() == null) {
                log.warn("User {} has no role assigned — denied", userId);
                return new AuthorizationDecision(false);
            }

            if (matches(AUTHENTICATED_ONLY_PATHS, normalizedPath, httpMethod)) {
                log.debug("Authenticated-only path — granted: {}", normalizedPath);
                return new AuthorizationDecision(true);
            }

            boolean granted = user.getRole().getRolePermissions().stream()
                    .map(rp -> rp.getPermission())
                    .filter(p -> p != null && Boolean.TRUE.equals(p.getIsActive()))
                    .anyMatch(permission -> {
                        boolean pathMatch = pathMatcher.match(permission.getPath(), normalizedPath);
                        boolean methodMatch = permission.getMethod().name().equalsIgnoreCase(httpMethod)
                                || "ALL".equalsIgnoreCase(permission.getMethod().name());
                        if (pathMatch && methodMatch) {
                            log.debug("Permission hit: [{}] {} → {}",
                                    permission.getMethod(), permission.getPath(), permission.getName());
                        }
                        return pathMatch && methodMatch;
                    });

            if (!granted) {
                log.warn("User {} denied for [{} {}]", userId, httpMethod, normalizedPath);
            }
            return new AuthorizationDecision(granted);

        } catch (Exception e) {
            log.error("Error during dynamic authorization check", e);
            return new AuthorizationDecision(false);
        }
    }

    private boolean isPublicPath(String path, String method) {
        return matches(PUBLIC_PATHS, path, method);
    }

    private boolean matches(List<PublicPath> paths, String path, String method) {
        return paths.stream().anyMatch(p ->
                ("*".equals(p.method()) || p.method().equalsIgnoreCase(method))
                        && pathMatcher.match(p.pattern(), path));
    }
}
