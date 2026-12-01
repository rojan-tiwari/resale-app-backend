package com.resalemarket.common.config;

import com.resalemarket.common.security.RestSecurityErrorHandlers;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AccountStatusUserDetailsChecker;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Phase 1 security baseline: a stateless API that is <b>deny-by-default</b>.
 *
 * <ul>
 *   <li>Only the explicitly listed endpoints are public (reads, and account registration); everything else requires authentication.</li>
 *   <li>No HTTP session is ever created and no login form / basic auth is enabled.</li>
 *   <li>401 and 403 are returned as RFC 9457 problem documents.</li>
 * </ul>
 *
 * <p>Phase 2 adds the authentication endpoints. Accounts are looked up in the database by
 * {@code DatabaseUserDetailsService} and passwords are checked with the {@link #passwordEncoder() PasswordEncoder}
 * below. Protected endpoints are called with a JWT access token ({@code Authorization: Bearer ...}) that Spring
 * Security's resource-server filter verifies (see {@link JwtConfig}). CSRF protection is disabled because requests are
 * authenticated by that header, not by an ambient cookie; the refresh-token cookie is scoped to the auth endpoints,
 * SameSite-restricted, and the two endpoints that read it require a custom {@code X-Requested-With} header, which a
 * cross-site form or image request cannot add.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
// Registered here too, so that any slice of the application that loads this configuration (a web test, say) has its settings.
@EnableConfigurationProperties(SecurityProperties.class)
public class SecurityConfig {

    /** Public read-only API endpoints: reference data, the category tree, search and the home page lists. */
    private static final String[] PUBLIC_GET_ENDPOINTS = {
        "/api/v1/system/ping",
        "/api/v1/system/legal",
        "/api/v1/locations/**",
        "/api/v1/categories",
        "/api/v1/categories/*",
        // Discovery: search and the home page lists. These literal paths cannot be confused with a listing id (a UUID).
        "/api/v1/listings",
        "/api/v1/listings/featured",
        "/api/v1/listings/recent",
        "/api/v1/listings/recommended",
    };

    /**
     * Reading a listing is public (what the caller may <em>see</em> is decided in {@code ListingAccess}: a draft is a 404 for
     * everyone but its seller). Every id is restricted to the shape of a UUID, so {@code /listings/mine} (the caller's own list)
     * can never match by accident and stays behind the sign-in. Changing anything is not listed here, hence denied by default.
     */
    private static final String[] PUBLIC_LISTING_READS = {
        "/api/v1/listings/{id:[0-9a-fA-F-]{36}}",
        "/api/v1/listings/{id:[0-9a-fA-F-]{36}}/similar",
        "/api/v1/listings/{id:[0-9a-fA-F-]{36}}/images/{imageId:[0-9a-fA-F-]{36}}",
        "/api/v1/users/{id:[0-9a-fA-F-]{36}}/listings",
    };

    /**
     * Anonymous callers may create an account and sign in. {@code refresh} and {@code logout} are public because they are
     * authenticated by the refresh-token cookie, not by an access token: a person whose access token has just expired must
     * still be able to restore the session or sign out.
     */
    private static final String[] PUBLIC_POST_ENDPOINTS = {
        "/api/v1/auth/register",
        "/api/v1/auth/login",
        "/api/v1/auth/login/two-step",
        "/api/v1/auth/refresh",
        "/api/v1/auth/logout",
        "/api/v1/auth/forgot-password",
        "/api/v1/auth/reset-password",
    };

    /**
     * A member's public profile is addressed by id (a UUID). The pattern is restricted to the shape of a UUID so that
     * {@code /users/me} (the caller's own, private profile) can never match it by accident.
     */
    private static final String PUBLIC_PROFILE = "/api/v1/users/{id:[0-9a-fA-F-]{36}}";

    /** Interactive API documentation; only reachable when springdoc is enabled (development). */
    private static final String[] API_DOCS = {
        "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**",
    };

    @Bean
    SecurityFilterChain apiSecurityFilterChain(
            HttpSecurity http,
            CorsConfigurationSource corsConfigurationSource,
            RestSecurityErrorHandlers errorHandlers,
            JwtAuthenticationConverter jwtAuthenticationConverter,
            SecurityProperties securityProperties)
            throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .headers(headers -> {
                    // Already on by default: X-Content-Type-Options: nosniff, X-Frame-Options: DENY, no caching of anything that is not
                    // explicitly cacheable. Added here: no Referer is ever sent from an answer of the API, the browser features the API
                    // has no use for are switched off, and a Strict-Transport-Security header goes out on every HTTPS answer (the server
                    // sees HTTPS behind the reverse proxy through the forwarded headers, see application-prod.yml).
                    headers.referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER));
                    headers.permissionsPolicyHeader(permissions -> permissions.policy("camera=(), microphone=(), geolocation=(), payment=(), usb=()"));
                    headers.httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31_536_000));
                    if (securityProperties.hasContentSecurityPolicy()) {
                        headers.contentSecurityPolicy(csp -> csp.policyDirectives(securityProperties.contentSecurityPolicy()));
                    }
                })
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(errorHandlers)
                        .accessDeniedHandler(errorHandlers))
                // An invalid, expired or tampered token is answered by the same problem+json handlers as a missing one.
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint(errorHandlers)
                        .accessDeniedHandler(errorHandlers))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_GET_ENDPOINTS).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_PROFILE).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_LISTING_READS).permitAll()
                        .requestMatchers(HttpMethod.POST, PUBLIC_POST_ENDPOINTS).permitAll()
                        .requestMatchers(HttpMethod.GET, API_DOCS).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**", "/actuator/info")
                        .permitAll()
                        // The administration area: administrators only. Each admin controller repeats this with @PreAuthorize, so
                        // moving or adding a controller can never open it by accident.
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated());
        return http.build();
    }

    /**
     * BCrypt, wrapped in a {@link DelegatingPasswordEncoder} so hashes are stored as {@code {bcrypt}$2a$10$...}. The id
     * prefix lets a stronger algorithm (e.g. Argon2) become the default later while existing hashes keep working.
     * Only BCrypt is registered on purpose: the stock factory would also accept legacy {@code {noop}} and {@code {MD5}}
     * hashes. A hash is 7 + 60 characters, which fits {@code users.password_hash VARCHAR(100)}.
     */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new DelegatingPasswordEncoder("bcrypt", Map.of("bcrypt", new BCryptPasswordEncoder()));
    }

    /**
     * Checks an e-mail address and password against the database for the login endpoint.
     *
     * <p>The suspended / locked checks run <em>after</em> the password has been verified (Spring's default runs them
     * before). Otherwise the answer to a wrong password would differ between a suspended account and an unknown one, and
     * anyone could find out which addresses have suspended accounts. A wrong password always looks the same.
     */
    @Bean
    AuthenticationManager authenticationManager(UserDetailsService userDetailsService, PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        provider.setPreAuthenticationChecks(user -> { });
        provider.setPostAuthenticationChecks(new AccountStatusUserDetailsChecker());
        return new ProviderManager(provider);
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(CorsProperties properties) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(properties.allowedOrigins());
        configuration.setAllowedMethods(properties.allowedMethods());
        configuration.setAllowedHeaders(properties.allowedHeaders());
        configuration.setAllowCredentials(properties.allowCredentials());
        configuration.setMaxAge(properties.maxAge());

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }
}
