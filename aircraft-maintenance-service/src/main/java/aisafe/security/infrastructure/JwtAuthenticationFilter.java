package aisafe.security.infrastructure;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import aisafe.security.application.JwtService;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Filter that intercepts incoming HTTP requests to validate JWT tokens and set the authentication context.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;

    public JwtAuthenticationFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    /** With OAuth2 (Keycloak) the resource server validates the tokens, not this filter. */
    @org.springframework.beans.factory.annotation.Value("${aisafe.security.oauth2.enabled:false}")
    private boolean oauth2Enabled;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return oauth2Enabled;
    }

    /**
     * Intercepts the HTTP request to check for a valid JWT token in the Authorization header.
     * @param request the incoming HTTP request
     * @param response the HTTP response to be sent back to the client
     * @param filterChain the filter chain to pass the request
     * @throws ServletException if an error occurs during the filtering process
     * @throws IOException if an I/O error occurs during the filtering process
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");

        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7);
            if (jwtService.isTokenValid(token)) {
                String subject = jwtService.extractSubject(token);
                List<String> roles = jwtService.extractRoles(token);
                var authorities = roles.stream()
                        .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                        .map(a -> (GrantedAuthority) a)
                        .toList();

                var authentication = new UsernamePasswordAuthenticationToken(
                        subject, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(authentication);
            }
        }

        filterChain.doFilter(request, response);
    }
}