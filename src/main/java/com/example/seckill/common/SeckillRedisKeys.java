package com.example.seckill.common;

public final class SeckillRedisKeys {

    private SeckillRedisKeys() {
    }

    public static final String STOCK_KEY_PREFIX = "seckill:stock:";
    public static final String USER_KEY_PREFIX = "seckill:users:";
    public static final String RESULT_KEY_PREFIX = "seckill:result:";
    public static final String COMPENSATE_KEY_PREFIX = "seckill:compensate:";
    public static final String RATE_LIMIT_KEY_PREFIX = "seckill:limit:";
    public static final String PATH_KEY_PREFIX = "seckill:path:";
    public static final String RECONCILE_DIFF_KEY_PREFIX = "seckill:reconcile:diff:";
}