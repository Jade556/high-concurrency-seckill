package com.example.seckill.service;

import com.example.seckill.entity.SeckillGoods;

import java.util.List;

public interface SeckillGoodsService {
    SeckillGoods getByProductId(Long productId);

    boolean reduceStock(Long productId);

    boolean increaseStock(Long productId);

    boolean isInSeckillTime(Long productId);

    List<SeckillGoods> listAll();
}