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
    void noAudienceConfiguredChecksTheIssuerOnly() {
        OAuth2TokenValidator<Jwt> v = DmsApiSecurityConfiguration.oidcValidator(Issuer, null);
        assertThat(v.validate(jwt(Issuer, List.of("anything"))).hasErrors()).isFalse();
        assertThat(v.validate(jwt("https://evil.example.test", List.of("anything"))).hasErrors()).isTrue();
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
    void decoderIsCreatedForAnIssuerWithoutContactingIt() {
        runner.withUserConfiguration(Base.class)
                .withPropertyValues("hitorro.dms.api.oidc.issuer-uri=" + Issuer, "hitorro.dms.api.oidc.audience=dms")
                .run(ctx -> assertThat(ctx.getBeansOfType(JwtDecoder.class)).containsOnlyKeys("dmsOidcJwtDecoder"));
    }
}
