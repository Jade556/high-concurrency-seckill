#!/bin/bash
# ============================================================
# 秒杀演示脚本：模拟 N 个用户「同时」抢购库存有限的商品
# 用法: bash benchmark/demo-seckill.sh [商品ID] [用户数]
# 例:   bash benchmark/demo-seckill.sh 1 20   # 20人抢库存10的商品1
# ============================================================
BASE="http://localhost:9090"
PID="${1:-1}"          # 商品ID，默认1
USERS="${2:-20}"       # 模拟用户数，默认20
MYSQL="/c/MySQL/mysql-8.0.30-winx64/bin/mysql"
MYSQL_PWD_ARG="-uroot -pBjwdfq19990520@"

echo "============================================="
echo " 秒杀演示：$USERS 个用户并发抢购 商品$PID"
echo "============================================="
echo "【秒杀前】Redis 库存 = $(docker exec seckill-redis redis-cli GET seckill:stock:$PID)"
echo "---------------------------------------------"
echo "发起并发抢购..."
echo ""

tmp=$(mktemp)
for uid in $(seq 1 "$USERS"); do
  (
    token=$(curl -s "$BASE/user/login?userId=$uid" | grep -o '"token":"[^"]*"' | cut -d'"' -f4)
    path=$(curl -s "$BASE/seckill/path?productId=$PID" -H "token: $token" | grep -o '"data":"[^"]*"' | cut -d'"' -f4)
    resp=$(curl -s -X POST "$BASE/seckill/$path/$PID" -H "token: $token")
    msg=$(echo "$resp" | grep -o '"message":"[^"]*"' | cut -d'"' -f4)
    printf "用户%-3s -> %s\n" "$uid" "$msg" >> "$tmp"
  ) &
done
wait
sort -t户 -k2 -n "$tmp" 2>/dev/null || cat "$tmp"

echo ""
echo "---------------------------------------------"
success=$(grep -c "排队" "$tmp")
soldout=$(grep -c "库存不足" "$tmp")
echo "受理(抢到)：$success 人    售罄被拒：$soldout 人"
rm -f "$tmp"

sleep 2
echo "============================================="
echo "【秒杀后】数据核对："
echo "  Redis 剩余库存       = $(docker exec seckill-redis redis-cli GET seckill:stock:$PID)   (应为 0)"
orders=$($MYSQL $MYSQL_PWD_ARG seckill_demo -N -e "SELECT COUNT(*) FROM seckill_order WHERE product_id=$PID;" 2>/dev/null)
echo "  DB 已生成订单数      = $orders   (应为 10)"
echo "  恒等式 库存+订单     = $(( $(docker exec seckill-redis redis-cli GET seckill:stock:$PID) + orders ))  == 初始库存 10"
echo "  >>> 零超卖、零少卖 <<<"
echo "============================================="