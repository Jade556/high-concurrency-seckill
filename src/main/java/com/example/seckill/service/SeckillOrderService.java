package com.example.seckill.service;

import com.example.seckill.entity.SeckillOrder;

public interface SeckillOrderService {
    SeckillOrder getByUserIdAndProductId(Long userId, Long productId);
    void save(SeckillOrder seckillOrder);

    /**
     * 已生成的秒杀订单数。对账时用于校验 Redis 库存 + 订单数 == 初始库存。
     */
    long countByProductId(Long productId);
}
