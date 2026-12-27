package com.saas.subscription.config;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class RestClientConfig {

    @Bean
    public RestClient billingRestClient(@Value("${billing.service.url}") String billingUrl) {
        return RestClient.builder()
                .baseUrl(billingUrl)
                .requestInterceptor((request, body, execution) -> {
                    if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
                        String auth = attrs.getRequest().getHeader("Authorization");
                        if (auth != null) {
                            request.getHeaders().set("Authorization", auth);
                        }
                    }
                    return execution.execute(request, body);
                })
                .build();
    }
}
