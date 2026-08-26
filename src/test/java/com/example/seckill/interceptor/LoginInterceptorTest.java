package com.example.seckill.interceptor;

import com.example.seckill.common.UserContext;
import com.example.seckill.entity.User;
import com.example.seckill.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * LoginInterceptor 单元测试。验证：
 *   - token 缺失 / 空白 / 失效：返回 401 + JSON 错误体，并阻断后续 handler
 *   - 校验通过：写入 UserContext，preHandle 返回 true
 *   - afterCompletion 总是清理 UserContext，避免线程复用时数据串扰
 */
@ExtendWith(MockitoExtension.class)
class LoginInterceptorTest {

    @Mock UserService userService;
    LoginInterceptor interceptor;

    MockHttpServletRequest request;
    MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        interceptor = new LoginInterceptor(userService);
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        UserContext.clear();
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("token 缺失：401 + JSON 错误体，preHandle=false，UserContext 未设置")
    void rejectsWhenTokenMissing() throws Exception {
        boolean pass = interceptor.preHandle(request, response, new Object());

        assertFalse(pass);
        assertEquals(401, response.getStatus());
        assertEquals("application/json;charset=UTF-8", response.getContentType());

        String body = response.getContentAsString();
        assertNotNull(body);
        assertTrue(body.contains("\"code\":401"));
        assertTrue(body.contains("未登录") || body.contains("token"));

        assertNull(UserContext.getUser());
    }

    @Test
    @DisplayName("token 是空白字符串：与缺失同样处理")
    void rejectsWhenTokenBlank() throws Exception {
        request.addHeader("token", "   ");
        boolean pass = interceptor.preHandle(request, response, new Object());

        assertFalse(pass);
        assertEquals(401, response.getStatus());
    }

    @Test
    @DisplayName("token 无对应用户：401 + 写出失效文案")
    void rejectsWhenTokenInvalid() throws Exception {
        request.addHeader("token", "stale-token");
        when(userService.getByToken("stale-token")).thenReturn(null);

        boolean pass = interceptor.preHandle(request, response, new Object());

        assertFalse(pass);
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("登录已失效"));
        assertNull(UserContext.getUser());
    }

    @Test
    @DisplayName("token 有效：写入 UserContext，preHandle=true，response 未写入")
    void acceptsWhenTokenValid() throws Exception {
        request.addHeader("token", "good-token");
        User user = new User();
        user.setId(42L);
        when(userService.getByToken("good-token")).thenReturn(user);

        boolean pass = interceptor.preHandle(request, response, new Object());

        assertTrue(pass);
        assertEquals(200, response.getStatus(), "未拦截时不应改动 status");
        assertEquals(0, response.getContentAsByteArray().length, "未拦截时不应写出 body");

        User ctxUser = UserContext.getUser();
        assertNotNull(ctxUser);
        assertEquals(42L, ctxUser.getId());
    }

    @Test
    @DisplayName("afterCompletion：无论 preHandle 是否成功，都清理 UserContext")
    void afterCompletionAlwaysClearsContext() {
        User user = new User();
        user.setId(7L);
        UserContext.setUser(user);

        interceptor.afterCompletion(request, response, new Object(), null);

        assertNull(UserContext.getUser(), "afterCompletion 必须清理 ThreadLocal");
    }

    @Test
    @DisplayName("afterCompletion：handler 抛了异常也要清理 UserContext")
    void afterCompletionClearsContextOnException() {
        User user = new User();
        user.setId(7L);
        UserContext.setUser(user);

        interceptor.afterCompletion(request, response, new Object(), new RuntimeException("boom"));

        assertNull(UserContext.getUser());
    }
}
