package com.example.seckill.service;

import com.example.seckill.entity.Order;
import com.example.seckill.mapper.OrderMapper;
import com.example.seckill.service.impl.OrderServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * OrderServiceImpl 单元测试。验证 createOrder 写入的字段：
 *   - userId/productId/productName/productPrice 透传
 *   - productCount=1, orderChannel=1, status=0（待支付）
 *   - createTime 非空
 *   - orderNo 是 32 位 hex（UUID 去横线）
 *   - 返回的 Order 与传入 mapper.insert 的实例同一个引用
 */
@ExtendWith(MockitoExtension.class)
class OrderServiceImplTest {

    @Mock OrderMapper orderMapper;
    OrderServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new OrderServiceImpl(orderMapper);
    }

    @Test
    @DisplayName("createOrder：所有字段按约定填充，insert 调用恰好一次")
    void createOrderFillsAllFields() {
        Long userId = 42L;
        Long productId = 99L;
        String productName = "iPhone";
        BigDecimal price = new BigDecimal("3999.00");

        Order returned = service.createOrder(userId, productId, productName, price);

        assertNotNull(returned);
        ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
        verify(orderMapper, times(1)).insert(captor.capture());

        Order inserted = captor.getValue();
        assertSame(returned, inserted, "返回的订单应当与 insert 的是同一个实例");

        assertEquals(userId, inserted.getUserId());
        assertEquals(productId, inserted.getProductId());
        assertEquals(productName, inserted.getProductName());
        assertEquals(price, inserted.getProductPrice());
        assertEquals(Integer.valueOf(1), inserted.getProductCount());
        assertEquals(Integer.valueOf(1), inserted.getOrderChannel());
        assertEquals(Integer.valueOf(0), inserted.getStatus(), "新订单状态必须是 0（待支付）");
        assertNotNull(inserted.getCreateTime());

        assertNotNull(inserted.getOrderNo());
        assertEquals(32, inserted.getOrderNo().length(), "orderNo 必须是 32 位 hex");
        assertTrue(inserted.getOrderNo().matches("[0-9a-f]{32}"));
    }

    @Test
    @DisplayName("createOrder：两次调用 orderNo 互不相同")
    void orderNoIsUnique() {
        Order o1 = service.createOrder(1L, 1L, "n", BigDecimal.ONE);
        Order o2 = service.createOrder(1L, 1L, "n", BigDecimal.ONE);
        assertTrue(!o1.getOrderNo().equals(o2.getOrderNo()), "orderNo 必须唯一");
    }
}
