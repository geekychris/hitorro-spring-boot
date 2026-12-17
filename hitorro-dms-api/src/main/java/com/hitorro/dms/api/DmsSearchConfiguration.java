package com.hitorro.dms.api;

import com.hitorro.basedms.search.SearchIndex;
import com.hitorro.basedms.search.SearchIndexer;
import com.hitorro.basedms.search.SearchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Starts the search index with the API: opens it where {@code hitorro.dms.api.search.index-path} says, makes basedms
 * keep it current after every commit, and optionally builds it in the background when it is empty.
 */
@Configuration(proxyBeanMethods = false)
public class DmsSearchConfiguration {

    @Bean
    public SearchLifecycle dmsSearchLifecycle(DmsApiProperties properties) {
        return new SearchLifecycle(properties.getSearch());
    }

    public static class SearchLifecycle implements InitializingBean, DisposableBean {
        private static final Logger log = LoggerFactory.getLogger(SearchLifecycle.class);
        private final DmsApiProperties.Search settings;

        SearchLifecycle(DmsApiProperties.Search settings) {
            this.settings = settings;
        }

        @Override
        public void afterPropertiesSet() {
            SearchIndex index = SearchIndex.configure(settings.getIndexPath());
            SearchService.setMaxCandidates(settings.getMaxCandidates());
            SearchIndexer.install();
            if (settings.isAutoBootstrap() && index.size() == 0) {
                Thread t = new Thread(() -> {
                    try {
                        log.info("search index is empty: building it from the database");
                        log.info("search index built: {} objects", SearchIndexer.reindexAll());
                    } catch (RuntimeException e) {
                        log.error("search index could not be built: {}", e.getMessage());
                    }
                }, "dms-search-bootstrap");
                t.setDaemon(true);
                t.start();
            }
        }

        @Override
        public void destroy() {
            SearchIndexer.uninstall();
        }
    }
}
