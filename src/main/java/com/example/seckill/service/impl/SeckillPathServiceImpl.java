package com.example.seckill.service.impl;

import com.example.seckill.common.SeckillRedisKeys;
import com.example.seckill.service.SeckillPathService;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class SeckillPathServiceImpl implements SeckillPathService {

    private final StringRedisTemplate stringRedisTemplate;

    public SeckillPathServiceImpl(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Override
    public String createPath(Long userId, Long productId) {
        String path = UUID.randomUUID().toString().replace("-", "");
        String key = buildPathKey(userId, productId);
        stringRedisTemplate.opsForValue().set(key, path, 5, TimeUnit.MINUTES);
        return path;
    }

    @Override
    public boolean checkPath(Long userId, Long productId, String path) {
        String key = buildPathKey(userId, productId);
        String realPath = stringRedisTemplate.opsForValue().get(key);
        return realPath != null && realPath.equals(path);
    }

    private String buildPathKey(Long userId, Long productId) {
        return SeckillRedisKeys.PATH_KEY_PREFIX + userId + ":" + productId;
    }
}