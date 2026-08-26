package com.example.seckill.service;

public interface SeckillPathService {

    String createPath(Long userId, Long productId);

    boolean checkPath(Long userId, Long productId, String path);
}