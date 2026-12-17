/*
 * Copyright (c) 2006-2025 Chris Collins
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.hitorro.dms.api;

import com.hitorro.dms.api.security.ApiTokenAuthenticationProvider;
import com.hitorro.dms.api.security.DmsAuthentication;
import com.hitorro.dms.api.security.DmsJwtAuthenticationConverter;
import com.hitorro.dms.api.security.DmsOidcProvisioner;
import com.hitorro.dms.api.security.DmsSessions;
import com.hitorro.dms.api.security.DmsUserMapper;
import com.hitorro.dms.api.web.DmsSessionFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * The security of {@code /api/v1/**} only: a stateless resource server that accepts OIDC JWTs and {@code hdms_} API
 * tokens as bearer tokens. Other paths of the host application are left to the application's own security.
 */
@Configuration(proxyBeanMethods = false)
public class DmsApiSecurityConfiguration {
    static final String Unauthenticated = "{\"error\":\"unauthenticated\",\"message\":\"Authentication is required\"}";
    static final String Forbidden = "{\"error\":\"forbidden\",\"message\":\"Not permitted\"}";

    @Bean
    public DmsUserMapper dmsUserMapper(DmsSessions sessions, ObjectProvider<DmsApiProperties> properties,
                                       ObjectProvider<DmsOidcProvisioner> provisioner) {
        DmsApiProperties props = properties.getIfAvailable();
        DmsOidcProvisioner p = provisioner.getIfAvailable();
        if (p == null && props != null) {
            p = new DmsOidcProvisioner(props.getOidc().getProvisioning());
        }
        return new DmsUserMapper(sessions, p, props == null ? null : props.getOidc());
    }

    /**
     * Verifies JWTs of the configured issuer ({@code hitorro.dms.api.oidc.issuer-uri}, keys found through its OIDC
     * discovery document) and that the token was issued for this application ({@code audience}, required). Created
     * only when an issuer is configured and the application declares no decoder of its own.
     */
    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    @ConditionalOnProperty(prefix = "hitorro.dms.api.oidc", name = "issuer-uri")
    public JwtDecoder dmsOidcJwtDecoder(DmsApiProperties properties) {
        DmsApiProperties.Oidc oidc = properties.getOidc();
        if (oidc.getAudience() == null || oidc.getAudience().isBlank()) {
            // fail closed: without it, an ID token the issuer made for any other application would sign in here
            throw new IllegalStateException("hitorro.dms.api.oidc.issuer-uri is set without hitorro.dms.api.oidc.audience;"
                    + " set it to this application's client id (for example dms)");
        }
        String issuer = oidc.getIssuerUri();
        OAuth2TokenValidator<Jwt> validator = oidcValidator(issuer, oidc.getAudience());
        // lazy: the issuer's discovery document is read at the first token (and retried after a failure), so the
        // DMS starts even when the issuer is briefly down
        String backchannel = oidc.getBackchannelUrl();
        return new org.springframework.security.oauth2.jwt.SupplierJwtDecoder(() -> {
            NimbusJwtDecoder decoder = backchannel == null || backchannel.isBlank()
                    ? JwtDecoders.fromIssuerLocation(issuer)
                    : NimbusJwtDecoder.withJwkSetUri(jwksThroughBackchannel(issuer, backchannel)).build();
            decoder.setJwtValidator(validator);
            return decoder;
        });
    }

    /**
     * The issuer's JWKS URL, read from its discovery document at the back channel (the same provider on another
     * origin, such as the site proxy's LAN port), with the URL's origin moved to the back channel. The document must
     * name the configured issuer; tokens are still checked against it.
     */
    static String jwksThroughBackchannel(String issuer, String backchannel) {
        try {
            String base = trimSlash(backchannel.trim());
            java.net.http.HttpClient http = java.net.http.HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(10)).build();
            java.net.http.HttpResponse<String> res = http.send(java.net.http.HttpRequest.newBuilder(
                            java.net.URI.create(base + "/.well-known/openid-configuration"))
                    .timeout(java.time.Duration.ofSeconds(10)).header("Accept", "application/json").GET().build(),
                    java.net.http.HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                throw new IllegalStateException("OIDC discovery at the back channel answered " + res.statusCode());
            }
            java.util.Map<String, Object> doc = com.nimbusds.jose.util.JSONObjectUtils.parse(res.body());
            if (!trimSlash(issuer).equals(trimSlash(String.valueOf(doc.get("issuer"))))) {
                throw new IllegalStateException("the discovery document at the back channel is for another issuer");
            }
            Object jwks = doc.get("jwks_uri");
            if (!(jwks instanceof String j) || j.isBlank()) {
                throw new IllegalStateException("the discovery document has no jwks_uri");
            }
            return rebase(j, base);
        } catch (java.io.IOException | java.text.ParseException e) {
            throw new IllegalStateException("OIDC discovery at the back channel failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OIDC discovery at the back channel was interrupted", e);
        }
    }

    /** {@code uri} on the origin of {@code backchannel}, path and query kept. */
    static String rebase(String uri, String backchannel) {
        java.net.URI u = java.net.URI.create(uri);
        java.net.URI b = java.net.URI.create(backchannel);
        if (b.getScheme() == null || b.getHost() == null) {
            throw new IllegalStateException("hitorro.dms.api.oidc.backchannel-url is not an absolute URL");
        }
        String origin = b.getScheme() + "://" + b.getHost() + (b.getPort() < 0 ? "" : ":" + b.getPort());
        return origin + (u.getRawPath() == null ? "" : u.getRawPath()) + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
    }

    private static String trimSlash(String v) {
        return v.endsWith("/") ? v.substring(0, v.length() - 1) : v;
    }

    /** timestamps, issuer and audience (required) */
    public static OAuth2TokenValidator<Jwt> oidcValidator(String issuer, String audience) {
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("an audience is required");
        }
        OAuth2TokenValidator<Jwt> defaults = JwtValidators.createDefaultWithIssuer(issuer);
        OAuth2TokenValidator<Jwt> aud = jwt -> jwt.getAudience() != null && jwt.getAudience().contains(audience)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "The audience is not " + audience, null));
        return new DelegatingOAuth2TokenValidator<>(defaults, aud);
    }

    /**
     * Precedence of the public-spec chain: {@code Ordered.HIGHEST_PRECEDENCE + 10}, ahead of any application chain
     * (Spring Boot's own default chain is at {@code SecurityProperties.BASIC_AUTH_ORDER}, {@code LOWEST_PRECEDENCE - 5}).
     * It matches only the DMS group's spec URLs, so it takes nothing else from the application.
     */
    public static final int SpecChainOrder = Ordered.HIGHEST_PRECEDENCE + 10;

    /**
     * The OpenAPI description of the DMS group ({@code <springdoc.api-docs.path>/dms-v1}, default
     * {@code /v3/api-docs/dms-v1}; also the {@code .yaml} forms) is public by design: it describes the API and holds
     * no data, and generating clients needs it before they have a token. A request that carries a bearer token is
     * answered the same way; the token is not checked. The chain runs at {@link #SpecChainOrder}, ahead of an
     * application's own catch-all chain, and matches only those URLs.
     */
    @Bean
    @Order(SpecChainOrder)
    public SecurityFilterChain dmsApiSpecSecurityFilterChain(HttpSecurity http, Environment environment) throws Exception {
        String base = environment.getProperty("springdoc.api-docs.path", "/v3/api-docs");
        if (base.length() > 1 && base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        http
                .securityMatcher(base + "/dms-v1", base + "/dms-v1.yaml", base + ".yaml/dms-v1")
                .csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    @Order(100)
    public SecurityFilterChain dmsApiSecurityFilterChain(HttpSecurity http, DmsSessions sessions, DmsUserMapper mapper,
                                                         ObjectProvider<JwtDecoder> jwtDecoder) throws Exception {
        ApiTokenAuthenticationProvider apiTokens = new ApiTokenAuthenticationProvider(sessions);
        AuthenticationManager apiTokenManager = new ProviderManager(apiTokens);
        AuthenticationManager jwtManager = jwtManager(jwtDecoder.getIfAvailable(), mapper);
        BearerTokenAuthenticationEntryPoint entryPoint = new BearerTokenAuthenticationEntryPoint();
        // 401 with a JSON body that says no more than "authenticate"
        org.springframework.security.web.AuthenticationEntryPoint unauthenticated = (request, response, e) -> {
            entryPoint.commence(request, new JsonOnly(response), e);
            writeJson(response, HttpServletResponse.SC_UNAUTHORIZED, Unauthenticated);
        };

        http
                .securityMatcher("/api/v1/**")
                .csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.OPTIONS, "/api/v1/**").permitAll()
                        .anyRequest().hasAuthority(DmsAuthentication.UserAuthority))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler((request, response, ex) -> writeJson(response, HttpServletResponse.SC_FORBIDDEN, Forbidden)))
                .oauth2ResourceServer(o -> o
                        .bearerTokenResolver(new DefaultBearerTokenResolver())
                        .authenticationEntryPoint(unauthenticated)
                        .authenticationManagerResolver((HttpServletRequest request) -> {
                            String token = new DefaultBearerTokenResolver().resolve(request);
                            return com.hitorro.base.objects.ApiToken.looksLikeToken(token) ? apiTokenManager : jwtManager;
                        }))
                .addFilterAfter(new DmsSessionFilter(sessions), AuthorizationFilter.class);
        return http.build();
    }

    /** JWT validation; with no decoder configured every JWT is refused (an API-token only setup). */
    private static AuthenticationManager jwtManager(JwtDecoder decoder, DmsUserMapper mapper) {
        if (decoder == null) {
            return authentication -> {
                throw new org.springframework.security.oauth2.core.OAuth2AuthenticationException(
                        new org.springframework.security.oauth2.core.OAuth2Error("invalid_token", "JWT login is not configured", null));
            };
        }
        JwtAuthenticationProvider provider = new JwtAuthenticationProvider(decoder);
        provider.setJwtAuthenticationConverter(new DmsJwtAuthenticationConverter(mapper));
        return new ProviderManager(provider);
    }

    private static void writeJson(HttpServletResponse response, int status, String body) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(body);
        response.getWriter().flush();
    }

    /** lets the standard entry point set its WWW-Authenticate header without it writing the response */
    private static final class JsonOnly extends jakarta.servlet.http.HttpServletResponseWrapper {
        JsonOnly(HttpServletResponse response) {
            super(response);
        }

        @Override
        public void setStatus(int sc) {
            // the caller writes the status
        }

        @Override
        public void sendError(int sc, String msg) {
        }

        @Override
        public void sendError(int sc) {
        }
    }
}
