package com.example.seckill.mq;

import com.example.seckill.entity.Order;
import com.example.seckill.entity.Product;
import com.example.seckill.entity.SeckillGoods;
import com.example.seckill.entity.SeckillOrder;
import com.example.seckill.metrics.SeckillMetrics;
import com.example.seckill.service.MqConsumeRecordService;
import com.example.seckill.service.OrderService;
import com.example.seckill.service.ProductService;
import com.example.seckill.service.SeckillGoodsService;
import com.example.seckill.service.SeckillOrderService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.LocalDateTime;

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
class SeckillConsumerIdempotentTest {

    @Mock SeckillGoodsService seckillGoodsService;
    @Mock SeckillOrderService seckillOrderService;
    @Mock OrderService orderService;
    @Mock ProductService productService;
    @Mock MqConsumeRecordService mqConsumeRecordService;
    @Mock StringRedisTemplate stringRedisTemplate;
    @Mock ValueOperations<String, String> valueOps;
    @Mock SetOperations<String, String> setOps;

    SeckillMetrics metrics;
    SeckillConsumer consumer;

    private static final String MSG_ID = "msg-1";
    private static final Long USER_ID = 100L;
    private static final Long PRODUCT_ID = 3L;
    private SeckillMessage message;

    @BeforeEach
    void setUp() {
        metrics = new SeckillMetrics(new SimpleMeterRegistry());
        consumer = new SeckillConsumer(
                seckillGoodsService, seckillOrderService, orderService,
                productService, mqConsumeRecordService, stringRedisTemplate, metrics);
        message = new SeckillMessage(MSG_ID, USER_ID, PRODUCT_ID);

        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOps);
        lenient().when(stringRedisTemplate.opsForSet()).thenReturn(setOps);
    }

    @Test
    @DisplayName("重复投递：tryInsertProcessing 第二次返回 false，直接跳过，不再扣库存不再生单")
    void duplicateMessageIsSkipped() {
        when(mqConsumeRecordService.tryInsertProcessing(MSG_ID, USER_ID, PRODUCT_ID)).thenReturn(false);

        consumer.doConsume(message);

        verify(seckillGoodsService, never()).reduceStock(anyLong());
        verify(orderService, never()).createOrder(anyLong(), anyLong(), anyString(), any());
        verify(seckillOrderService, never()).save(any());
        verify(mqConsumeRecordService, never()).markSuccess(anyString());
    }

    @Test
    @DisplayName("已有秒杀订单：直接补写 SUCCESS 结果，不再扣库存")
    void existingOrderShortCircuits() {
        when(mqConsumeRecordService.tryInsertProcessing(MSG_ID, USER_ID, PRODUCT_ID)).thenReturn(true);

        SeckillOrder existing = new SeckillOrder();
        existing.setOrderId(8888L);
        when(seckillOrderService.getByUserIdAndProductId(USER_ID, PRODUCT_ID)).thenReturn(existing);

        consumer.doConsume(message);

        verify(seckillGoodsService, never()).reduceStock(anyLong());
        verify(orderService, never()).createOrder(anyLong(), anyLong(), anyString(), any());
        verify(seckillOrderService, never()).save(any());
        verify(mqConsumeRecordService, times(1)).markSuccess(MSG_ID);
    }

    @Test
    @DisplayName("正常路径：扣库存 + 生成订单 + 写 SUCCESS，恰好各一次")
    void happyPathProducesExactlyOneOrder() {
        when(mqConsumeRecordService.tryInsertProcessing(MSG_ID, USER_ID, PRODUCT_ID)).thenReturn(true);
        when(seckillOrderService.getByUserIdAndProductId(USER_ID, PRODUCT_ID)).thenReturn(null);

        SeckillGoods goods = new SeckillGoods();
        goods.setProductId(PRODUCT_ID);
        goods.setStockCount(100);
        goods.setSeckillPrice(new BigDecimal("9.9"));
        goods.setStartTime(LocalDateTime.now().minusHours(1));
        goods.setEndTime(LocalDateTime.now().plusHours(1));
        when(seckillGoodsService.getByProductId(PRODUCT_ID)).thenReturn(goods);
        when(seckillGoodsService.isInSeckillTime(PRODUCT_ID)).thenReturn(true);
        when(seckillGoodsService.reduceStock(PRODUCT_ID)).thenReturn(true);

        Product product = new Product();
        product.setId(PRODUCT_ID);
        product.setProductName("test");
        when(productService.getById(PRODUCT_ID)).thenReturn(product);

        Order order = new Order();
        order.setId(2025L);
        when(orderService.createOrder(eq(USER_ID), eq(PRODUCT_ID), eq("test"), any()))
                .thenReturn(order);

        consumer.doConsume(message);

        verify(seckillGoodsService, times(1)).reduceStock(PRODUCT_ID);
        verify(orderService, times(1)).createOrder(eq(USER_ID), eq(PRODUCT_ID), eq("test"), any());
        verify(seckillOrderService, times(1)).save(any(SeckillOrder.class));
        verify(mqConsumeRecordService, times(1)).markSuccess(MSG_ID);
    }

    @Test
    @DisplayName("库存不足分支：只补偿一次且不 markFail 降级（防对账二次补偿 / Bug#2 回归）")
    void outOfStockCompensatesOnceWithoutDowngrade() {
        when(mqConsumeRecordService.tryInsertProcessing(MSG_ID, USER_ID, PRODUCT_ID)).thenReturn(true);
        when(seckillOrderService.getByUserIdAndProductId(USER_ID, PRODUCT_ID)).thenReturn(null);

        SeckillGoods goods = new SeckillGoods();
        goods.setProductId(PRODUCT_ID);
        goods.setStartTime(LocalDateTime.now().minusHours(1));
        goods.setEndTime(LocalDateTime.now().plusHours(1));
        when(seckillGoodsService.getByProductId(PRODUCT_ID)).thenReturn(goods);
        when(seckillGoodsService.isInSeckillTime(PRODUCT_ID)).thenReturn(true);
        when(seckillGoodsService.reduceStock(PRODUCT_ID)).thenReturn(false);
        when(mqConsumeRecordService.markCompensatedIfAbsent(MSG_ID)).thenReturn(true);

        consumer.doConsume(message);

        // 补偿恰好一次（置为 COMPENSATED），且绝不 markFail 把状态降级回 FAIL
        verify(mqConsumeRecordService, times(1)).markCompensatedIfAbsent(MSG_ID);
        verify(mqConsumeRecordService, never()).markFail(anyString());
        verify(orderService, never()).createOrder(anyLong(), anyLong(), anyString(), any());
        verify(mqConsumeRecordService, never()).markSuccess(anyString());
    }
}
