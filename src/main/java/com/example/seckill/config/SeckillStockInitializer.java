package com.example.seckill.config;

import com.example.seckill.entity.SeckillGoods;
import com.example.seckill.service.SeckillGoodsService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class SeckillStockInitializer {

    private static final Logger log = LoggerFactory.getLogger(SeckillStockInitializer.class);

    private final SeckillGoodsService seckillGoodsService;
    private final StringRedisTemplate stringRedisTemplate;

    public SeckillStockInitializer(SeckillGoodsService seckillGoodsService,
                                   StringRedisTemplate stringRedisTemplate) {
        this.seckillGoodsService = seckillGoodsService;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @PostConstruct
    public void initStock() {
        List<SeckillGoods> goodsList = seckillGoodsService.listAll();
        for (SeckillGoods goods : goodsList) {
            stringRedisTemplate.opsForValue().set(
                    "seckill:stock:" + goods.getProductId(),
                    String.valueOf(goods.getStockCount())
            );
        }
        log.info("秒杀库存已预热到 Redis, count={}", goodsList.size());
    }
}
