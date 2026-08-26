-- =====================================================================
-- Seckill Demo - Schema
-- 一次性建库建表脚本，docker-compose 启动 MySQL 时自动加载到 /docker-entrypoint-initdb.d/
-- =====================================================================

CREATE DATABASE IF NOT EXISTS seckill_demo
    DEFAULT CHARSET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE seckill_demo;

-- ---------------------------------------------------------------------
-- 普通商品表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS product (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    product_name    VARCHAR(128)    NOT NULL                COMMENT '商品名称',
    product_title   VARCHAR(256)    DEFAULT NULL            COMMENT '商品标题',
    product_img     VARCHAR(512)    DEFAULT NULL            COMMENT '商品图片',
    product_detail  TEXT            DEFAULT NULL            COMMENT '商品详情',
    price           DECIMAL(10, 2)  NOT NULL DEFAULT 0      COMMENT '商品原价',
    stock           INT             NOT NULL DEFAULT 0      COMMENT '普通库存',
    create_time     DATETIME        DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME        DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '商品表';

-- ---------------------------------------------------------------------
-- 秒杀商品表（带版本号乐观锁）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS seckill_goods (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    product_id      BIGINT          NOT NULL                COMMENT '关联商品ID',
    seckill_price   DECIMAL(10, 2)  NOT NULL DEFAULT 0      COMMENT '秒杀价',
    stock_count     INT             NOT NULL DEFAULT 0      COMMENT '秒杀库存',
    start_time      DATETIME        NOT NULL                COMMENT '秒杀开始时间',
    end_time        DATETIME        NOT NULL                COMMENT '秒杀结束时间',
    version         INT             NOT NULL DEFAULT 0      COMMENT '乐观锁版本号',
    create_time     DATETIME        DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME        DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_product_id (product_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '秒杀商品表';

-- ---------------------------------------------------------------------
-- 普通订单表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS orders (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    order_no        VARCHAR(64)     NOT NULL                COMMENT '订单号',
    user_id         BIGINT          NOT NULL,
    product_id      BIGINT          NOT NULL,
    product_name    VARCHAR(128)    NOT NULL,
    product_count   INT             NOT NULL DEFAULT 1,
    product_price   DECIMAL(10, 2)  NOT NULL,
    order_channel   TINYINT         NOT NULL DEFAULT 1      COMMENT '1=PC,2=H5,3=Android,4=iOS',
    status          TINYINT         NOT NULL DEFAULT 0      COMMENT '0=未支付,1=已支付,2=已发货,3=已完成,4=已取消',
    create_time     DATETIME        DEFAULT CURRENT_TIMESTAMP,
    pay_time        DATETIME        DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_order_no (order_no),
    KEY idx_user_product (user_id, product_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '订单表';

-- ---------------------------------------------------------------------
-- 秒杀订单表（同一用户同一商品只能下一单——靠 UNIQUE 兜底）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS seckill_order (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    user_id         BIGINT          NOT NULL,
    product_id      BIGINT          NOT NULL,
    order_id        BIGINT          NOT NULL                COMMENT '关联 orders.id',
    create_time     DATETIME        DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_product (user_id, product_id),
    KEY idx_product (product_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '秒杀订单表';

-- ---------------------------------------------------------------------
-- MQ 消费幂等表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS mq_consume_record (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    message_id      VARCHAR(64)     NOT NULL                COMMENT '消息唯一ID',
    user_id         BIGINT          NOT NULL,
    product_id      BIGINT          NOT NULL,
    status          TINYINT         NOT NULL DEFAULT 0      COMMENT '0=处理中,1=成功,2=失败,3=已补偿',
    create_time     DATETIME        DEFAULT CURRENT_TIMESTAMP,
    update_time     DATETIME        DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_message_id (message_id),
    KEY idx_status_create (status, create_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'MQ 消费幂等记录';
