package com.example.seckill.lua;

import com.example.seckill.TestRedis;
import com.example.seckill.common.SeckillRedisKeys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lua 扣减脚本的并发正确性测试。
 *
 * 核心断言：N 个线程并发抢 M 个库存（N>M），最终：
 *   1) 成功数 == M
 *   2) Redis 库存 == 0
 *   3) Set 中的用户数 == M
 *   4) 不存在"成功扣减但 Set 未记录"或反之的中间态
 */
class SeckillLuaConcurrencyTest {

    private static final Long PRODUCT_ID = 999_999L;

    private StringRedisTemplate redis;
    private DefaultRedisScript<Long> seckillScript;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(TestRedis.isAvailable(),
                "Redis 不可用，跳过 Lua 并发测试。请先启动 docker compose -f docker-compose.local.yml up -d");
        redis = TestRedis.newTemplate();

        seckillScript = new DefaultRedisScript<>();
        seckillScript.setScriptSource(new ResourceScriptSource(new ClassPathResource("lua/seckill.lua")));
        seckillScript.setResultType(Long.class);

        redis.delete(SeckillRedisKeys.STOCK_KEY_PREFIX + PRODUCT_ID);
        redis.delete(SeckillRedisKeys.USER_KEY_PREFIX + PRODUCT_ID);
    }

    @AfterEach
    void tearDown() {
        if (redis == null) return;
        redis.delete(SeckillRedisKeys.STOCK_KEY_PREFIX + PRODUCT_ID);
        redis.delete(SeckillRedisKeys.USER_KEY_PREFIX + PRODUCT_ID);
    }

    @Test
    @DisplayName("1000 个不同用户抢 100 个库存：成功数==100，无超卖")
    void noOversellWhenUsersExceedStock() throws InterruptedException {
        int stock = 100;
        int users = 1000;
        primeStock(stock);

        AtomicInteger success = new AtomicInteger();
        AtomicInteger outOfStock = new AtomicInteger();
        AtomicInteger repeat = new AtomicInteger();

        runConcurrent(users, userId -> {
            Long r = exec(userId);
            if (r == 1L) success.incrementAndGet();
            else if (r == 0L) outOfStock.incrementAndGet();
            else if (r == 2L) repeat.incrementAndGet();
        });

        assertEquals(stock, success.get(), "成功扣减数必须 == 初始库存");
        assertEquals(users - stock, outOfStock.get(), "其余请求必须命中库存不足");
        assertEquals(0, repeat.get(), "不同用户不应出现重复下单");

        assertEquals("0", redis.opsForValue().get(SeckillRedisKeys.STOCK_KEY_PREFIX + PRODUCT_ID),
                "Redis 库存必须扣到 0");
        Long setSize = redis.opsForSet().size(SeckillRedisKeys.USER_KEY_PREFIX + PRODUCT_ID);
        assertEquals(Long.valueOf(stock), setSize, "用户集合大小必须 == 成功扣减数");
    }

    @Test
    @DisplayName("同一用户并发请求：仅第一次成功，后续命中 repeat=2")
    void sameUserCannotBuyTwice() throws InterruptedException {
        primeStock(10);
        int attempts = 50;
        Long userId = 7777L;

        AtomicInteger success = new AtomicInteger();
        AtomicInteger repeat = new AtomicInteger();

        CountDownLatch latch = new CountDownLatch(attempts);
        ExecutorService pool = Executors.newFixedThreadPool(20);
        try {
            for (int i = 0; i < attempts; i++) {
                pool.submit(() -> {
                    try {
                        Long r = exec(userId);
                        if (r == 1L) success.incrementAndGet();
                        else if (r == 2L) repeat.incrementAndGet();
                    } finally {
                        latch.countDown();
                    }
                });
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, success.get(), "同一用户多次抢购，只能成功 1 次");
        assertEquals(attempts - 1, repeat.get(), "其余必须命中重复下单");
        assertEquals("9", redis.opsForValue().get(SeckillRedisKeys.STOCK_KEY_PREFIX + PRODUCT_ID),
                "库存只扣 1");
    }

    private void primeStock(int n) {
        redis.opsForValue().set(SeckillRedisKeys.STOCK_KEY_PREFIX + PRODUCT_ID, String.valueOf(n));
    }

    private Long exec(Long userId) {
        return redis.execute(
                seckillScript,
                Arrays.asList(
                        SeckillRedisKeys.STOCK_KEY_PREFIX + PRODUCT_ID,
                        SeckillRedisKeys.USER_KEY_PREFIX + PRODUCT_ID),
                String.valueOf(userId));
    }

    @FunctionalInterface
    interface UserTask { void run(Long userId); }

    private void runConcurrent(int users, UserTask task) throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(users);
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(users);
        ExecutorService pool = Executors.newFixedThreadPool(users);
        try {
            for (int i = 0; i < users; i++) {
                long userId = i + 1L;
                pool.submit(() -> {
                    ready.countDown();
                    try { go.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    try { task.run(userId); } finally { done.countDown(); }
                });
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS), "线程未在 10s 内就绪");
            go.countDown();
            assertTrue(done.await(30, TimeUnit.SECONDS), "并发任务未在 30s 内完成");
        } finally {
            pool.shutdownNow();
        }
    }
}
