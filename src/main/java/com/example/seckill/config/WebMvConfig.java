package com.example.seckill.config;

import com.example.seckill.interceptor.LoginInterceptor;
import com.example.seckill.service.UserService;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
 class WebMvcConfig implements WebMvcConfigurer {

    private final UserService userService;

    public WebMvcConfig(UserService userService) {
        this.userService = userService;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // /seckill/result 也需登录态：其处理器依赖拦截器写入的 UserContext(getCurrentUser)，
        // 若排除该路径则 UserContext 为空、必返回 401，登录用户也无法轮询结果。
        registry.addInterceptor(new LoginInterceptor(userService))
                .addPathPatterns("/seckill/**");
    }
}