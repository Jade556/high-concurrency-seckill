package com.example.seckill.mq;

import java.io.Serializable;

public class SeckillMessage implements Serializable {

    private String messageId;
    private Long userId;
    private Long productId;

    public SeckillMessage() {
    }

    public SeckillMessage(String messageId, Long userId, Long productId) {
        this.messageId = messageId;
        this.userId = userId;
        this.productId = productId;
    }

    public String getMessageId() {
        return messageId;
    }

    public void setMessageId(String messageId) {
        this.messageId = messageId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getProductId() {
        return productId;
    }

    public void setProductId(Long productId) {
        this.productId = productId;
    }
}