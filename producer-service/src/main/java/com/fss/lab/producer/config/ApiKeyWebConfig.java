package com.fss.lab.producer.config;

import com.fss.lab.producer.common.ApiKeyInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Nếu lab.api-key được đặt (biến LAB_API_KEY), mọi /api/** (trừ /api/v1/control/**, đã có X-Lab-Token) yêu cầu X-Api-Key.
 * Giá trị mẫu "CHANGE_ME" bị coi là cấu hình sai → từ chối tất cả (fail closed). Actuator và Swagger không bị ảnh hưởng.
 */
@Configuration
public class ApiKeyWebConfig implements WebMvcConfigurer {

    private final String key;

    public ApiKeyWebConfig(@Value("${lab.api-key:}") String key) {
        this.key = key == null ? "" : key.trim();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if (key.isEmpty()) {
            return;   // opt-in: không bật
        }
        String effective = "CHANGE_ME".equals(key) ? "" : key;
        registry.addInterceptor(new ApiKeyInterceptor(effective))
                .addPathPatterns("/api/**").excludePathPatterns("/api/v1/control/**");
    }
}
