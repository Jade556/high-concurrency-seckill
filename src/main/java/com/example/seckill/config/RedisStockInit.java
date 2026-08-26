package com.example.seckill.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.seckill.entity.SeckillGoods;
import com.example.seckill.mapper.SeckillGoodsMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class RedisStockInit implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(RedisStockInit.class);

    private final SeckillGoodsMapper seckillGoodsMapper;
    private final StringRedisTemplate stringRedisTemplate;

    public RedisStockInit(SeckillGoodsMapper seckillGoodsMapper,
                          StringRedisTemplate stringRedisTemplate) {
        this.seckillGoodsMapper = seckillGoodsMapper;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Override
    public void run(String... args) {
        List<SeckillGoods> goodsList = seckillGoodsMapper.selectList(new LambdaQueryWrapper<>());

        for (SeckillGoods goods : goodsList) {
            String key = "seckill:stock:" + goods.getProductId();
            stringRedisTemplate.opsForValue().set(key, String.valueOf(goods.getStockCount()));
            log.info("初始化Redis库存成功: {} = {}", key, goods.getStockCount());
        }
    }
}
