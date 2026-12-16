package com.banking.apigateway.config;

import io.netty.resolver.DefaultAddressResolverGroup;
import org.springframework.boot.autoconfigure.data.redis.ClientResourcesBuilderCustomizer;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Forces Reactor Netty and Lettuce to use the JVM's native DNS resolver instead of Netty's
 * async UDP DNS client, avoiding container DNS resolution stalls against Docker's 127.0.0.11 resolver.
 */
@Configuration
public class GatewayNetworkConfig {

    @Bean
    public ClientResourcesBuilderCustomizer lettuceJvmDnsCustomizer() {
        return builder -> builder.addressResolverGroup(DefaultAddressResolverGroup.INSTANCE);
    }

    @Bean
    public HttpClientCustomizer gatewayHttpClientDnsCustomizer() {
        return httpClient -> httpClient.resolver(DefaultAddressResolverGroup.INSTANCE);
    }
}
