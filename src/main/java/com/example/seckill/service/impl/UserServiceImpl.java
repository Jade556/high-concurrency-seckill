package com.example.seckill.service.impl;

import com.example.seckill.entity.User;
import com.example.seckill.service.UserService;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class UserServiceImpl implements UserService {

    private static final String LOGIN_TOKEN_PREFIX = "login:token:";

    private final StringRedisTemplate stringRedisTemplate;

    public UserServiceImpl(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Override
    public User login(Long userId) {
        String token = UUID.randomUUID().toString().replace("-", "");
        String tokenKey = LOGIN_TOKEN_PREFIX + token;

        stringRedisTemplate.opsForValue().set(tokenKey, String.valueOf(userId), 30, TimeUnit.MINUTES);

        return new User(userId, token);
    }

    @Override
    public User getByToken(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }

        String tokenKey = LOGIN_TOKEN_PREFIX + token;
        String userIdStr = stringRedisTemplate.opsForValue().get(tokenKey);
        if (userIdStr == null) {
            return null;
        }

        stringRedisTemplate.expire(tokenKey, 30, TimeUnit.MINUTES);

        User user = new User();
        user.setId(Long.valueOf(userIdStr));
        user.setToken(token);
        return user;
    }
}