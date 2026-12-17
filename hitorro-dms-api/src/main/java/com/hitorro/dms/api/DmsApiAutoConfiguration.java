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

import com.hitorro.dms.api.security.DmsSessions;
import com.hitorro.dms.api.v1.ApiExceptionHandler;
import com.hitorro.dms.api.v1.ContentsController;
import com.hitorro.dms.api.v1.FilingController;
import com.hitorro.dms.api.v1.FoldersController;
import com.hitorro.dms.api.v1.RenditionsController;
import com.hitorro.dms.api.v1.ObjectsController;
import com.hitorro.dms.api.v1.VersionsController;
import com.hitorro.spring.autoconfigure.dms.DMSAutoConfiguration;
import com.hitorro.spring.autoconfigure.dms.DMSSessionFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * The DMS REST API v1. Off unless {@code hitorro.dms.api.enabled=true}.
 */
@AutoConfiguration(after = DMSAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "hitorro.dms.api", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(DmsApiProperties.class)
@Import({DmsApiSecurityConfiguration.class, DmsApiOpenApiConfiguration.class, ObjectsController.class, VersionsController.class, ContentsController.class, FoldersController.class, FilingController.class, RenditionsController.class, com.hitorro.dms.api.v1.PrimaryContentController.class, com.hitorro.dms.api.v1.SearchController.class, com.hitorro.dms.api.v1.AdminFilesController.class, DmsSearchConfiguration.class,
        com.hitorro.dms.api.v1.AclController.class, com.hitorro.dms.api.v1.LabelsController.class, com.hitorro.dms.api.v1.AuditController.class,
        com.hitorro.dms.api.v1.ChildrenController.class, com.hitorro.dms.api.v1.StructureController.class,
        com.hitorro.dms.api.v1.AssembliesController.class, com.hitorro.dms.api.v1.LifecycleController.class,
        com.hitorro.dms.api.v1.ObjectAssembliesController.class, com.hitorro.dms.api.v1.TransformationsController.class,
        com.hitorro.dms.api.v1.SessionController.class,
        ApiExceptionHandler.class})
public class DmsApiAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(DMSSessionFactory.class)
    public DmsSessions dmsSessions(DMSSessionFactory factory) {
        return new DmsSessions(factory);
    }
}
