package com.example.seckill.common;

public final class SeckillResultStatus {

    private SeckillResultStatus() {
    }

    public static final String QUEUING = "QUEUING";
    public static final String SUCCESS_PREFIX = "SUCCESS:";
    public static final String FAIL_OUT_OF_STOCK = "FAIL:OUT_OF_STOCK";
    public static final String FAIL_REPEAT = "FAIL:REPEAT";
    public static final String FAIL_SYSTEM = "FAIL:SYSTEM_ERROR";
    public static final String FAIL_MQ = "FAIL:MQ_ERROR";
    public static final String FAIL_DB = "FAIL:DB_ERROR";
    public static final String FAIL_FINAL = "FAIL:FINAL";
    public static final String FAIL_PATH = "FAIL:INVALID_PATH";
    public static final String FAIL_RATE_LIMIT = "FAIL:RATE_LIMIT";
}