package com.example.seckill.task;

import com.example.seckill.common.SeckillRedisKeys;
import com.example.seckill.common.SeckillResultStatus;
import com.example.seckill.entity.MqConsumeRecord;
import com.example.seckill.entity.SeckillGoods;
import com.example.seckill.entity.SeckillOrder;
import com.example.seckill.metrics.SeckillMetrics;
import com.example.seckill.service.MqConsumeRecordService;
import com.example.seckill.service.SeckillGoodsService;
import com.example.seckill.service.SeckillOrderService;
import com.example.seckill.service.impl.MqConsumeRecordServiceImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 秒杀对账任务。
 *
 * 两类兜底：
 *  1) 扫描长期停在 PROCESSING / FAIL 但未补偿的消费记录 → 主动补偿 Redis；
 *  2) 对每个秒杀商品做库存等式校验：
 *     initialStock == redisStock + dbOrderCount + 待补偿占用
 *     如果发现 Redis 库存比预期少（说明有消息丢失或补偿丢失），把差额补回 Redis。
 *
 * 设计原则：宁可少补，不可多补。对账只做"加回 Redis 库存"，绝不主动减。
 */
@Component
public class SeckillReconcileTask {

    private static final Logger log = LoggerFactory.getLogger(SeckillReconcileTask.class);

    private static final long STALE_THRESHOLD_SECONDS = 60L;
    private static final int SCAN_BATCH = 200;

    private final MqConsumeRecordService mqConsumeRecordService;
    private final SeckillGoodsService seckillGoodsService;
    private final SeckillOrderService seckillOrderService;
    private final StringRedisTemplate stringRedisTemplate;
    private final SeckillMetrics metrics;

    public SeckillReconcileTask(MqConsumeRecordService mqConsumeRecordService,
                                SeckillGoodsService seckillGoodsService,
                                SeckillOrderService seckillOrderService,
                                StringRedisTemplate stringRedisTemplate,
                                SeckillMetrics metrics) {
        this.mqConsumeRecordService = mqConsumeRecordService;
        this.seckillGoodsService = seckillGoodsService;
        this.seckillOrderService = seckillOrderService;
        this.stringRedisTemplate = stringRedisTemplate;
        this.metrics = metrics;
    }

    /**
     * 第一道兜底：扫描"卡住的消费记录"。
     * 长时间停留在 PROCESSING / FAIL 状态但未补偿的，主动回滚 Redis。
     */
    @Scheduled(fixedDelayString = "${seckill.reconcile.record.fixed-delay-ms:30000}",
               initialDelayString = "${seckill.reconcile.record.initial-delay-ms:60000}")
    public void reconcileStaleRecords() {
        List<MqConsumeRecord> stale = mqConsumeRecordService.listStaleByStatus(
                List.of(MqConsumeRecordServiceImpl.STATUS_PROCESSING,
                        MqConsumeRecordServiceImpl.STATUS_FAIL),
                STALE_THRESHOLD_SECONDS,
                SCAN_BATCH);
        if (stale.isEmpty()) {
            return;
        }

        log.info("[Reconcile] 发现 {} 条滞留消费记录，开始补偿", stale.size());
        for (MqConsumeRecord record : stale) {
            try {
                compensateRecord(record);
            } catch (Exception e) {
                log.error("[Reconcile] 补偿单条记录失败: messageId={}", record.getMessageId(), e);
            }
        }
    }

    /**
     * 第二道兜底：库存等式对账。
     * 处理消息完全没消费、DLX 也没收到的极端情况——直接根据
     *   diff = initialStock - redisStock - dbOrderCount
     * 把缺失的部分加回 Redis 库存。
     */
    @Scheduled(fixedDelayString = "${seckill.reconcile.stock.fixed-delay-ms:120000}",
               initialDelayString = "${seckill.reconcile.stock.initial-delay-ms:90000}")
    public void reconcileStockEquation() {
        List<SeckillGoods> goodsList = seckillGoodsService.listAll();
        for (SeckillGoods goods : goodsList) {
            try {
                reconcileSingleStock(goods);
            } catch (Exception e) {
                log.error("[Reconcile] 单商品库存对账失败: productId={}", goods.getProductId(), e);
            }
        }
    }

    private void compensateRecord(MqConsumeRecord record) {
        String messageId = record.getMessageId();
        Long userId = record.getUserId();
        Long productId = record.getProductId();

        SeckillOrder existed = seckillOrderService.getByUserIdAndProductId(userId, productId);
        if (existed != null) {
            mqConsumeRecordService.markSuccess(messageId);
            String resultKey = SeckillRedisKeys.RESULT_KEY_PREFIX + userId + ":" + productId;
            stringRedisTemplate.opsForValue().set(
                    resultKey,
                    SeckillResultStatus.SUCCESS_PREFIX + existed.getOrderId(),
                    30,
                    TimeUnit.MINUTES);
            log.info("[Reconcile] 记录实际已成功，仅修正状态: messageId={}", messageId);
            return;
        }

        boolean acquired = mqConsumeRecordService.markCompensatedIfAbsent(messageId);
        if (!acquired) {
            return;
        }

        String stockKey = SeckillRedisKeys.STOCK_KEY_PREFIX + productId;
        String userKey = SeckillRedisKeys.USER_KEY_PREFIX + productId;
        stringRedisTemplate.opsForValue().increment(stockKey);
        stringRedisTemplate.opsForSet().remove(userKey, String.valueOf(userId));

        String resultKey = SeckillRedisKeys.RESULT_KEY_PREFIX + userId + ":" + productId;
        stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_FINAL, 30, TimeUnit.MINUTES);

        String compensateKey = SeckillRedisKeys.COMPENSATE_KEY_PREFIX + messageId;
        stringRedisTemplate.opsForValue().set(compensateKey, "1", 1, TimeUnit.DAYS);

        metrics.incrCompensate("reconcile");

        log.warn("[Reconcile] 主动补偿成功: messageId={}, userId={}, productId={}",
                messageId, userId, productId);
    }

    private void reconcileSingleStock(SeckillGoods goods) {
        Long productId = goods.getProductId();

        SeckillGoods latest = seckillGoodsService.getByProductId(productId);
        if (latest == null || latest.getStockCount() == null) {
            return;
        }
        int dbStock = latest.getStockCount();

        String stockKey = SeckillRedisKeys.STOCK_KEY_PREFIX + productId;
        String stockStr = stringRedisTemplate.opsForValue().get(stockKey);
        if (stockStr == null) {
            return;
        }
        long redisStock = Long.parseLong(stockStr);

        String markerKey = SeckillRedisKeys.RECONCILE_DIFF_KEY_PREFIX + productId;

        if (redisStock >= dbStock) {
            stringRedisTemplate.delete(markerKey);
            return;
        }

        long diff = dbStock - redisStock;
        String previous = stringRedisTemplate.opsForValue().get(markerKey);
        if (previous == null || !previous.equals(String.valueOf(diff))) {
            stringRedisTemplate.opsForValue().set(markerKey, String.valueOf(diff), 10, TimeUnit.MINUTES);
            log.info("[Reconcile] 库存差额首次出现，本轮不补，待下轮确认: productId={}, dbStock={}, redisStock={}, diff={}",
                    productId, dbStock, redisStock, diff);
            return;
        }

        log.warn("[Reconcile] 库存差额连续两轮一致，开始补齐: productId={}, dbStock={}, redisStock={}, diff={}",
                productId, dbStock, redisStock, diff);
        Long after = stringRedisTemplate.opsForValue().increment(stockKey, diff);
        stringRedisTemplate.delete(markerKey);
        metrics.incrReconcileDiff(productId, diff);
        log.warn("[Reconcile] 已补齐 Redis 库存: productId={}, redisStockAfter={}", productId, after);
    }
}
