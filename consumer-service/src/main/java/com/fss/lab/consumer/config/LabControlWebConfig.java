package com.fss.lab.consumer.config;

import com.fss.lab.consumer.common.LabTokenInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@ConditionalOnProperty(name = "lab.scenarios-enabled", havingValue = "true")
public class LabControlWebConfig implements WebMvcConfigurer {

    private final String token;

    public LabControlWebConfig(@Value("${lab.control-token:}") String token) {
        this.token = "CHANGE_ME".equals(token) ? "" : token;   // token mẫu coi như chưa cấu hình → fail closed
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new LabTokenInterceptor(token)).addPathPatterns("/api/v1/control/**");
    }
}
