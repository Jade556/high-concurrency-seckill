package com.example.seckill.service;

import com.example.seckill.entity.User;

public interface UserService {

    User login(Long userId);

    User getByToken(String token);
}