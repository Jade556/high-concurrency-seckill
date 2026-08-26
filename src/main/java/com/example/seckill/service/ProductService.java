package com.example.seckill.service;

import com.example.seckill.entity.Product;

import java.util.List;

public interface ProductService {
    List<Product> listAll();
    Product getById(Long id);
}