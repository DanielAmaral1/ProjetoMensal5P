package app.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Component
@ConditionalOnProperty(name = "app.security.disabled", havingValue = "false", matchIfMissing = true)
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;

    public JwtAuthFilter(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = request.getRequestURI();
        System.out.println("JWT FILTER PATH = " + path);

        if (path.contains("/auth/")) {
            filterChain.doFilter(request, response);
            return;
        }

        String authorizationHeader = request.getHeader(HttpHeaders.AUTHORIZATION);

        if (authorizationHeader != null && authorizationHeader.startsWith("Bearer ")) {
            String token = authorizationHeader.substring(7);

            try {
                String username = jwtUtil.extractUsername(token);

                if (username != null && jwtUtil.isTokenValid(token, username)) {
                    List<String> roles = jwtUtil.extractRoles(token);
                    setAuthentication(request, username, roles);
                    System.out.println("JWT Filter - Token próprio válido para: " + username);
                } else {
                    tryKeycloakToken(request, token);
                }

            } catch (Exception ex) {
                try {
                    tryKeycloakToken(request, token);
                } catch (Exception e) {
                    System.out.println("JWT Filter - Token inválido: " + e.getMessage());
                }
            }
        }

        System.out.println("Auth antes de continuar: " +
            SecurityContextHolder.getContext().getAuthentication());
        filterChain.doFilter(request, response);
    }

    private void tryKeycloakToken(HttpServletRequest request, String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) return;

            String payload = new String(Base64.getUrlDecoder().decode(parts[1]));
            ObjectMapper mapper = new ObjectMapper();
            Map<String, Object> claims = mapper.readValue(payload, Map.class);

            String issuer = (String) claims.get("iss");
            if (issuer == null) return;

            String username = (String) claims.getOrDefault("preferred_username", claims.get("sub"));

            List<String> roles = new ArrayList<>();
            roles.add("ROLE_KEYCLOAK_USER");

            Map<String, Object> realmAccess = (Map<String, Object>) claims.get("realm_access");

            if (realmAccess != null) {
                List<?> keycloakRoles = (List<?>) realmAccess.get("roles");

                if (keycloakRoles != null) {
                    roles = new ArrayList<>();
                    for (Object r : keycloakRoles) {
                        String role = r.toString();
                        if (role.equalsIgnoreCase("Admin")) roles.add("MASTER");
                        else if (role.equalsIgnoreCase("Limitado")) roles.add("CLIENTE");
                        else roles.add("ROLE_" + role.toUpperCase());
                    }
                    System.out.println("JWT Filter - Keycloak roles mapeadas: " + roles);
                }
            }

            setAuthentication(request, username, roles);
            System.out.println("JWT Filter - Token Keycloak válido para: " + username);

        } catch (Exception e) {
            System.out.println("JWT Filter - Não é token Keycloak: " + e.getMessage());
        }
    }

    private void setAuthentication(HttpServletRequest request, String username, List<String> roles) {
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(
                        username,
                        null,
                        roles.stream()
                                .map(SimpleGrantedAuthority::new)
                                .collect(Collectors.toList())
                );
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}