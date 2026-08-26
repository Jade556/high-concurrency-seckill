package com.example.seckill.mq;

import com.example.seckill.common.SeckillRedisKeys;
import com.example.seckill.common.SeckillResultStatus;
import com.example.seckill.entity.Order;
import com.example.seckill.entity.Product;
import com.example.seckill.entity.SeckillGoods;
import com.example.seckill.entity.SeckillOrder;
import com.example.seckill.exception.BizException;
import com.example.seckill.metrics.SeckillMetrics;
import com.example.seckill.service.MqConsumeRecordService;
import com.example.seckill.service.OrderService;
import com.example.seckill.service.ProductService;
import com.example.seckill.service.SeckillGoodsService;
import com.example.seckill.service.SeckillOrderService;
import com.rabbitmq.client.Channel;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

@Component
public class SeckillConsumer {

    private final SeckillGoodsService seckillGoodsService;
    private final SeckillOrderService seckillOrderService;
    private final OrderService orderService;
    private final ProductService productService;
    private final MqConsumeRecordService mqConsumeRecordService;
    private final StringRedisTemplate stringRedisTemplate;
    private final SeckillMetrics metrics;

    public SeckillConsumer(SeckillGoodsService seckillGoodsService,
                           SeckillOrderService seckillOrderService,
                           OrderService orderService,
                           ProductService productService,
                           MqConsumeRecordService mqConsumeRecordService,
                           StringRedisTemplate stringRedisTemplate,
                           SeckillMetrics metrics) {
        this.seckillGoodsService = seckillGoodsService;
        this.seckillOrderService = seckillOrderService;
        this.orderService = orderService;
        this.productService = productService;
        this.mqConsumeRecordService = mqConsumeRecordService;
        this.stringRedisTemplate = stringRedisTemplate;
        this.metrics = metrics;
    }

    @RabbitListener(queues = "seckill.queue")
    public void receive(SeckillMessage message, Channel channel, Message mqMessage) throws IOException {
        long deliveryTag = mqMessage.getMessageProperties().getDeliveryTag();
        long start = System.nanoTime();
        String outcome = "success";

        try {
            doConsume(message);
            channel.basicAck(deliveryTag, false);
        } catch (BizException e) {
            outcome = "biz_fail";
            channel.basicNack(deliveryTag, false, false);
            throw e;
        } catch (Exception e) {
            outcome = "error";
            channel.basicNack(deliveryTag, false, false);
            throw e;
        } finally {
            metrics.recordConsume(System.nanoTime() - start, outcome);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void doConsume(SeckillMessage message) {
        Long userId = message.getUserId();
        Long productId = message.getProductId();
        String messageId = message.getMessageId();

        String resultKey = buildResultKey(userId, productId);
        String stockKey = SeckillRedisKeys.STOCK_KEY_PREFIX + productId;
        String userKey = SeckillRedisKeys.USER_KEY_PREFIX + productId;

        boolean inserted = mqConsumeRecordService.tryInsertProcessing(messageId, userId, productId);
        if (!inserted) {
            return;
        }

        try {
            SeckillOrder oldOrder = seckillOrderService.getByUserIdAndProductId(userId, productId);
            if (oldOrder != null) {
                stringRedisTemplate.opsForValue().set(
                        resultKey,
                        SeckillResultStatus.SUCCESS_PREFIX + oldOrder.getOrderId(),
                        30,
                        TimeUnit.MINUTES
                );
                mqConsumeRecordService.markSuccess(messageId);
                return;
            }

            SeckillGoods seckillGoods = seckillGoodsService.getByProductId(productId);
            if (seckillGoods == null) {
                throw new BizException("秒杀商品不存在, productId=" + productId);
            }

            if (!seckillGoodsService.isInSeckillTime(productId)) {
                // compensateOnce 已把状态置为 COMPENSATED，此处不能再 markFail 降级为 FAIL，
                // 否则定时对账会把这条已补偿记录当作待补偿再补一次，导致 Redis 库存二次 +1。
                compensateOnce(messageId, stockKey, userKey, userId);
                stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_SYSTEM, 30, TimeUnit.MINUTES);
                return;
            }

            boolean stockSuccess = seckillGoodsService.reduceStock(productId);
            if (!stockSuccess) {
                // 同上：compensateOnce 已置 COMPENSATED，不再 markFail 降级，避免对账二次补偿。
                compensateOnce(messageId, stockKey, userKey, userId);
                stringRedisTemplate.opsForValue().set(
                        resultKey,
                        SeckillResultStatus.FAIL_OUT_OF_STOCK,
                        30,
                        TimeUnit.MINUTES
                );
                return;
            }

            Product product = productService.getById(productId);
            if (product == null) {
                throw new BizException("商品不存在, productId=" + productId);
            }

            Order order = orderService.createOrder(
                    userId,
                    productId,
                    product.getProductName(),
                    seckillGoods.getSeckillPrice()
            );

            SeckillOrder seckillOrder = new SeckillOrder();
            seckillOrder.setUserId(userId);
            seckillOrder.setProductId(productId);
            seckillOrder.setOrderId(order.getId());
            seckillOrder.setCreateTime(LocalDateTime.now());
            seckillOrderService.save(seckillOrder);

            stringRedisTemplate.opsForValue().set(
                    resultKey,
                    SeckillResultStatus.SUCCESS_PREFIX + order.getId(),
                    30,
                    TimeUnit.MINUTES
            );
            mqConsumeRecordService.markSuccess(messageId);

        } catch (DuplicateKeyException e) {
            SeckillOrder oldOrder = seckillOrderService.getByUserIdAndProductId(userId, productId);
            if (oldOrder != null) {
                stringRedisTemplate.opsForValue().set(
                        resultKey,
                        SeckillResultStatus.SUCCESS_PREFIX + oldOrder.getOrderId(),
                        30,
                        TimeUnit.MINUTES
                );
                mqConsumeRecordService.markSuccess(messageId);
                return;
            }

            compensateOnce(messageId, stockKey, userKey, userId);
            stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_REPEAT, 30, TimeUnit.MINUTES);
            mqConsumeRecordService.markFail(messageId);
            throw new BizException("重复下单异常");

        } catch (Exception e) {
            compensateOnce(messageId, stockKey, userKey, userId);
            stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_DB, 30, TimeUnit.MINUTES);
            mqConsumeRecordService.markFail(messageId);

            if (e instanceof BizException) {
                throw e;
            }
            throw new BizException("秒杀处理异常");
        }
    }

    private String buildResultKey(Long userId, Long productId) {
        return SeckillRedisKeys.RESULT_KEY_PREFIX + userId + ":" + productId;
    }

    private void compensateOnce(String messageId, String stockKey, String userKey, Long userId) {
        boolean shouldCompensate = mqConsumeRecordService.markCompensatedIfAbsent(messageId);
        if (!shouldCompensate) {
            return;
        }

        stringRedisTemplate.opsForValue().increment(stockKey);
        stringRedisTemplate.opsForSet().remove(userKey, String.valueOf(userId));

        String compensateKey = SeckillRedisKeys.COMPENSATE_KEY_PREFIX + messageId;
        stringRedisTemplate.opsForValue().set(compensateKey, "1", 1, TimeUnit.DAYS);

        metrics.incrCompensate("consumer");
    }
}