package com.benjsicam.blog.gateway.http;

import com.benjsicam.blog.gateway.GatewayProperties;
import com.benjsicam.blog.platform.RequestIds;
import io.micrometer.common.KeyValue;
import io.micrometer.observation.ObservationFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.FormatterRegistry;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * How Spring MVC reads requests: the API's enums in query strings, and no query parameter it does
 * not know. Each request's span carries its request id.
 */
@Configuration(proxyBeanMethods = false)
public class WebConfiguration implements WebMvcConfigurer {

    @Bean
    ClientAddresses clientAddresses(GatewayProperties properties) {
        return new ClientAddresses(properties.trustProxy());
    }

    /**
     * Tags the span of each HTTP request with its request id, which the error responses and logs
     * show.
     */
    @Bean
    ObservationFilter requestIdObservationFilter() {
        return context -> {
            if (context instanceof ServerRequestObservationContext server
                    && server.getCarrier() != null) {
                Object requestId =
                        server.getCarrier()
                                .getAttribute(RequestTrackingFilter.REQUEST_ID_ATTRIBUTE);
                if (requestId != null) {
                    context.addHighCardinalityKeyValue(
                            KeyValue.of(RequestIds.SPAN_ATTRIBUTE, requestId.toString()));
                }
            }
            return context;
        };
    }

    @Override
    public void addFormatters(FormatterRegistry registry) {
        registry.addConverterFactory(new ApiEnumConverterFactory());
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new UnknownParameterInterceptor());
    }
}
