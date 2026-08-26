package com.example.seckill.service;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.example.seckill.entity.MqConsumeRecord;
import com.example.seckill.mapper.MqConsumeRecordMapper;
import com.example.seckill.service.impl.MqConsumeRecordServiceImpl;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MqConsumeRecordServiceImpl 单元测试。覆盖：
 *   - tryInsertProcessing 成功 / 主键冲突时返回值
 *   - markSuccess / markFail / markCompensatedIfAbsent 调用语义
 *   - listStaleByStatus 在 status 列表为空时短路返回空列表
 */
@ExtendWith(MockitoExtension.class)
class MqConsumeRecordServiceImplTest {

    @Mock MqConsumeRecordMapper mapper;
    MqConsumeRecordServiceImpl service;

    private static final String MSG_ID = "msg-abc";
    private static final Long USER_ID = 11L;
    private static final Long PRODUCT_ID = 3L;

    /**
     * 让 MyBatis-Plus 预热 MqConsumeRecord 的 lambda 字段缓存。
     * 不预热的话直接 new LambdaUpdateWrapper 会因为 mapper 未注册而抛
     * "can not find lambda cache for this entity"。
     */
    @BeforeAll
    static void primeMybatisPlusLambdaCache() {
        Configuration cfg = new Configuration();
        MapperBuilderAssistant assistant =
                new MapperBuilderAssistant(cfg, "");
        assistant.setCurrentNamespace(MqConsumeRecordMapper.class.getName());
        TableInfoHelper.initTableInfo(assistant, MqConsumeRecord.class);
    }

    @BeforeEach
    void setUp() {
        service = new MqConsumeRecordServiceImpl(mapper);
    }

    // ---------------- tryInsertProcessing ----------------

    @Test
    @DisplayName("tryInsertProcessing：insert 返回 1 → true，写入字段齐全且 status=PROCESSING")
    void tryInsertReturnsTrueAndFillsFields() {
        when(mapper.insert(any(MqConsumeRecord.class))).thenReturn(1);

        boolean ok = service.tryInsertProcessing(MSG_ID, USER_ID, PRODUCT_ID);
        assertTrue(ok);

        ArgumentCaptor<MqConsumeRecord> captor = ArgumentCaptor.forClass(MqConsumeRecord.class);
        verify(mapper).insert(captor.capture());
        MqConsumeRecord r = captor.getValue();
        assertEquals(MSG_ID, r.getMessageId());
        assertEquals(USER_ID, r.getUserId());
        assertEquals(PRODUCT_ID, r.getProductId());
        assertEquals(Integer.valueOf(MqConsumeRecordServiceImpl.STATUS_PROCESSING), r.getStatus());
    }

    @Test
    @DisplayName("tryInsertProcessing：主键冲突（DuplicateKeyException）→ false，不抛出")
    void tryInsertSwallowsDuplicateKey() {
        when(mapper.insert(any(MqConsumeRecord.class)))
                .thenThrow(new DuplicateKeyException("dup"));

        assertFalse(service.tryInsertProcessing(MSG_ID, USER_ID, PRODUCT_ID));
    }

    @Test
    @DisplayName("tryInsertProcessing：insert 返回 0 → false")
    void tryInsertReturnsFalseWhenInsertReturnsZero() {
        when(mapper.insert(any(MqConsumeRecord.class))).thenReturn(0);
        assertFalse(service.tryInsertProcessing(MSG_ID, USER_ID, PRODUCT_ID));
    }

    // ---------------- markSuccess / markFail ----------------

    @Test
    @DisplayName("markSuccess：调用一次 update，第一个参数为 null（用 wrapper 设值）")
    void markSuccessIssuesOneUpdate() {
        service.markSuccess(MSG_ID);
        verify(mapper, times(1)).update(isNull(), any());
    }

    @Test
    @DisplayName("markFail：调用一次 update")
    void markFailIssuesOneUpdate() {
        service.markFail(MSG_ID);
        verify(mapper, times(1)).update(isNull(), any());
    }

    // ---------------- markCompensatedIfAbsent ----------------

    @Test
    @DisplayName("markCompensatedIfAbsent：更新命中 1 行 → true")
    void compensateReturnsTrueWhenRowUpdated() {
        when(mapper.update(isNull(), any())).thenReturn(1);
        assertTrue(service.markCompensatedIfAbsent(MSG_ID));
    }

    @Test
    @DisplayName("markCompensatedIfAbsent：已是 COMPENSATED（更新 0 行）→ false")
    void compensateReturnsFalseWhenNoRowUpdated() {
        when(mapper.update(isNull(), any())).thenReturn(0);
        assertFalse(service.markCompensatedIfAbsent(MSG_ID));
    }

    // ---------------- listStaleByStatus ----------------

    @Test
    @DisplayName("listStaleByStatus：statusList 为空 → 直接返回空列表，不查 DB")
    void listStaleShortCircuitsOnEmptyStatus() {
        List<MqConsumeRecord> r1 = service.listStaleByStatus(null, 60, 10);
        List<MqConsumeRecord> r2 = service.listStaleByStatus(List.of(), 60, 10);

        assertTrue(r1.isEmpty());
        assertTrue(r2.isEmpty());
        verify(mapper, never()).selectList(any());
    }

    @Test
    @DisplayName("listStaleByStatus：非空 statusList → 调 mapper 并透传结果")
    void listStaleQueriesMapperWhenStatusProvided() {
        MqConsumeRecord rec = new MqConsumeRecord();
        rec.setMessageId(MSG_ID);
        List<MqConsumeRecord> stub = List.of(rec);
        when(mapper.selectList(any())).thenReturn(stub);

        List<MqConsumeRecord> r = service.listStaleByStatus(
                List.of(MqConsumeRecordServiceImpl.STATUS_PROCESSING), 30, 5);

        assertSame(stub, r);
        verify(mapper, times(1)).selectList(any());
    }

    // ---------------- getByMessageId ----------------

    @Test
    @DisplayName("getByMessageId：透传 mapper.selectOne 结果")
    void getByMessageIdReturnsMapperResult() {
        MqConsumeRecord rec = new MqConsumeRecord();
        when(mapper.selectOne(any())).thenReturn(rec);

        assertSame(rec, service.getByMessageId(MSG_ID));
    }
}
