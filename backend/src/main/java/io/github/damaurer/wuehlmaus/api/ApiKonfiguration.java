package io.github.damaurer.wuehlmaus.api;

import io.github.damaurer.wuehlmaus.WuehlmausAnwendung;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerTypePredicate;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Stellt allen eigenen Controllern {@code /api} voran, nur das leitet nginx weiter. */
@Configuration(proxyBeanMethods = false)
class ApiKonfiguration implements WebMvcConfigurer {

    @Override
    public void configurePathMatch(PathMatchConfigurer pfade) {
        pfade.addPathPrefix("/api", HandlerTypePredicate.forBasePackageClass(WuehlmausAnwendung.class));
    }
}
