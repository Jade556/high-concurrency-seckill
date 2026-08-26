package com.example.seckill.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 秒杀业务指标集中入口。所有埋点都走这里，避免散落在业务代码里的 metric 字符串。
 */
@Component
public class SeckillMetrics {

    public static final String TIMER_REQUEST = "seckill.request";
    public static final String TIMER_CONSUME = "seckill.consume";
    public static final String COUNTER_REJECT = "seckill.request.reject";
    public static final String COUNTER_COMPENSATE = "seckill.consume.compensate";
    public static final String COUNTER_DLX = "seckill.dlx.total";
    public static final String COUNTER_RECONCILE_DIFF = "seckill.reconcile.diff";

    private final MeterRegistry registry;

    public SeckillMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public MeterRegistry registry() {
        return registry;
    }

    public Timer.Sample startSample() {
        return Timer.start(registry);
    }

    public void stopRequestTimer(Timer.Sample sample, String result) {
        sample.stop(Timer.builder(TIMER_REQUEST)
                .tag("result", result)
                .publishPercentileHistogram()
                .register(registry));
    }

    public void stopConsumeTimer(Timer.Sample sample, String outcome) {
        sample.stop(Timer.builder(TIMER_CONSUME)
                .tag("outcome", outcome)
                .publishPercentileHistogram()
                .register(registry));
    }

    public void incrReject(String reason) {
        Counter.builder(COUNTER_REJECT)
                .tag("reason", reason)
                .register(registry)
                .increment();
    }

    public void incrCompensate(String source) {
        Counter.builder(COUNTER_COMPENSATE)
                .tag("source", source)
                .register(registry)
                .increment();
    }

    public void incrDlx() {
        Counter.builder(COUNTER_DLX)
                .register(registry)
                .increment();
    }

    public void incrReconcileDiff(Long productId, long diff) {
        Counter.builder(COUNTER_RECONCILE_DIFF)
                .tags(Tags.of("productId", String.valueOf(productId)))
                .register(registry)
                .increment(diff);
    }

    public void recordConsume(long nanos, String outcome) {
        Timer.builder(TIMER_CONSUME)
                .tag("outcome", outcome)
                .publishPercentileHistogram()
                .register(registry)
                .record(nanos, TimeUnit.NANOSECONDS);
    }
}
