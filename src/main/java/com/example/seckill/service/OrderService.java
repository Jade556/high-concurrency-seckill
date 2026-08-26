package com.example.seckill.service;

import com.example.seckill.entity.Order;

import java.math.BigDecimal;

public interface OrderService {
    Order createOrder(Long userId, Long productId, String productName, BigDecimal productPrice);
}