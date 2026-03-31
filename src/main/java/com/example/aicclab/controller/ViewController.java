package com.example.aicclab.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class ViewController {
    /**
     * 返回登录页面
     * GET /login
     */
    @GetMapping("/login")
    public String loginPage() {
        return "forward:/login.html";
    }
    
    /**
     * 返回主页（根路径重定向到 /hub）
     * GET /
     */
    @GetMapping("/")
    public String root() {
        // 直接返回hub页面，让拦截器处理登录检查
        // 如果未登录，拦截器会重定向到/login
        return "forward:/hub.html";
    }
    
    /**
     * 返回分身管理页面
     * GET /hub
     */
    @GetMapping("/hub")
    public String hubPage() {
        return "forward:/hub.html";
    }
    
    /**
     * 返回对话工作台页面
     * GET /chat
     */
    @GetMapping("/chat")
    public String chatPage() {
        return "forward:/chat.html";
    }
}

