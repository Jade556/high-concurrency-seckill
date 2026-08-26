package com.example.seckill.metrics;

import com.example.seckill.common.SeckillRedisKeys;
import com.example.seckill.entity.SeckillGoods;
import com.example.seckill.service.SeckillGoodsService;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 为每个秒杀商品注册 redis/db/diff 三个 Gauge。
 * Gauge 的值通过定时刷新到 AtomicLong，避免每次抓取都打 Redis/DB。
 */
@Component
public class SeckillStockGauges {

    private static final Logger log = LoggerFactory.getLogger(SeckillStockGauges.class);

    private final MeterRegistry registry;
    private final SeckillGoodsService seckillGoodsService;
    private final StringRedisTemplate stringRedisTemplate;

    private final Map<Long, AtomicLong> redisHolders = new ConcurrentHashMap<>();
    private final Map<Long, AtomicLong> dbHolders = new ConcurrentHashMap<>();
    private final Map<Long, AtomicLong> diffHolders = new ConcurrentHashMap<>();

    public SeckillStockGauges(MeterRegistry registry,
                              SeckillGoodsService seckillGoodsService,
                              StringRedisTemplate stringRedisTemplate) {
        this.registry = registry;
        this.seckillGoodsService = seckillGoodsService;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void registerGauges() {
        List<SeckillGoods> goodsList = seckillGoodsService.listAll();
        for (SeckillGoods goods : goodsList) {
            registerOne(goods.getProductId());
        }
        refreshAll();
        log.info("[Metrics] 已为 {} 个秒杀商品注册库存 Gauge", goodsList.size());
    }

    private void registerOne(Long productId) {
        Tags tags = Tags.of("productId", String.valueOf(productId));

        AtomicLong redisVal = redisHolders.computeIfAbsent(productId, k -> new AtomicLong(0));
        Gauge.builder("seckill.stock.redis", redisVal, AtomicLong::doubleValue)
                .tags(tags).register(registry);

        AtomicLong dbVal = dbHolders.computeIfAbsent(productId, k -> new AtomicLong(0));
        Gauge.builder("seckill.stock.db", dbVal, AtomicLong::doubleValue)
                .tags(tags).register(registry);

        AtomicLong diffVal = diffHolders.computeIfAbsent(productId, k -> new AtomicLong(0));
        Gauge.builder("seckill.stock.diff", diffVal, AtomicLong::doubleValue)
                .tags(tags).register(registry);
    }

    @Scheduled(fixedDelayString = "${seckill.metrics.gauge.fixed-delay-ms:10000}",
               initialDelayString = "${seckill.metrics.gauge.initial-delay-ms:15000}")
    public void refreshAll() {
        for (Long productId : redisHolders.keySet()) {
            try {
                refreshOne(productId);
            } catch (Exception e) {
                log.warn("[Metrics] 刷新库存 Gauge 失败: productId={}", productId, e);
            }
        }
    }

    private void refreshOne(Long productId) {
        SeckillGoods latest = seckillGoodsService.getByProductId(productId);
        long db = (latest == null || latest.getStockCount() == null) ? 0L : latest.getStockCount();

        String stockStr = stringRedisTemplate.opsForValue().get(SeckillRedisKeys.STOCK_KEY_PREFIX + productId);
        long redis = stockStr == null ? 0L : Long.parseLong(stockStr);

        redisHolders.get(productId).set(redis);
        dbHolders.get(productId).set(db);
        diffHolders.get(productId).set(db - redis);
    }
}
