package aisafe.shared.infrastructure.resilience;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;

import java.net.http.HttpClient;

@Configuration
@EnableConfigurationProperties(ResilienceProperties.class)
public class ResilienceConfiguration {

    /**
     * HTTP client of the outbound calls: connect timeout and read timeout (the Timeout pattern).
     * With the {@code tls} profile it also presents this service's certificate (mTLS, A3 WP4).
     */
    @Bean
    public ClientHttpRequestFactory outboundRequestFactory(ResilienceProperties properties,
                                                           org.springframework.beans.factory.ObjectProvider<SslBundles> sslBundles,
                                                           @Value("${aisafe.tls.client-bundle:}") String clientBundle) {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(properties.connectTimeout());
        SslBundles bundles = sslBundles.getIfAvailable();
        if (clientBundle != null && !clientBundle.isBlank() && bundles != null) {
            builder.sslContext(bundles.getBundle(clientBundle).createSslContext());
        }
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(builder.build());
        factory.setReadTimeout(properties.timeout());
        return factory;
    }

    /** Without Spring (unit tests). */
    public ClientHttpRequestFactory outboundRequestFactory(ResilienceProperties properties) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(properties.timeout());
        return factory;
    }
}
