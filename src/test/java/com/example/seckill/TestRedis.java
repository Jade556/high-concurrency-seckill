package com.example.seckill;

import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.net.Socket;

/**
 * 仅供需要真实 Redis 的测试使用。
 *
 * 在测试运行机器上需要有一个监听 localhost:6379 的 Redis（docker compose 起的即可）。
 * 检测不到时由调用方 Assumptions.assumeTrue 跳过，避免离线 build 失败。
 */
public final class TestRedis {

    private TestRedis() {}

    public static boolean isAvailable() {
        try (Socket socket = new Socket("localhost", 6379)) {
            return socket.isConnected();
        } catch (Exception e) {
            return false;
        }
    }

    public static StringRedisTemplate newTemplate() {
        LettuceConnectionFactory factory = new LettuceConnectionFactory("localhost", 6379);
        factory.afterPropertiesSet();
        StringRedisTemplate template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
        return template;
    }
}
