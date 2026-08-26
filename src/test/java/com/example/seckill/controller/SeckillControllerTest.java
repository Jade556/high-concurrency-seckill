package com.example.seckill.controller;

import com.example.seckill.common.Result;
import com.example.seckill.common.SeckillRedisKeys;
import com.example.seckill.common.SeckillResultStatus;
import com.example.seckill.common.UserContext;
import com.example.seckill.entity.SeckillOrder;
import com.example.seckill.entity.User;
import com.example.seckill.exception.BizException;
import com.example.seckill.metrics.SeckillMetrics;
import com.example.seckill.mq.SeckillProducer;
import com.example.seckill.service.SeckillGoodsService;
import com.example.seckill.service.SeckillOrderService;
import com.example.seckill.service.SeckillPathService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SeckillController 的分支级单元测试。Redis / Lua / MQ 全部用 mock，验证：
 *   - 校验失败路径（未登录、时间外、path 非法、限流）写入正确的 result key、抛 BizException
 *   - Lua 返回 null/0/2 各自映射的失败状态
 *   - 正常入队后 MQ 异常时回滚 Redis 库存 + 用户集合
 *   - /result 接口对各类状态值的解析
 */
@ExtendWith(MockitoExtension.class)
class SeckillControllerTest {

    @Mock SeckillOrderService seckillOrderService;
    @Mock SeckillGoodsService seckillGoodsService;
    @Mock StringRedisTemplate stringRedisTemplate;
    @Mock DefaultRedisScript<Long> seckillScript;
    @Mock SeckillProducer seckillProducer;
    @Mock SeckillPathService seckillPathService;
    @Mock ValueOperations<String, String> valueOps;
    @Mock SetOperations<String, String> setOps;

    SeckillMetrics metrics;
    SeckillController controller;

    private static final Long USER_ID = 1001L;
    private static final Long PRODUCT_ID = 3L;
    private static final String PATH = "valid-path";

    private final String stockKey = SeckillRedisKeys.STOCK_KEY_PREFIX + PRODUCT_ID;
    private final String userKey = SeckillRedisKeys.USER_KEY_PREFIX + PRODUCT_ID;
    private final String resultKey = SeckillRedisKeys.RESULT_KEY_PREFIX + USER_ID + ":" + PRODUCT_ID;
    private final String limitKey = SeckillRedisKeys.RATE_LIMIT_KEY_PREFIX + USER_ID + ":" + PRODUCT_ID;

    @BeforeEach
    void setUp() {
        metrics = new SeckillMetrics(new SimpleMeterRegistry());
        controller = new SeckillController(seckillOrderService, seckillGoodsService,
                stringRedisTemplate, seckillScript, seckillProducer, seckillPathService, metrics);

        User user = new User();
        user.setId(USER_ID);
        UserContext.setUser(user);

        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        lenient().when(stringRedisTemplate.opsForSet()).thenReturn(setOps);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    // ---------------- /seckill/path ----------------

    @Test
    @DisplayName("/path 未登录：抛 BizException(401)")
    void getPathRejectsAnonymous() {
        UserContext.clear();
        BizException ex = assertThrows(BizException.class,
                () -> controller.getPath(PRODUCT_ID));
        assertEquals(401, ex.getCode());
    }

    @Test
    @DisplayName("/path 不在秒杀时间内：抛 BizException，不创建 path")
    void getPathRejectsOutsideTime() {
        when(seckillGoodsService.isInSeckillTime(PRODUCT_ID)).thenReturn(false);

        assertThrows(BizException.class, () -> controller.getPath(PRODUCT_ID));
        verify(seckillPathService, never()).createPath(anyLong(), anyLong());
    }

    @Test
    @DisplayName("/path 正常：返回 createPath 的结果")
    void getPathHappyPath() {
        when(seckillGoodsService.isInSeckillTime(PRODUCT_ID)).thenReturn(true);
        when(seckillPathService.createPath(USER_ID, PRODUCT_ID)).thenReturn("xyz");

        Result<String> r = controller.getPath(PRODUCT_ID);
        assertNotNull(r);
        assertEquals("xyz", r.getData());
    }

    // ---------------- /seckill/{path}/{productId} 校验失败 ----------------

    @Test
    @DisplayName("/seckill path 非法：写 FAIL_PATH，抛 BizException")
    void seckillRejectsInvalidPath() {
        when(seckillPathService.checkPath(USER_ID, PRODUCT_ID, PATH)).thenReturn(false);

        assertThrows(BizException.class, () -> controller.seckill(PATH, PRODUCT_ID));

        verify(valueOps).set(eq(resultKey), eq(SeckillResultStatus.FAIL_PATH), anyLong(), any());
        verify(seckillProducer, never()).send(anyLong(), anyLong());
    }

    @Test
    @DisplayName("/seckill 不在秒杀时间内：写 FAIL_SYSTEM，抛 BizException")
    void seckillRejectsOutsideTime() {
        when(seckillPathService.checkPath(USER_ID, PRODUCT_ID, PATH)).thenReturn(true);
        when(seckillGoodsService.isInSeckillTime(PRODUCT_ID)).thenReturn(false);

        assertThrows(BizException.class, () -> controller.seckill(PATH, PRODUCT_ID));

        verify(valueOps).set(eq(resultKey), eq(SeckillResultStatus.FAIL_SYSTEM), anyLong(), any());
    }

    @Test
    @DisplayName("/seckill 5s 内超过 5 次：写 FAIL_RATE_LIMIT，抛 BizException")
    void seckillRejectsWhenRateLimitExceeded() {
        when(seckillPathService.checkPath(USER_ID, PRODUCT_ID, PATH)).thenReturn(true);
        when(seckillGoodsService.isInSeckillTime(PRODUCT_ID)).thenReturn(true);
        when(valueOps.increment(limitKey)).thenReturn(6L);

        assertThrows(BizException.class, () -> controller.seckill(PATH, PRODUCT_ID));

        verify(valueOps).set(eq(resultKey), eq(SeckillResultStatus.FAIL_RATE_LIMIT), anyLong(), any());
        verify(stringRedisTemplate, never())
                .execute(any(DefaultRedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    @DisplayName("/seckill 限流首次 increment=1：必须设置 5s TTL")
    void seckillSetsTtlOnFirstIncrement() {
        when(seckillPathService.checkPath(USER_ID, PRODUCT_ID, PATH)).thenReturn(true);
        when(seckillGoodsService.isInSeckillTime(PRODUCT_ID)).thenReturn(true);
        when(valueOps.increment(limitKey)).thenReturn(1L);
        when(stringRedisTemplate.execute(
                any(DefaultRedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(0L);

        assertThrows(BizException.class, () -> controller.seckill(PATH, PRODUCT_ID));

        verify(stringRedisTemplate, times(1)).expire(eq(limitKey), eq(5L), any());
    }

    // ---------------- /seckill Lua 各返回值 ----------------

    @Test
    @DisplayName("/seckill Lua 返回 null：写 FAIL_SYSTEM")
    void seckillHandlesLuaNull() {
        primeLuaPath();
        when(stringRedisTemplate.execute(
                any(DefaultRedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(null);

        assertThrows(BizException.class, () -> controller.seckill(PATH, PRODUCT_ID));
        verify(valueOps).set(eq(resultKey), eq(SeckillResultStatus.FAIL_SYSTEM), anyLong(), any());
    }

    @Test
    @DisplayName("/seckill Lua 返回 0（库存不足）：写 FAIL_OUT_OF_STOCK，不入队")
    void seckillHandlesOutOfStock() {
        primeLuaPath();
        when(stringRedisTemplate.execute(
                any(DefaultRedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(0L);

        assertThrows(BizException.class, () -> controller.seckill(PATH, PRODUCT_ID));
        verify(valueOps).set(eq(resultKey), eq(SeckillResultStatus.FAIL_OUT_OF_STOCK), anyLong(), any());
        verify(seckillProducer, never()).send(anyLong(), anyLong());
    }

    @Test
    @DisplayName("/seckill Lua 返回 2（重复下单）：写 FAIL_REPEAT")
    void seckillHandlesRepeat() {
        primeLuaPath();
        when(stringRedisTemplate.execute(
                any(DefaultRedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(2L);

        assertThrows(BizException.class, () -> controller.seckill(PATH, PRODUCT_ID));
        verify(valueOps).set(eq(resultKey), eq(SeckillResultStatus.FAIL_REPEAT), anyLong(), any());
        verify(seckillProducer, never()).send(anyLong(), anyLong());
    }

    @Test
    @DisplayName("/seckill 扣减成功：写 QUEUING，发 MQ，返回 messageId")
    void seckillEnqueuesOnSuccess() {
        primeLuaPath();
        when(stringRedisTemplate.execute(
                any(DefaultRedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(1L);
        when(seckillProducer.send(USER_ID, PRODUCT_ID)).thenReturn("msg-xyz");

        Result<String> r = controller.seckill(PATH, PRODUCT_ID);

        assertEquals("msg-xyz", r.getData());
        verify(valueOps).set(eq(resultKey), eq(SeckillResultStatus.QUEUING), anyLong(), any());
        verify(seckillProducer, times(1)).send(USER_ID, PRODUCT_ID);
        verify(valueOps, never()).increment(stockKey);
    }

    @Test
    @DisplayName("/seckill 扣减成功但 MQ 发送失败：回滚 Redis 库存+用户集合，写 FAIL_MQ")
    void seckillRollsBackRedisOnMqFailure() {
        primeLuaPath();
        when(stringRedisTemplate.execute(
                any(DefaultRedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(1L);
        when(seckillProducer.send(USER_ID, PRODUCT_ID))
                .thenThrow(new RuntimeException("rabbit down"));

        assertThrows(BizException.class, () -> controller.seckill(PATH, PRODUCT_ID));

        verify(valueOps, times(1)).increment(stockKey);
        verify(setOps, times(1)).remove(userKey, String.valueOf(USER_ID));
        verify(valueOps).set(eq(resultKey), eq(SeckillResultStatus.FAIL_MQ), anyLong(), any());
    }

    // ---------------- /seckill/result ----------------

    @Test
    @DisplayName("/result Redis 无结果但订单已存在：返回订单号")
    void resultFallsBackToDbWhenRedisMiss() {
        when(valueOps.get(resultKey)).thenReturn(null);
        SeckillOrder order = new SeckillOrder();
        order.setOrderId(2025L);
        when(seckillOrderService.getByUserIdAndProductId(USER_ID, PRODUCT_ID)).thenReturn(order);

        Result<String> r = controller.result(PRODUCT_ID);
        assertEquals("订单ID：2025", r.getData());
    }

    @Test
    @DisplayName("/result Redis 无结果且无订单：抛 BizException")
    void resultNoResultNoOrder() {
        when(valueOps.get(resultKey)).thenReturn(null);
        when(seckillOrderService.getByUserIdAndProductId(USER_ID, PRODUCT_ID)).thenReturn(null);

        assertThrows(BizException.class, () -> controller.result(PRODUCT_ID));
    }

    @Test
    @DisplayName("/result SUCCESS 前缀：解析订单号")
    void resultParsesSuccessPrefix() {
        when(valueOps.get(resultKey)).thenReturn(SeckillResultStatus.SUCCESS_PREFIX + "777");

        Result<String> r = controller.result(PRODUCT_ID);
        assertEquals("订单ID：777", r.getData());
    }

    @Test
    @DisplayName("/result QUEUING：返回排队中状态而非抛异常")
    void resultReturnsQueuingStatus() {
        when(valueOps.get(resultKey)).thenReturn(SeckillResultStatus.QUEUING);

        Result<String> r = controller.result(PRODUCT_ID);
        assertEquals("QUEUING", r.getData());
    }

    @Test
    @DisplayName("/result 各类 FAIL 状态：均抛 BizException")
    void resultMapsFailStatusesToException() {
        String[] failures = {
                SeckillResultStatus.FAIL_OUT_OF_STOCK,
                SeckillResultStatus.FAIL_REPEAT,
                SeckillResultStatus.FAIL_MQ,
                SeckillResultStatus.FAIL_PATH,
                SeckillResultStatus.FAIL_RATE_LIMIT,
                SeckillResultStatus.FAIL_FINAL,
                SeckillResultStatus.FAIL_SYSTEM
        };
        for (String f : failures) {
            when(valueOps.get(resultKey)).thenReturn(f);
            assertThrows(BizException.class,
                    () -> controller.result(PRODUCT_ID),
                    "状态 " + f + " 必须抛 BizException");
        }
    }

    // ---------------- helpers ----------------

    /** 通过 path / 时间 / 限流，准备好走到 Lua 调用前 */
    private void primeLuaPath() {
        when(seckillPathService.checkPath(USER_ID, PRODUCT_ID, PATH)).thenReturn(true);
        when(seckillGoodsService.isInSeckillTime(PRODUCT_ID)).thenReturn(true);
        when(valueOps.increment(limitKey)).thenReturn(1L);
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> anyList() {
        return any(List.class);
    }
}
