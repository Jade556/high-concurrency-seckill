package com.example.seckill.task;

import com.example.seckill.common.SeckillRedisKeys;
import com.example.seckill.entity.MqConsumeRecord;
import com.example.seckill.entity.SeckillGoods;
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

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillReconcileTaskTest {

    @Mock MqConsumeRecordService mqConsumeRecordService;
    @Mock SeckillGoodsService seckillGoodsService;
    @Mock SeckillOrderService seckillOrderService;
    @Mock StringRedisTemplate stringRedisTemplate;
    @Mock ValueOperations<String, String> valueOps;
    @Mock SetOperations<String, String> setOps;

    SeckillMetrics metrics;
    SeckillReconcileTask task;

    private static final Long PRODUCT_ID = 3L;
    private final String stockKey = SeckillRedisKeys.STOCK_KEY_PREFIX + PRODUCT_ID;
    private final String markerKey = SeckillRedisKeys.RECONCILE_DIFF_KEY_PREFIX + PRODUCT_ID;

    @BeforeEach
    void setUp() {
        metrics = new SeckillMetrics(new SimpleMeterRegistry());
        task = new SeckillReconcileTask(
                mqConsumeRecordService, seckillGoodsService, seckillOrderService,
                stringRedisTemplate, metrics);
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        lenient().when(stringRedisTemplate.opsForSet()).thenReturn(setOps);
    }

    @Test
    @DisplayName("差额首次出现：仅写 marker，不补 Redis")
    void firstDiffOnlyWritesMarker() {
        SeckillGoods goods = goodsWithStock(2000);
        when(seckillGoodsService.listAll()).thenReturn(List.of(goods));
        when(seckillGoodsService.getByProductId(PRODUCT_ID)).thenReturn(goods);
        when(valueOps.get(stockKey)).thenReturn("1990");
        when(valueOps.get(markerKey)).thenReturn(null);

        task.reconcileStockEquation();

        verify(valueOps, times(1))
                .set(eq(markerKey), eq("10"), eq(10L), eq(TimeUnit.MINUTES));
        verify(valueOps, never()).increment(eq(stockKey), anyLong());
    }

    @Test
    @DisplayName("两轮差额一致：补 Redis 库存 + 清 marker")
    void twoConsistentRoundsTriggerRefill() {
        SeckillGoods goods = goodsWithStock(2000);
        when(seckillGoodsService.listAll()).thenReturn(List.of(goods));
        when(seckillGoodsService.getByProductId(PRODUCT_ID)).thenReturn(goods);
        when(valueOps.get(stockKey)).thenReturn("1990");
        when(valueOps.get(markerKey)).thenReturn("10");

        task.reconcileStockEquation();

        verify(valueOps, times(1)).increment(stockKey, 10L);
        verify(stringRedisTemplate, times(1)).delete(markerKey);
    }

    @Test
    @DisplayName("Redis 库存 >= DB：清理 marker，不做任何补偿")
    void noActionWhenRedisIsAhead() {
        SeckillGoods goods = goodsWithStock(2000);
        when(seckillGoodsService.listAll()).thenReturn(List.of(goods));
        when(seckillGoodsService.getByProductId(PRODUCT_ID)).thenReturn(goods);
        when(valueOps.get(stockKey)).thenReturn("2000");

        task.reconcileStockEquation();

        verify(stringRedisTemplate, times(1)).delete(markerKey);
        verify(valueOps, never()).increment(eq(stockKey), anyLong());
        verify(valueOps, never())
                .set(eq(markerKey), anyString(), anyLong(), any(TimeUnit.class));
    }

    @Test
    @DisplayName("两轮差额不一致：刷新 marker，仍不补")
    void differentDiffsBetweenRoundsResetMarker() {
        SeckillGoods goods = goodsWithStock(2000);
        when(seckillGoodsService.listAll()).thenReturn(List.of(goods));
        when(seckillGoodsService.getByProductId(PRODUCT_ID)).thenReturn(goods);
        when(valueOps.get(stockKey)).thenReturn("1990");
        when(valueOps.get(markerKey)).thenReturn("5");

        task.reconcileStockEquation();

        verify(valueOps, never()).increment(eq(stockKey), anyLong());
        verify(valueOps, times(1))
                .set(eq(markerKey), eq("10"), eq(10L), eq(TimeUnit.MINUTES));
    }

    @Test
    @DisplayName("卡住的记录但订单已落库：仅 markSuccess，不重复扣库存")
    void staleRecordWithExistingOrderJustMarksSuccess() {
        MqConsumeRecord record = staleRecord("msg-1", 100L);
        when(mqConsumeRecordService.listStaleByStatus(any(), anyLong(), anyInt()))
                .thenReturn(List.of(record));

        com.example.seckill.entity.SeckillOrder existing = new com.example.seckill.entity.SeckillOrder();
        existing.setOrderId(7L);
        when(seckillOrderService.getByUserIdAndProductId(100L, PRODUCT_ID)).thenReturn(existing);

        task.reconcileStaleRecords();

        verify(mqConsumeRecordService, times(1)).markSuccess("msg-1");
        verify(mqConsumeRecordService, never()).markCompensatedIfAbsent(anyString());
        verify(valueOps, never()).increment(anyString());
    }

    @Test
    @DisplayName("卡住的记录且无订单：抢补偿锁 + 回滚 Redis")
    void staleRecordWithoutOrderTriggersCompensation() {
        MqConsumeRecord record = staleRecord("msg-2", 200L);
        when(mqConsumeRecordService.listStaleByStatus(any(), anyLong(), anyInt()))
                .thenReturn(List.of(record));
        when(seckillOrderService.getByUserIdAndProductId(200L, PRODUCT_ID)).thenReturn(null);
        when(mqConsumeRecordService.markCompensatedIfAbsent("msg-2")).thenReturn(true);

        task.reconcileStaleRecords();

        verify(valueOps, times(1)).increment(stockKey);
        verify(setOps, times(1))
                .remove(SeckillRedisKeys.USER_KEY_PREFIX + PRODUCT_ID, "200");
    }

    @Test
    @DisplayName("DB Redis 等 Redis key 缺失：直接返回，不补也不写 marker")
    void missingRedisKeyIsTolerated() {
        SeckillGoods goods = goodsWithStock(2000);
        when(seckillGoodsService.listAll()).thenReturn(List.of(goods));
        when(seckillGoodsService.getByProductId(PRODUCT_ID)).thenReturn(goods);
        when(valueOps.get(stockKey)).thenReturn(null);

        task.reconcileStockEquation();

        verify(valueOps, never()).increment(eq(stockKey), anyLong());
        verify(stringRedisTemplate, never()).delete(anyString());
    }

    private SeckillGoods goodsWithStock(int stock) {
        SeckillGoods g = new SeckillGoods();
        g.setProductId(PRODUCT_ID);
        g.setStockCount(stock);
        return g;
    }

    private MqConsumeRecord staleRecord(String messageId, long userId) {
        MqConsumeRecord r = new MqConsumeRecord();
        r.setMessageId(messageId);
        r.setUserId(userId);
        r.setProductId(PRODUCT_ID);
        r.setStatus(2);
        return r;
    }
}
