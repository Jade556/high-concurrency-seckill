package com.example.seckill.service;

import com.example.seckill.entity.SeckillGoods;
import com.example.seckill.mapper.SeckillGoodsMapper;
import com.example.seckill.service.impl.SeckillGoodsServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SeckillGoodsServiceImpl 单元测试。覆盖：
 *   - reduceStock 的库存/版本预检（null / 0 / null version 走默认 0）
 *   - reduceStockWithVersion 返回 0/1 的转换
 *   - isInSeckillTime：边界、null 时间、不存在的商品
 */
@ExtendWith(MockitoExtension.class)
class SeckillGoodsServiceImplTest {

    @Mock SeckillGoodsMapper mapper;
    SeckillGoodsServiceImpl service;

    private static final Long PRODUCT_ID = 3L;

    @BeforeEach
    void setUp() {
        service = new SeckillGoodsServiceImpl(mapper);
    }

    // ---------------- reduceStock ----------------

    @Test
    @DisplayName("reduceStock：商品不存在直接返回 false，不发 UPDATE")
    void reduceStockSkipsWhenGoodsMissing() {
        when(mapper.selectByProductId(PRODUCT_ID)).thenReturn(null);

        assertFalse(service.reduceStock(PRODUCT_ID));

        verify(mapper, never()).reduceStockWithVersion(any(), any());
    }

    @Test
    @DisplayName("reduceStock：库存为 0 直接返回 false，不发 UPDATE")
    void reduceStockSkipsWhenStockIsZero() {
        SeckillGoods g = new SeckillGoods();
        g.setStockCount(0);
        g.setVersion(1);
        when(mapper.selectByProductId(PRODUCT_ID)).thenReturn(g);

        assertFalse(service.reduceStock(PRODUCT_ID));

        verify(mapper, never()).reduceStockWithVersion(any(), any());
    }

    @Test
    @DisplayName("reduceStock：stockCount 为 null 时视为无库存，返回 false")
    void reduceStockSkipsWhenStockIsNull() {
        SeckillGoods g = new SeckillGoods();
        g.setStockCount(null);
        when(mapper.selectByProductId(PRODUCT_ID)).thenReturn(g);

        assertFalse(service.reduceStock(PRODUCT_ID));
        verify(mapper, never()).reduceStockWithVersion(any(), any());
    }

    @Test
    @DisplayName("reduceStock：UPDATE 命中 0 行（版本冲突）：返回 false")
    void reduceStockReturnsFalseWhenVersionCollides() {
        SeckillGoods g = new SeckillGoods();
        g.setStockCount(10);
        g.setVersion(5);
        when(mapper.selectByProductId(PRODUCT_ID)).thenReturn(g);
        when(mapper.reduceStockWithVersion(PRODUCT_ID, 5)).thenReturn(0);

        assertFalse(service.reduceStock(PRODUCT_ID));
        verify(mapper, times(1)).reduceStockWithVersion(PRODUCT_ID, 5);
    }

    @Test
    @DisplayName("reduceStock：UPDATE 命中 1 行：返回 true")
    void reduceStockReturnsTrueOnUpdate() {
        SeckillGoods g = new SeckillGoods();
        g.setStockCount(10);
        g.setVersion(7);
        when(mapper.selectByProductId(PRODUCT_ID)).thenReturn(g);
        when(mapper.reduceStockWithVersion(PRODUCT_ID, 7)).thenReturn(1);

        assertTrue(service.reduceStock(PRODUCT_ID));
    }

    @Test
    @DisplayName("reduceStock：version 为 null 时按 0 兜底，避免 NPE")
    void reduceStockUsesZeroWhenVersionNull() {
        SeckillGoods g = new SeckillGoods();
        g.setStockCount(10);
        g.setVersion(null);
        when(mapper.selectByProductId(PRODUCT_ID)).thenReturn(g);
        when(mapper.reduceStockWithVersion(PRODUCT_ID, 0)).thenReturn(1);

        assertTrue(service.reduceStock(PRODUCT_ID));
        verify(mapper, times(1)).reduceStockWithVersion(PRODUCT_ID, 0);
    }

    // ---------------- increaseStock ----------------

    @Test
    @DisplayName("increaseStock：mapper 返回 1 → true；返回 0 → false")
    void increaseStockMapsRowCount() {
        when(mapper.increaseStock(PRODUCT_ID)).thenReturn(1);
        assertTrue(service.increaseStock(PRODUCT_ID));

        when(mapper.increaseStock(PRODUCT_ID)).thenReturn(0);
        assertFalse(service.increaseStock(PRODUCT_ID));
    }

    // ---------------- isInSeckillTime ----------------

    @Test
    @DisplayName("isInSeckillTime：商品不存在 → false")
    void isInTimeFalseWhenGoodsMissing() {
        when(mapper.selectOne(any())).thenReturn(null);
        assertFalse(service.isInSeckillTime(PRODUCT_ID));
    }

    @Test
    @DisplayName("isInSeckillTime：start/end 任一为 null → false")
    void isInTimeFalseWhenAnyBoundaryNull() {
        SeckillGoods g = new SeckillGoods();
        g.setStartTime(null);
        g.setEndTime(LocalDateTime.now().plusHours(1));
        when(mapper.selectOne(any())).thenReturn(g);
        assertFalse(service.isInSeckillTime(PRODUCT_ID));

        g.setStartTime(LocalDateTime.now().minusHours(1));
        g.setEndTime(null);
        when(mapper.selectOne(any())).thenReturn(g);
        assertFalse(service.isInSeckillTime(PRODUCT_ID));
    }

    @Test
    @DisplayName("isInSeckillTime：当前时间在 [start, end] 区间内 → true")
    void isInTimeTrueWithinWindow() {
        SeckillGoods g = new SeckillGoods();
        g.setStartTime(LocalDateTime.now().minusMinutes(1));
        g.setEndTime(LocalDateTime.now().plusMinutes(1));
        when(mapper.selectOne(any())).thenReturn(g);

        assertTrue(service.isInSeckillTime(PRODUCT_ID));
    }

    @Test
    @DisplayName("isInSeckillTime：尚未开始 → false；已结束 → false")
    void isInTimeFalseOutsideWindow() {
        SeckillGoods notStarted = new SeckillGoods();
        notStarted.setStartTime(LocalDateTime.now().plusMinutes(5));
        notStarted.setEndTime(LocalDateTime.now().plusMinutes(10));
        when(mapper.selectOne(any())).thenReturn(notStarted);
        assertFalse(service.isInSeckillTime(PRODUCT_ID));

        SeckillGoods ended = new SeckillGoods();
        ended.setStartTime(LocalDateTime.now().minusMinutes(10));
        ended.setEndTime(LocalDateTime.now().minusMinutes(1));
        when(mapper.selectOne(any())).thenReturn(ended);
        assertFalse(service.isInSeckillTime(PRODUCT_ID));
    }

    // ---------------- getByProductId / listAll ----------------

    @Test
    @DisplayName("getByProductId：透传 mapper.selectOne 结果")
    void getByProductIdReturnsMapperResult() {
        SeckillGoods g = new SeckillGoods();
        g.setProductId(PRODUCT_ID);
        when(mapper.selectOne(any())).thenReturn(g);

        assertTrue(service.getByProductId(PRODUCT_ID) == g);
    }

    @Test
    @DisplayName("listAll：mapper.selectList(null) 调用恰好一次")
    void listAllPassesNullWrapper() {
        service.listAll();
        verify(mapper, times(1)).selectList(eq(null));
    }
}
