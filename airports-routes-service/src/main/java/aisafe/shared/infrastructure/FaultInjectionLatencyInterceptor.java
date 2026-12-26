package aisafe.shared.infrastructure;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class FaultInjectionLatencyInterceptor implements HandlerInterceptor {

    private final long latencyMillis;

    public FaultInjectionLatencyInterceptor(
            @Value("${aisafe.fault-injection.latency-ms:0}") long latencyMillis) {
        this.latencyMillis = Math.max(0, latencyMillis);
    }

    @Override
    public boolean preHandle(HttpServletRequest request,
                             HttpServletResponse response,
                             Object handler) throws Exception {
        if (latencyMillis > 0 && isFlightOperationsDependency(request)) {
            Thread.sleep(latencyMillis);
        }
        return true;
    }

    private boolean isFlightOperationsDependency(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/api/routes/")
                || path.startsWith("/api/v1/routes/")
                || path.startsWith("/api/v2/routes/")
                || path.startsWith("/api/airports/")
                || path.startsWith("/api/v1/airports/")
                || path.startsWith("/api/v2/airports/");
    }
}
