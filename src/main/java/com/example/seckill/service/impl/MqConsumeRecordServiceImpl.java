package com.example.seckill.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.example.seckill.entity.MqConsumeRecord;
import com.example.seckill.mapper.MqConsumeRecordMapper;
import com.example.seckill.service.MqConsumeRecordService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class MqConsumeRecordServiceImpl implements MqConsumeRecordService {

    public static final int STATUS_PROCESSING = 0;
    public static final int STATUS_SUCCESS = 1;
    public static final int STATUS_FAIL = 2;
    public static final int STATUS_COMPENSATED = 3;

    private final MqConsumeRecordMapper mqConsumeRecordMapper;

    public MqConsumeRecordServiceImpl(MqConsumeRecordMapper mqConsumeRecordMapper) {
        this.mqConsumeRecordMapper = mqConsumeRecordMapper;
    }

    @Override
    public boolean tryInsertProcessing(String messageId, Long userId, Long productId) {
        try {
            MqConsumeRecord record = new MqConsumeRecord();
            record.setMessageId(messageId);
            record.setUserId(userId);
            record.setProductId(productId);
            record.setStatus(STATUS_PROCESSING);
            return mqConsumeRecordMapper.insert(record) > 0;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public void markSuccess(String messageId) {
        mqConsumeRecordMapper.update(
                null,
                new LambdaUpdateWrapper<MqConsumeRecord>()
                        .eq(MqConsumeRecord::getMessageId, messageId)
                        .set(MqConsumeRecord::getStatus, STATUS_SUCCESS)
        );
    }

    @Override
    public void markFail(String messageId) {
        mqConsumeRecordMapper.update(
                null,
                new LambdaUpdateWrapper<MqConsumeRecord>()
                        .eq(MqConsumeRecord::getMessageId, messageId)
                        .set(MqConsumeRecord::getStatus, STATUS_FAIL)
        );
    }

    @Override
    public boolean markCompensatedIfAbsent(String messageId) {
        int updated = mqConsumeRecordMapper.update(
                null,
                new LambdaUpdateWrapper<MqConsumeRecord>()
                        .eq(MqConsumeRecord::getMessageId, messageId)
                        .ne(MqConsumeRecord::getStatus, STATUS_COMPENSATED)
                        .set(MqConsumeRecord::getStatus, STATUS_COMPENSATED)
        );
        return updated > 0;
    }

    @Override
    public MqConsumeRecord getByMessageId(String messageId) {
        return mqConsumeRecordMapper.selectOne(
                new LambdaQueryWrapper<MqConsumeRecord>()
                        .eq(MqConsumeRecord::getMessageId, messageId)
        );
    }

    @Override
    public List<MqConsumeRecord> listStaleByStatus(List<Integer> statusList, long thresholdSeconds, int limit) {
        if (statusList == null || statusList.isEmpty()) {
            return List.of();
        }
        LocalDateTime cutoff = LocalDateTime.now().minusSeconds(thresholdSeconds);
        return mqConsumeRecordMapper.selectList(
                new LambdaQueryWrapper<MqConsumeRecord>()
                        .in(MqConsumeRecord::getStatus, statusList)
                        .lt(MqConsumeRecord::getCreateTime, cutoff)
                        .orderByAsc(MqConsumeRecord::getCreateTime)
                        .last("LIMIT " + Math.max(1, limit))
        );
    }
}
