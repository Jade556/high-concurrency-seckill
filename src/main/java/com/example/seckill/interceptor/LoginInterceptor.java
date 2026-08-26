package com.example.seckill.interceptor;

import com.example.seckill.common.Result;
import com.example.seckill.common.UserContext;
import com.example.seckill.entity.User;
import com.example.seckill.service.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

public class LoginInterceptor implements HandlerInterceptor {

    private final UserService userService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public LoginInterceptor(UserService userService) {
        this.userService = userService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {

        String token = request.getHeader("token");
        if (token == null || token.isBlank()) {
            writeUnauthorized(response, "未登录或 token 缺失");
            return false;
        }

        User user = userService.getByToken(token);
        if (user == null) {
            writeUnauthorized(response, "登录已失效，请重新登录");
            return false;
        }

        UserContext.setUser(user);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        UserContext.clear();
    }

    private void writeUnauthorized(HttpServletResponse response, String message) throws Exception {
        response.setStatus(401);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        Result<String> result = Result.fail(401, message);
        response.getWriter().write(objectMapper.writeValueAsString(result));
    }
}