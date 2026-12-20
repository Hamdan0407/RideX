package com.ridex.gateway.driver;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

@RestControllerAdvice(basePackageClasses={AdminOnboardingController.class,DriverController.class})
public class OnboardingResponseNormalizer implements ResponseBodyAdvice<Object> {
    @Override public boolean supports(MethodParameter returnType,Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }
    @Override public Object beforeBodyWrite(Object body,MethodParameter returnType,MediaType contentType,
            Class<? extends HttpMessageConverter<?>> converterType,ServerHttpRequest request,ServerHttpResponse response) {
        return normalize(body);
    }
    private Object normalize(Object value) {
        if(value instanceof Map<?,?> source) {
            Map<String,Object> result=new LinkedHashMap<>();
            source.forEach((key,item)->result.put(String.valueOf(key).toLowerCase(Locale.ROOT),normalize(item)));
            return result;
        }
        if(value instanceof List<?> source)return source.stream().map(this::normalize).toList();
        return value;
    }
}
