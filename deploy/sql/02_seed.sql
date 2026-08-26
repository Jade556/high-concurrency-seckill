-- =====================================================================
-- Seckill Demo - Seed Data
-- 三个商品 + 三场秒杀：低/中/高库存，便于压测对比
-- =====================================================================

USE seckill_demo;

INSERT INTO product (id, product_name, product_title, price, stock) VALUES
    (1001, 'iPhone 15 Pro',    '苹果旗舰手机',         9999.00, 1000),
    (1002, 'MacBook Air M3',   '15 寸笔记本',         11999.00, 500),
    (1003, 'AirPods Pro 2',    '主动降噪耳机',         1899.00, 5000)
ON DUPLICATE KEY UPDATE product_name = VALUES(product_name);

-- 三场秒杀 —— 默认设置成"现在 ±24 小时"，跑压测时直接命中
INSERT INTO seckill_goods (product_id, seckill_price, stock_count, start_time, end_time, version) VALUES
    (1001, 6999.00,  100, DATE_SUB(NOW(), INTERVAL 1 HOUR), DATE_ADD(NOW(), INTERVAL 23 HOUR), 0),
    (1002, 8999.00,  500, DATE_SUB(NOW(), INTERVAL 1 HOUR), DATE_ADD(NOW(), INTERVAL 23 HOUR), 0),
    (1003,  999.00, 2000, DATE_SUB(NOW(), INTERVAL 1 HOUR), DATE_ADD(NOW(), INTERVAL 23 HOUR), 0)
ON DUPLICATE KEY UPDATE seckill_price = VALUES(seckill_price),
                        stock_count   = VALUES(stock_count),
                        start_time    = VALUES(start_time),
                        end_time      = VALUES(end_time),
                        version       = 0;
