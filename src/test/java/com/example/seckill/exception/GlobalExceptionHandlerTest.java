package com.example.seckill.exception;

import com.example.seckill.common.Result;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * GlobalExceptionHandler 单元测试。验证不同异常类型映射到 Result 的方式：
 *   - BizException：携带原 code 和 message
 *   - MethodArgumentNotValidException / BindException：取 FieldError 的 defaultMessage
 *   - ConstraintViolationException：拼接所有 violation message
 *   - 其它 Exception：兜底文案
 */
class GlobalExceptionHandlerTest {

    private GlobalExceptionHandler handler;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();
    }

    // ---------------- BizException ----------------

    @Test
    @DisplayName("BizException：保留 code 和 message")
    void bizExceptionKeepsCodeAndMessage() {
        Result<String> r = handler.handleBizException(new BizException(401, "未登录"));
        assertEquals(401, r.getCode());
        assertEquals("未登录", r.getMessage());
    }

    @Test
    @DisplayName("BizException：单参数构造时 code 默认 -1")
    void bizExceptionDefaultCodeIsMinusOne() {
        Result<String> r = handler.handleBizException(new BizException("库存不足"));
        assertEquals(-1, r.getCode());
        assertEquals("库存不足", r.getMessage());
    }

    // ---------------- MethodArgumentNotValidException ----------------

    @Test
    @DisplayName("MethodArgumentNotValidException：使用 FieldError.defaultMessage")
    void methodArgumentNotValidUsesFieldErrorMessage() throws Exception {
        BeanPropertyBindingResult br = new BeanPropertyBindingResult(new Object(), "form");
        br.addError(new FieldError("form", "productId", "productId必须大于0"));

        MethodParameter param = new MethodParameter(
                DummyForm.class.getDeclaredMethod("noop", String.class), 0);
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(param, br);

        Result<String> r = handler.handleMethodArgumentNotValidException(ex);
        assertEquals(-1, r.getCode());
        assertEquals("productId必须大于0", r.getMessage());
    }

    @Test
    @DisplayName("MethodArgumentNotValidException：无 FieldError 时使用默认文案")
    void methodArgumentNotValidFallsBackToDefault() throws Exception {
        BeanPropertyBindingResult br = new BeanPropertyBindingResult(new Object(), "form");
        MethodParameter param = new MethodParameter(
                DummyForm.class.getDeclaredMethod("noop", String.class), 0);
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(param, br);

        Result<String> r = handler.handleMethodArgumentNotValidException(ex);
        assertEquals("请求参数不合法", r.getMessage());
    }

    // ---------------- BindException ----------------

    @Test
    @DisplayName("BindException：使用 FieldError.defaultMessage")
    void bindExceptionUsesFieldErrorMessage() {
        BeanPropertyBindingResult br = new BeanPropertyBindingResult(new Object(), "form");
        br.addError(new FieldError("form", "name", "name 不能为空"));
        BindException ex = new BindException(br);

        Result<String> r = handler.handleBindException(ex);
        assertEquals("name 不能为空", r.getMessage());
    }

    @Test
    @DisplayName("BindException：无 FieldError 时使用默认文案")
    void bindExceptionFallsBackToDefault() {
        BeanPropertyBindingResult br = new BeanPropertyBindingResult(new Object(), "form");
        BindException ex = new BindException(br);

        Result<String> r = handler.handleBindException(ex);
        assertEquals("请求参数绑定异常", r.getMessage());
    }

    // ---------------- ConstraintViolationException ----------------

    @Test
    @DisplayName("ConstraintViolationException：使用 \"; \" 拼接所有 violation message")
    void constraintViolationJoinsAllMessages() {
        Set<ConstraintViolation<?>> violations = new LinkedHashSet<>();
        violations.add(violation("productId 必须大于 0"));
        violations.add(violation("path 不能为空"));

        Result<String> r = handler.handleConstraintViolationException(
                new ConstraintViolationException(violations));

        assertNotNull(r.getMessage());
        assertTrue(r.getMessage().contains("productId 必须大于 0"));
        assertTrue(r.getMessage().contains("path 不能为空"));
        assertTrue(r.getMessage().contains("; "), "多条 violation 必须用 \"; \" 分隔");
    }

    @Test
    @DisplayName("ConstraintViolationException：单条违规也返回完整 message")
    void constraintViolationSingleMessage() {
        Result<String> r = handler.handleConstraintViolationException(
                new ConstraintViolationException(Set.of(violation("uid 不能为空"))));
        assertEquals("uid 不能为空", r.getMessage());
    }

    // ---------------- 兜底 ----------------

    @Test
    @DisplayName("兜底 Exception：固定文案，code=-1")
    void genericExceptionUsesFallbackMessage() {
        Result<String> r = handler.handleException(new RuntimeException("unexpected"));
        assertEquals(-1, r.getCode());
        assertEquals("系统异常，请稍后重试", r.getMessage());
    }

    // ---------------- helpers ----------------

    private ConstraintViolation<?> violation(String msg) {
        ConstraintViolation<?> v = mock(ConstraintViolation.class);
        when(v.getMessage()).thenReturn(msg);
        return v;
    }

    /** 仅用于构造合法的 MethodParameter，方法本身不会被调用。 */
    static class DummyForm {
        @SuppressWarnings("unused")
        void noop(String arg) {}
    }
}
