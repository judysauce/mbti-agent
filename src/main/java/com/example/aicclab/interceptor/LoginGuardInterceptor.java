package com.example.aicclab.interceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;

@Component
public class LoginGuardInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String path = request.getRequestURI();
        
        // 放行路径
        if (shouldAllow(path)) {
            return true;
        }
        
        // 检查 session
        HttpSession session = request.getSession(false);
        String userId = session != null ? (String) session.getAttribute("userId") : null;
        
        if (userId == null) {
            // 未登录
            if (path.startsWith("/api/")) {
                // API 请求返回 401 JSON
                return handleApiUnauthorized(response);
            } else {
                // 页面请求重定向到登录页
                // 使用绝对路径，确保在HTTPS代理环境下正确工作
                String redirectUrl = request.getScheme() + "://" + request.getServerName() 
                    + (request.getServerPort() == 80 || request.getServerPort() == 443 ? "" : ":" + request.getServerPort())
                    + "/login";
                response.sendRedirect(redirectUrl);
                return false;
            }
        }
        
        // 已登录，放行
        return true;
    }
    
    /**
     * 判断是否应该放行
     */
    private boolean shouldAllow(String path) {
        // 根路径和登录页面
        if (path.equals("/") || path.equals("/login") || path.equals("/login.html")) {
            return true;
        }
        
        // 认证相关 API
        if (path.startsWith("/api/auth/")) {
            return true;
        }
        
        // 静态资源
        if (path.startsWith("/assets/") || 
            path.startsWith("/css/") || 
            path.startsWith("/js/") || 
            path.startsWith("/images/") ||
            path.equals("/app.js") ||
            path.equals("/index.html") ||
            path.equals("/hub.html") ||
            path.equals("/chat.html") ||
            path.equals("/favicon.ico")) {
            return true;
        }
        
        // 错误页面
        if (path.startsWith("/error")) {
            return true;
        }
        
        return false;
    }
    
    /**
     * 处理 API 未授权
     */
    private boolean handleApiUnauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"error\":\"UNAUTHORIZED\",\"message\":\"请先登录\"}");
        response.getWriter().flush();
        return false;
    }
}

