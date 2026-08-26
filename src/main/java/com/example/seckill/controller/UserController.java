package com.example.seckill.controller;

import com.example.seckill.common.Result;
import com.example.seckill.entity.User;
import com.example.seckill.service.UserService;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/user")
@Validated
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/login")
    public Result<User> login(@RequestParam @NotNull(message = "userId不能为空")
                              @Positive(message = "userId必须大于0") Long userId) {
        User user = userService.login(userId);
        return Result.success("登录成功", user);
    }
}