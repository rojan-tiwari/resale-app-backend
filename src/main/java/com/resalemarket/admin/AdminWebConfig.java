package com.resalemarket.admin;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Puts {@link AdminAccessInterceptor} in front of every administration endpoint. */
@Configuration
class AdminWebConfig implements WebMvcConfigurer {

    private final AdminAccessInterceptor accessInterceptor;

    AdminWebConfig(AdminAccessInterceptor accessInterceptor) {
        this.accessInterceptor = accessInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(accessInterceptor).addPathPatterns("/api/v1/admin/**");
    }
}
