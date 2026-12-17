package com.comet.opik.infrastructure.auth;

import com.comet.opik.domain.mcpoauth.McpOAuthService;
import com.comet.opik.domain.mcpoauth.McpOAuthTokenUtils;
import com.comet.opik.domain.mcpoauth.ValidatedToken;
import com.comet.opik.infrastructure.OpikConfiguration;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.HttpHeaders;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

/**
 * Authenticates one request from its headers: an MCP OAuth token, a CIPX token, or else an API key or session cookie
 * through {@link AuthService}. On success the request context holds the caller's user and workspace.
 * <p>
 * Shared by {@link AuthFilter}, for HTTP, and by the OTLP gRPC endpoint, which carries the same headers as gRPC
 * metadata, so both entry points authenticate the same way.
 */
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class RequestAuthenticator {

    private final @NonNull AuthService authService;
    private final @NonNull McpOAuthService mcpOAuthService;
    private final @NonNull CipxTokenValidationService cipxTokenValidationService;
    private final @NonNull OpikConfiguration opikConfig;

    public void authenticate(@NonNull HttpHeaders headers, @NonNull ContextInfoHolder contextInfo) {
        String authHeader = headers.getHeaderString(HttpHeaders.AUTHORIZATION);
        if (opikConfig.getMcpOAuth().isEnabled() && McpOAuthTokenUtils.isMcpOAuthToken(authHeader)) {
            String token = McpOAuthTokenUtils.extractBearerToken(authHeader);
            ValidatedToken validatedToken = mcpOAuthService.validateAccessTokenForWorkspace(
                    token, headers.getHeaderString(RequestContext.WORKSPACE_HEADER));
            authService.authorizeOAuth(validatedToken, contextInfo);
        } else if (opikConfig.getCipxTokenValidation().isEnabled() && CipxTokenUtils.isCipxToken(authHeader)) {
            cipxTokenValidationService.authenticate(authHeader, contextInfo);
        } else {
            authService.authenticate(headers, headers.getCookies().get(RequestContext.SESSION_COOKIE), contextInfo);
        }
    }
}
