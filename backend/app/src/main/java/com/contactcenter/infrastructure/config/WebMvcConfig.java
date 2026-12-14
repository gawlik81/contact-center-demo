package com.contactcenter.infrastructure.config;

import com.contactcenter.api.PagingParamsInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Spring MVC customisation: central paging parameter validation (BE-295). */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new PagingParamsInterceptor()).addPathPatterns("/api/**");
    }
}
