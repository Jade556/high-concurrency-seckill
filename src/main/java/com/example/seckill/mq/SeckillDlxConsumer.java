package com.example.seckill.mq;

import com.example.seckill.common.SeckillRedisKeys;
import com.example.seckill.common.SeckillResultStatus;
import com.example.seckill.entity.MqConsumeRecord;
import com.example.seckill.entity.SeckillOrder;
import com.example.seckill.metrics.SeckillMetrics;
import com.example.seckill.service.MqConsumeRecordService;
import com.example.seckill.service.SeckillGoodsService;
import com.example.seckill.service.SeckillOrderService;
import com.example.seckill.service.impl.MqConsumeRecordServiceImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
public class SeckillDlxConsumer {

    private static final Logger log = LoggerFactory.getLogger(SeckillDlxConsumer.class);

    private final StringRedisTemplate stringRedisTemplate;
    private final MqConsumeRecordService mqConsumeRecordService;
    private final SeckillOrderService seckillOrderService;
    private final SeckillGoodsService seckillGoodsService;
    private final SeckillMetrics metrics;

    public SeckillDlxConsumer(StringRedisTemplate stringRedisTemplate,
                              MqConsumeRecordService mqConsumeRecordService,
                              SeckillOrderService seckillOrderService,
                              SeckillGoodsService seckillGoodsService,
                              SeckillMetrics metrics) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.mqConsumeRecordService = mqConsumeRecordService;
        this.seckillOrderService = seckillOrderService;
        this.seckillGoodsService = seckillGoodsService;
        this.metrics = metrics;
    }

    @RabbitListener(queues = "seckill.dlx.queue")
    public void receive(SeckillMessage message) {
        metrics.incrDlx();

        Long userId = message.getUserId();
        Long productId = message.getProductId();
        String messageId = message.getMessageId();
        String resultKey = SeckillRedisKeys.RESULT_KEY_PREFIX + userId + ":" + productId;

        SeckillOrder existed = seckillOrderService.getByUserIdAndProductId(userId, productId);
        if (existed != null) {
            stringRedisTemplate.opsForValue().set(
                    resultKey,
                    SeckillResultStatus.SUCCESS_PREFIX + existed.getOrderId(),
                    30,
                    TimeUnit.MINUTES
            );
            mqConsumeRecordService.markSuccess(messageId);
            log.warn("[DLX] 死信但订单已存在，跳过回滚: messageId={}, userId={}, productId={}, orderId={}",
                    messageId, userId, productId, existed.getOrderId());
            return;
        }

        MqConsumeRecord record = mqConsumeRecordService.getByMessageId(messageId);
        if (record != null && record.getStatus() != null
                && record.getStatus() == MqConsumeRecordServiceImpl.STATUS_COMPENSATED) {
            stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_FINAL, 30, TimeUnit.MINUTES);
            log.info("[DLX] 已被业务消费者补偿过，仅更新最终结果: messageId={}", messageId);
            return;
        }

        boolean acquired = mqConsumeRecordService.markCompensatedIfAbsent(messageId);
        if (!acquired) {
            log.info("[DLX] 并发补偿被其他流程抢先: messageId={}", messageId);
            return;
        }

        rollbackRedis(productId, userId);
        markDbStockRefilled(productId);
        stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_FINAL, 30, TimeUnit.MINUTES);

        String compensateKey = SeckillRedisKeys.COMPENSATE_KEY_PREFIX + messageId;
        stringRedisTemplate.opsForValue().set(compensateKey, "1", 1, TimeUnit.DAYS);

        metrics.incrCompensate("dlx");

        log.warn("[DLX] 死信回滚完成: messageId={}, userId={}, productId={}", messageId, userId, productId);
    }

    private void rollbackRedis(Long productId, Long userId) {
        String stockKey = SeckillRedisKeys.STOCK_KEY_PREFIX + productId;
        String userKey = SeckillRedisKeys.USER_KEY_PREFIX + productId;
        stringRedisTemplate.opsForValue().increment(stockKey);
        stringRedisTemplate.opsForSet().remove(userKey, String.valueOf(userId));
    }

    /**
     * 如果业务消费者执行到 DB 扣库存之后才挂掉（事务回滚），DB 库存其实没扣减，无需补 DB；
     * 但如果消费者扣 DB 成功后才异常进入死信（非常罕见），需要把 DB 库存补回去。
     * 为简化处理：只有当不存在订单时调用这里，DB 扣减如果伴随事务成功一定会有 SeckillOrder，
     * 因此走到这一步表示 DB 没扣过，无需调用 increaseStock。
     */
    private void markDbStockRefilled(Long productId) {
        // 占位钩子：当前不需要补 DB 库存。
        // 保留方法便于未来"非事务扣减场景"接入。
    }
}
