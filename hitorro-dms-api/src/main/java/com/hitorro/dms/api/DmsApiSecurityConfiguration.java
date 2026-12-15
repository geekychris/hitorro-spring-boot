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
import com.hitorro.dms.api.security.DmsSessions;
import com.hitorro.dms.api.security.DmsUserMapper;
import com.hitorro.dms.api.web.DmsSessionFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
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
    public DmsUserMapper dmsUserMapper(DmsSessions sessions) {
        return new DmsUserMapper(sessions);
    }

    /**
     * The OpenAPI description ({@code /v3/api-docs/dms-v1}, also {@code .yaml}) is public by design: it describes the
     * API and holds no data, and generating clients needs it before they have a token. A request that carries a bearer
     * token is answered the same way; the token is not checked.
     */
    @Bean
    @Order(99)
    public SecurityFilterChain dmsApiSpecSecurityFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml", "/v3/api-docs.yaml/**")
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
