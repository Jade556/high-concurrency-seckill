package com.example.seckill.config;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.PostConstruct;

@Configuration
public class RabbitTemplateConfig {

    private final RabbitTemplate rabbitTemplate;

    public RabbitTemplateConfig(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    @PostConstruct
    public void init() {
        rabbitTemplate.setMandatory(true);

        rabbitTemplate.setConfirmCallback(new RabbitTemplate.ConfirmCallback() {
            @Override
            public void confirm(CorrelationData correlationData, boolean ack, String cause) {
                if (ack) {
                    System.out.println("消息成功到达交换机, messageId=" +
                            (correlationData == null ? null : correlationData.getId()));
                } else {
                    System.out.println("消息未到达交换机, messageId=" +
                            (correlationData == null ? null : correlationData.getId()) +
                            ", cause=" + cause);
                }
            }
        });

        rabbitTemplate.setReturnsCallback(returned -> {
            Message message = returned.getMessage();
            System.out.println("消息未路由到队列, replyCode=" + returned.getReplyCode()
                    + ", replyText=" + returned.getReplyText()
                    + ", exchange=" + returned.getExchange()
                    + ", routingKey=" + returned.getRoutingKey()
                    + ", body=" + new String(message.getBody()));
        });
    }
}