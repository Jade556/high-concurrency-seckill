package com.example.seckill.service.impl;

import com.example.seckill.entity.Order;
import com.example.seckill.mapper.OrderMapper;
import com.example.seckill.service.OrderService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
public class OrderServiceImpl implements OrderService {

    private final OrderMapper orderMapper;

    public OrderServiceImpl(OrderMapper orderMapper) {
        this.orderMapper = orderMapper;
    }

    @Override
    public Order createOrder(Long userId, Long productId, String productName, BigDecimal productPrice) {
        Order order = new Order();
        order.setOrderNo(UUID.randomUUID().toString().replace("-", ""));
        order.setUserId(userId);
        order.setProductId(productId);
        order.setProductName(productName);
        order.setProductCount(1);
        order.setProductPrice(productPrice);
        order.setOrderChannel(1);
        order.setStatus(0);
        order.setCreateTime(LocalDateTime.now());

        orderMapper.insert(order);
        return order;
    }
}