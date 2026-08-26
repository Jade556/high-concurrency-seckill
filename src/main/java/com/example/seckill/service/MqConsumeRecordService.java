package com.example.seckill.service;

import com.example.seckill.entity.MqConsumeRecord;

import java.util.List;

public interface MqConsumeRecordService {

    boolean tryInsertProcessing(String messageId, Long userId, Long productId);

    void markSuccess(String messageId);

    void markFail(String messageId);

    /**
     * 尝试把 messageId 对应记录的状态从"待补偿"翻转为"已补偿"。
     * 仅当记录不存在或当前状态不是 COMPENSATED(3) 时返回 true，避免重复回滚。
     */
    boolean markCompensatedIfAbsent(String messageId);

    MqConsumeRecord getByMessageId(String messageId);

    /**
     * 扫描创建时间早于 thresholdSeconds 秒、且状态在 statusList 内的记录。
     * 用于对账：找出处理失败 / 长时间排队未完成的消息，进行兜底补偿。
     */
    List<MqConsumeRecord> listStaleByStatus(List<Integer> statusList, long thresholdSeconds, int limit);
}
