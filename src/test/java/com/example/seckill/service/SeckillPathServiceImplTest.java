package com.example.seckill.service;

import com.example.seckill.TestRedis;
import com.example.seckill.common.SeckillRedisKeys;
import com.example.seckill.service.impl.SeckillPathServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SeckillPathService 与真实 Redis 联动的行为测试。
 *
 * 关注点：
 *   1) 生成的 path 写入 Redis，并有 5 分钟 TTL
 *   2) checkPath 仅对最近一次写入的 path 通过
 *   3) 同一用户再次 createPath 会覆盖旧值（旧 path 失效）
 *   4) 不存在 / 不匹配 / userId 错位 都必须返回 false
 */
class SeckillPathServiceImplTest {

    private static final Long USER_ID = 88_888L;
    private static final Long PRODUCT_ID = 999_999L;

    private StringRedisTemplate redis;
    private SeckillPathServiceImpl pathService;

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(TestRedis.isAvailable(),
                "Redis 不可用，跳过 SeckillPathService 测试");
        redis = TestRedis.newTemplate();
        pathService = new SeckillPathServiceImpl(redis);
        cleanup();
    }

    @AfterEach
    void tearDown() {
        if (redis != null) cleanup();
    }

    @Test
    @DisplayName("createPath：写入 Redis 并设置 5 分钟 TTL，返回非空 path")
    void createPathWritesRedisWithTtl() {
        String path = pathService.createPath(USER_ID, PRODUCT_ID);

        assertNotNull(path);
        assertFalse(path.isEmpty(), "path 不应为空");

        String key = SeckillRedisKeys.PATH_KEY_PREFIX + USER_ID + ":" + PRODUCT_ID;
        Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
        assertNotNull(ttl);
        assertTrue(ttl > 0 && ttl <= 5 * 60, "TTL 必须在 (0, 300] 秒内，实际=" + ttl);
    }

    @Test
    @DisplayName("checkPath：只有最近一次写入的 path 能通过")
    void checkPathAcceptsLatestOnly() {
        String first = pathService.createPath(USER_ID, PRODUCT_ID);
        String second = pathService.createPath(USER_ID, PRODUCT_ID);

        assertNotEquals(first, second, "两次 createPath 应当生成不同的 path");
        assertFalse(pathService.checkPath(USER_ID, PRODUCT_ID, first), "旧 path 必须失效");
        assertTrue(pathService.checkPath(USER_ID, PRODUCT_ID, second), "新 path 必须通过");
    }

    @Test
    @DisplayName("checkPath：错的 path 或 key 不存在时返回 false，不抛异常")
    void checkPathRejectsWrongOrMissing() {
        assertFalse(pathService.checkPath(USER_ID, PRODUCT_ID, "any-string"),
                "key 不存在时必须返回 false");

        pathService.createPath(USER_ID, PRODUCT_ID);
        assertFalse(pathService.checkPath(USER_ID, PRODUCT_ID, "wrong-path"),
                "path 不匹配必须返回 false");
    }

    @Test
    @DisplayName("checkPath：另一个用户的 path 不能复用")
    void checkPathIsolatedPerUser() {
        Long otherUser = USER_ID + 1;
        String path = pathService.createPath(USER_ID, PRODUCT_ID);

        assertFalse(pathService.checkPath(otherUser, PRODUCT_ID, path),
                "其他用户拿到同一个 path 也不应通过");

        redis.delete(SeckillRedisKeys.PATH_KEY_PREFIX + otherUser + ":" + PRODUCT_ID);
    }

    private void cleanup() {
        redis.delete(SeckillRedisKeys.PATH_KEY_PREFIX + USER_ID + ":" + PRODUCT_ID);
    }
}
