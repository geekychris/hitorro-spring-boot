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

import com.hitorro.dms.api.v1.ObjectsController;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/** The API is opt-in: without hitorro.dms.api.enabled=true the module adds nothing to an application. */
class DmsApiAutoConfigurationTest {
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DmsApiAutoConfiguration.class));

    @Test
    void offByDefault() {
        runner.run(ctx -> assertThat(ctx).doesNotHaveBean(ObjectsController.class));
    }

    @Test
    void offWhenExplicitlyDisabled() {
        runner.withPropertyValues("hitorro.dms.api.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(ObjectsController.class));
    }

    @Test
    void oidcPropertiesBindWithSafeDefaults() {
        DmsApiProperties p = new DmsApiProperties();
        assertThat(p.getOidc().getIssuerUri()).isNull();
        assertThat(p.getOidc().getProvisioning().isEnabled()).isFalse();
        assertThat(p.getOidc().getProvisioning().getDefaultRoles()).containsExactly("user");
        runner.withPropertyValues("hitorro.dms.api.oidc.issuer-uri=https://auth.example.test")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(ObjectsController.class));
    }
}
