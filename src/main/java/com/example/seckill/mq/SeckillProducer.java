package com.example.seckill.mq;

import com.example.seckill.config.RabbitMQConfig;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class SeckillProducer {

    private final RabbitTemplate rabbitTemplate;

    public SeckillProducer(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    public String send(Long userId, Long productId) {
        String messageId = UUID.randomUUID().toString().replace("-", "");
        SeckillMessage message = new SeckillMessage(messageId, userId, productId);
        CorrelationData correlationData = new CorrelationData(messageId);

        rabbitTemplate.convertAndSend(
                RabbitMQConfig.SECKILL_EXCHANGE,
                RabbitMQConfig.SECKILL_ROUTING_KEY,
                message,
                correlationData
        );

        return messageId;
    }
}