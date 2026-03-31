package com.example.aicclab.config;

import com.example.aicclab.interceptor.LoginGuardInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {
    private final LoginGuardInterceptor loginGuardInterceptor;

    public WebMvcConfig(LoginGuardInterceptor loginGuardInterceptor) {
        this.loginGuardInterceptor = loginGuardInterceptor;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // 注意：allowCredentials(true) 和 allowedOrigins("*") 不能同时使用
        // 如果需要支持Session Cookie，需要明确指定允许的来源
        registry.addMapping("/**")
                .allowedOriginPatterns("*")  // 使用allowedOriginPatterns替代allowedOrigins，支持通配符且可以配合allowCredentials
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)  // 允许携带凭证（Session Cookie）
                .maxAge(3600);  // 预检请求缓存时间
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(loginGuardInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns(
                    "/login",
                    "/login.html",
                    "/api/auth/**",
                    "/assets/**",
                    "/css/**",
                    "/js/**",
                    "/images/**",
                    "/app.js",
                    "/index.html",
                    "/hub.html",
                    "/chat.html",
                    "/favicon.ico",
                    "/error/**"
                );
    }
}

