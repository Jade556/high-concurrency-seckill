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
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import io.micrometer.core.instrument.Timer;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/seckill")
@Validated
public class SeckillController {

    private final SeckillOrderService seckillOrderService;
    private final SeckillGoodsService seckillGoodsService;
    private final StringRedisTemplate stringRedisTemplate;
    private final DefaultRedisScript<Long> seckillScript;
    private final SeckillProducer seckillProducer;
    private final SeckillPathService seckillPathService;
    private final SeckillMetrics metrics;

    public SeckillController(SeckillOrderService seckillOrderService,
                             SeckillGoodsService seckillGoodsService,
                             StringRedisTemplate stringRedisTemplate,
                             DefaultRedisScript<Long> seckillScript,
                             SeckillProducer seckillProducer,
                             SeckillPathService seckillPathService,
                             SeckillMetrics metrics) {
        this.seckillOrderService = seckillOrderService;
        this.seckillGoodsService = seckillGoodsService;
        this.stringRedisTemplate = stringRedisTemplate;
        this.seckillScript = seckillScript;
        this.seckillProducer = seckillProducer;
        this.seckillPathService = seckillPathService;
        this.metrics = metrics;
    }

    @GetMapping("/path")
    public Result<String> getPath(@RequestParam @NotNull(message = "productId不能为空")
                                  @Positive(message = "productId必须大于0") Long productId) {
        User user = getCurrentUser();

        if (!seckillGoodsService.isInSeckillTime(productId)) {
            throw new BizException("当前不在秒杀时间内");
        }

        String path = seckillPathService.createPath(user.getId(), productId);
        return Result.success("获取秒杀路径成功", path);
    }

    @PostMapping("/{path}/{productId}")
    public Result<String> seckill(@PathVariable @NotBlank(message = "path不能为空") String path,
                                  @PathVariable @NotNull(message = "productId不能为空")
                                  @Positive(message = "productId必须大于0") Long productId) {

        Timer.Sample sample = metrics.startSample();
        String resultTag = "enqueued";
        User user = getCurrentUser();
        Long userId = user.getId();
        String resultKey = buildResultKey(userId, productId);

        try {
            if (!seckillPathService.checkPath(userId, productId, path)) {
                stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_PATH, 30, TimeUnit.MINUTES);
                resultTag = "rejected_path";
                metrics.incrReject("invalid_path");
                throw new BizException("请求非法");
            }

            if (!seckillGoodsService.isInSeckillTime(productId)) {
                stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_SYSTEM, 30, TimeUnit.MINUTES);
                resultTag = "rejected_time";
                metrics.incrReject("out_of_time");
                throw new BizException("当前不在秒杀时间内");
            }

            if (!tryAcquireRateLimit(userId, productId)) {
                stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_RATE_LIMIT, 30, TimeUnit.MINUTES);
                resultTag = "rejected_rate";
                metrics.incrReject("rate_limit");
                throw new BizException("请求过于频繁，请稍后重试");
            }

            String stockKey = SeckillRedisKeys.STOCK_KEY_PREFIX + productId;
            String userKey = SeckillRedisKeys.USER_KEY_PREFIX + productId;

            Long result = stringRedisTemplate.execute(
                    seckillScript,
                    Arrays.asList(stockKey, userKey),
                    String.valueOf(userId)
            );

            if (result == null) {
                stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_SYSTEM, 30, TimeUnit.MINUTES);
                resultTag = "rejected_lua_null";
                metrics.incrReject("lua_null");
                throw new BizException("系统异常");
            }

            if (result == 0) {
                stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_OUT_OF_STOCK, 30, TimeUnit.MINUTES);
                resultTag = "rejected_out_of_stock";
                metrics.incrReject("out_of_stock");
                throw new BizException("库存不足");
            }

            if (result == 2) {
                stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_REPEAT, 30, TimeUnit.MINUTES);
                resultTag = "rejected_repeat";
                metrics.incrReject("repeat");
                throw new BizException("不能重复下单");
            }

            stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.QUEUING, 30, TimeUnit.MINUTES);

            try {
                String messageId = seckillProducer.send(userId, productId);
                return Result.success("请求已受理，正在排队中", messageId);
            } catch (Exception e) {
                rollbackRedisSeckill(stockKey, userKey, userId);
                stringRedisTemplate.opsForValue().set(resultKey, SeckillResultStatus.FAIL_MQ, 30, TimeUnit.MINUTES);
                resultTag = "rejected_mq";
                metrics.incrReject("mq_send_fail");
                throw new BizException("系统繁忙，请重试");
            }
        } finally {
            metrics.stopRequestTimer(sample, resultTag);
        }
    }

    @GetMapping("/result")
    public Result<String> result(@RequestParam @NotNull(message = "productId不能为空")
                                 @Positive(message = "productId必须大于0") Long productId) {
        User user = getCurrentUser();
        Long userId = user.getId();

        String resultKey = buildResultKey(userId, productId);
        String result = stringRedisTemplate.opsForValue().get(resultKey);

        if (result == null) {
            SeckillOrder seckillOrder = seckillOrderService.getByUserIdAndProductId(userId, productId);
            if (seckillOrder != null) {
                return Result.success("秒杀成功", "订单ID：" + seckillOrder.getOrderId());
            }
            throw new BizException("暂无结果");
        }

        if (result.startsWith(SeckillResultStatus.SUCCESS_PREFIX)) {
            return Result.success("秒杀成功", "订单ID：" + result.substring(SeckillResultStatus.SUCCESS_PREFIX.length()));
        }

        if (SeckillResultStatus.QUEUING.equals(result)) {
            return Result.success("排队中", "QUEUING");
        }

        switch (result) {
            case SeckillResultStatus.FAIL_OUT_OF_STOCK:
                throw new BizException("秒杀失败，库存不足");
            case SeckillResultStatus.FAIL_REPEAT:
                throw new BizException("秒杀失败，不能重复下单");
            case SeckillResultStatus.FAIL_MQ:
                throw new BizException("秒杀失败，消息投递异常");
            case SeckillResultStatus.FAIL_PATH:
                throw new BizException("秒杀失败，请求非法");
            case SeckillResultStatus.FAIL_RATE_LIMIT:
                throw new BizException("秒杀失败，请求过于频繁");
            case SeckillResultStatus.FAIL_FINAL:
                throw new BizException("秒杀失败，系统最终处理失败");
            default:
                throw new BizException("秒杀失败，系统异常");
        }
    }

    private User getCurrentUser() {
        User user = UserContext.getUser();
        if (user == null) {
            throw new BizException(401, "未登录");
        }
        return user;
    }

    private String buildResultKey(Long userId, Long productId) {
        return SeckillRedisKeys.RESULT_KEY_PREFIX + userId + ":" + productId;
    }

    private void rollbackRedisSeckill(String stockKey, String userKey, Long userId) {
        stringRedisTemplate.opsForValue().increment(stockKey);
        stringRedisTemplate.opsForSet().remove(userKey, String.valueOf(userId));
    }

    private boolean tryAcquireRateLimit(Long userId, Long productId) {
        String limitKey = SeckillRedisKeys.RATE_LIMIT_KEY_PREFIX + userId + ":" + productId;
        Long count = stringRedisTemplate.opsForValue().increment(limitKey);
        if (count != null && count == 1L) {
            stringRedisTemplate.expire(limitKey, 5, TimeUnit.SECONDS);
        }
        return count != null && count <= 5;
    }
}