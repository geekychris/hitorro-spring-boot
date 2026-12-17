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

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The audience and issuer rules of the site's OIDC decoder, without any network. */
class DmsApiOidcDecoderTest {
    private static final String Issuer = "https://auth.example.test";

    private static Jwt jwt(String issuer, List<String> aud) {
        return new Jwt("t", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "none"),
                Map.of("sub", "s", "iss", issuer, "aud", aud));
    }

    @Test
    void audienceDmsAndIssuerAreAccepted() {
        OAuth2TokenValidator<Jwt> v = DmsApiSecurityConfiguration.oidcValidator(Issuer, "dms");
        assertThat(v.validate(jwt(Issuer, List.of("dms"))).hasErrors()).isFalse();
        assertThat(v.validate(jwt(Issuer, List.of("other", "dms"))).hasErrors()).isFalse();
    }

    @Test
    void wrongAudienceOrIssuerIsRejected() {
        OAuth2TokenValidator<Jwt> v = DmsApiSecurityConfiguration.oidcValidator(Issuer, "dms");
        assertThat(v.validate(jwt(Issuer, List.of("labelhive"))).hasErrors()).isTrue();
        assertThat(v.validate(jwt("https://evil.example.test", List.of("dms"))).hasErrors()).isTrue();
    }

    @Test
    void anAudienceIsRequired() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> DmsApiSecurityConfiguration.oidcValidator(Issuer, null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> DmsApiSecurityConfiguration.oidcValidator(Issuer, " "));
    }

    @Test
    void backchannelKeepsThePathAndMovesTheOrigin() {
        assertThat(DmsApiSecurityConfiguration.rebase("https://auth.example.test/oidc/keys?x=1", "https://auth.example.test:8443"))
                .isEqualTo("https://auth.example.test:8443/oidc/keys?x=1");
        assertThat(DmsApiSecurityConfiguration.rebase("https://auth.example.test/oidc/keys", "http://10.0.0.5"))
                .isEqualTo("http://10.0.0.5/oidc/keys");
    }

    @Test
    void backchannelDiscoveryMustNameTheIssuer() throws Exception {
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        String[] doc = {""};
        server.createContext("/.well-known/openid-configuration", ex -> {
            byte[] b = doc[0].getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        try {
            String back = "http://127.0.0.1:" + server.getAddress().getPort();
            doc[0] = "{\"issuer\":\"" + Issuer + "\",\"jwks_uri\":\"" + Issuer + "/oidc/keys\"}";
            assertThat(DmsApiSecurityConfiguration.jwksThroughBackchannel(Issuer, back)).isEqualTo(back + "/oidc/keys");
            doc[0] = "{\"issuer\":\"https://evil.example.test\",\"jwks_uri\":\"https://evil.example.test/keys\"}";
            org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                    () -> DmsApiSecurityConfiguration.jwksThroughBackchannel(Issuer, back));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void expiredTokenIsRejected() {
        OAuth2TokenValidator<Jwt> v = DmsApiSecurityConfiguration.oidcValidator(Issuer, "dms");
        Jwt old = new Jwt("t", Instant.now().minusSeconds(900), Instant.now().minusSeconds(600), Map.of("alg", "none"),
                Map.of("sub", "s", "iss", Issuer, "aud", List.of("dms")));
        assertThat(v.validate(old).hasErrors()).isTrue();
    }

    @Configuration(proxyBeanMethods = false)
    static class OwnDecoder {
        @Bean
        JwtDecoder own() {
            return t -> null;
        }
    }

    /** only the decoder bean of the security configuration, without the filter chains */
    @Configuration(proxyBeanMethods = false)
    @org.springframework.boot.context.properties.EnableConfigurationProperties(DmsApiProperties.class)
    @Import(DmsApiSecurityConfiguration.class)
    @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
    static class Base {
        @Bean
        com.hitorro.dms.api.security.DmsSessions sessions() {
            return new com.hitorro.dms.api.security.DmsSessions(() -> null);
        }
    }

    private final org.springframework.boot.test.context.runner.WebApplicationContextRunner runner =
            new org.springframework.boot.test.context.runner.WebApplicationContextRunner();

    @Test
    void noDecoderWithoutAnIssuer() {
        runner.withUserConfiguration(Base.class).run(ctx -> assertThat(ctx.getBeansOfType(JwtDecoder.class)).isEmpty());
    }

    @Test
    void applicationsOwnDecoderWins() {
        runner.withUserConfiguration(OwnDecoder.class, Base.class)
                .withPropertyValues("hitorro.dms.api.oidc.issuer-uri=" + Issuer)
                .run(ctx -> assertThat(ctx.getBeansOfType(JwtDecoder.class)).containsOnlyKeys("own"));
    }

    @Test
    void anIssuerWithoutAudienceDoesNotStart() {
        runner.withUserConfiguration(Base.class)
                .withPropertyValues("hitorro.dms.api.oidc.issuer-uri=" + Issuer)
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void decoderIsCreatedForAnIssuerWithoutContactingIt() {
        runner.withUserConfiguration(Base.class)
                .withPropertyValues("hitorro.dms.api.oidc.issuer-uri=" + Issuer, "hitorro.dms.api.oidc.audience=dms")
                .run(ctx -> assertThat(ctx.getBeansOfType(JwtDecoder.class)).containsOnlyKeys("dmsOidcJwtDecoder"));
    }
}
