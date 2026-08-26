package com.example.seckill.mq;

import com.example.seckill.common.SeckillRedisKeys;
import com.example.seckill.entity.SeckillOrder;
import com.example.seckill.metrics.SeckillMetrics;
import com.example.seckill.service.MqConsumeRecordService;
import com.example.seckill.service.SeckillGoodsService;
import com.example.seckill.service.SeckillOrderService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillDlxConsumerTest {

    @Mock StringRedisTemplate stringRedisTemplate;
    @Mock MqConsumeRecordService mqConsumeRecordService;
    @Mock SeckillOrderService seckillOrderService;
    @Mock SeckillGoodsService seckillGoodsService;
    @Mock ValueOperations<String, String> valueOps;
    @Mock SetOperations<String, String> setOps;

    SeckillMetrics metrics;
    SeckillDlxConsumer dlx;

    private static final String MSG_ID = "msg-dlx-1";
    private static final Long USER_ID = 555L;
    private static final Long PRODUCT_ID = 3L;
    private final String stockKey = SeckillRedisKeys.STOCK_KEY_PREFIX + PRODUCT_ID;
    private final String userKey = SeckillRedisKeys.USER_KEY_PREFIX + PRODUCT_ID;
    private SeckillMessage message;

    @BeforeEach
    void setUp() {
        metrics = new SeckillMetrics(new SimpleMeterRegistry());
        dlx = new SeckillDlxConsumer(stringRedisTemplate, mqConsumeRecordService,
                seckillOrderService, seckillGoodsService, metrics);
        message = new SeckillMessage(MSG_ID, USER_ID, PRODUCT_ID);

        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        lenient().when(stringRedisTemplate.opsForSet()).thenReturn(setOps);
    }

    @Test
    @DisplayName("无订单：成功获取补偿锁后回滚 Redis 库存 + 移除用户")
    void rollbackWhenNoOrderExists() {
        when(seckillOrderService.getByUserIdAndProductId(USER_ID, PRODUCT_ID)).thenReturn(null);
        when(mqConsumeRecordService.getByMessageId(MSG_ID)).thenReturn(null);
        when(mqConsumeRecordService.markCompensatedIfAbsent(MSG_ID)).thenReturn(true);

        dlx.receive(message);

        verify(valueOps, times(1)).increment(stockKey);
        verify(setOps, times(1)).remove(userKey, String.valueOf(USER_ID));
        verify(valueOps, times(1)).set(anyString(), eq("FAIL:FINAL"), eq(30L), eq(TimeUnit.MINUTES));
    }

    @Test
    @DisplayName("订单已存在：不回滚库存，仅写 SUCCESS")
    void doNotRollbackIfOrderAlreadyExists() {
        SeckillOrder existing = new SeckillOrder();
        existing.setOrderId(9999L);
        when(seckillOrderService.getByUserIdAndProductId(USER_ID, PRODUCT_ID)).thenReturn(existing);

        dlx.receive(message);

        verify(valueOps, never()).increment(anyString());
        verify(setOps, never()).remove(anyString(), any());
        verify(mqConsumeRecordService, times(1)).markSuccess(MSG_ID);
    }

    @Test
    @DisplayName("已被业务消费者补偿过：只更新 result key，不重复回滚")
    void skipRollbackIfAlreadyCompensated() {
        when(seckillOrderService.getByUserIdAndProductId(USER_ID, PRODUCT_ID)).thenReturn(null);

        com.example.seckill.entity.MqConsumeRecord record = new com.example.seckill.entity.MqConsumeRecord();
        record.setMessageId(MSG_ID);
        record.setStatus(3);
        when(mqConsumeRecordService.getByMessageId(MSG_ID)).thenReturn(record);

        dlx.receive(message);

        verify(valueOps, never()).increment(anyString());
        verify(setOps, never()).remove(anyString(), any());
        verify(mqConsumeRecordService, never()).markCompensatedIfAbsent(anyString());
        verify(valueOps, times(1)).set(anyString(), eq("FAIL:FINAL"), eq(30L), eq(TimeUnit.MINUTES));
    }

    @Test
    @DisplayName("并发抢锁失败：直接跳过，不回滚")
    void skipWhenCompensateLockNotAcquired() {
        when(seckillOrderService.getByUserIdAndProductId(USER_ID, PRODUCT_ID)).thenReturn(null);
        when(mqConsumeRecordService.getByMessageId(MSG_ID)).thenReturn(null);
        when(mqConsumeRecordService.markCompensatedIfAbsent(MSG_ID)).thenReturn(false);

        dlx.receive(message);

        verify(valueOps, never()).increment(anyString());
        verify(setOps, never()).remove(anyString(), any());
    }
}
