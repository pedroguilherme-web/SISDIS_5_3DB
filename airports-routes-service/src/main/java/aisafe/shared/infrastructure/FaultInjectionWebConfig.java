package aisafe.shared.infrastructure;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class FaultInjectionWebConfig implements WebMvcConfigurer {

    private final FaultInjectionLatencyInterceptor interceptor;

    public FaultInjectionWebConfig(FaultInjectionLatencyInterceptor interceptor) {
        this.interceptor = interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor);
    }
}
