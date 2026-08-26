#!/bin/bash
# ============================================================
# 演示前一键重置：让每次演示都从干净状态开始
# 用法: bash benchmark/reset-demo.sh
# 作用: 商品1库存重置为10、清空订单表、清空 Redis 所有秒杀痕迹
# ============================================================
MYSQL="/c/MySQL/mysql-8.0.30-winx64/bin/mysql"
MYSQL_PWD_ARG="-uroot -pBjwdfq19990520@"

echo "1) 重置 MySQL：商品1库存=10，清空订单表..."
$MYSQL $MYSQL_PWD_ARG seckill_demo -e "
UPDATE seckill_goods SET stock_count=10, version=0,
  start_time=DATE_SUB(NOW(), INTERVAL 1 HOUR),
  end_time=DATE_ADD(NOW(), INTERVAL 1 DAY)
WHERE product_id=1;
TRUNCATE TABLE seckill_order;
TRUNCATE TABLE orders;
TRUNCATE TABLE mq_consume_record;" 2>/dev/null

echo "2) 清空 Redis 秒杀痕迹，重新预热库存..."
docker exec seckill-redis redis-cli FLUSHDB > /dev/null
# 重新把三个商品库存预热到 Redis（和 DB 一致）
docker exec seckill-redis redis-cli SET seckill:stock:1 10   > /dev/null
docker exec seckill-redis redis-cli SET seckill:stock:2 500  > /dev/null
docker exec seckill-redis redis-cli SET seckill:stock:3 1500 > /dev/null

echo "3) 核对："
echo "   Redis 商品1库存 = $(docker exec seckill-redis redis-cli GET seckill:stock:1)  (应为10)"
echo "   DB   订单数      = $($MYSQL $MYSQL_PWD_ARG seckill_demo -N -e 'SELECT COUNT(*) FROM seckill_order;' 2>/dev/null)  (应为0)"
echo "✅ 重置完成，可以开始演示了"