#!/bin/bash
# ============================================================
# 防护能力演示：同一个用户「狂点」秒杀，看系统怎么拦
# 用法: bash benchmark/demo-protect.sh
# 预期: 第1次成功排队 -> 之后"不能重复下单" -> 触发"请求过于频繁"限流
# ============================================================
BASE="http://localhost:9090"
PID=2          # 用库存充足的商品2，排除"库存不足"干扰
UID_=50        # 用一个全新用户

echo "============================================="
echo " 防护演示：用户$UID_ 对商品$PID 连续狂点 7 次"
echo "============================================="
token=$(curl -s "$BASE/user/login?userId=$UID_" | grep -o '"token":"[^"]*"' | cut -d'"' -f4)
path=$(curl -s "$BASE/seckill/path?productId=$PID" -H "token: $token" | grep -o '"data":"[^"]*"' | cut -d'"' -f4)

for i in $(seq 1 7); do
  resp=$(curl -s -X POST "$BASE/seckill/$path/$PID" -H "token: $token")
  msg=$(echo "$resp" | grep -o '"message":"[^"]*"' | cut -d'"' -f4)
  printf "第%s次点击 -> %s\n" "$i" "$msg"
done
echo "============================================="
echo " 解读：抢到 1 次后，重复下单被拦 -> 高频点击触发限流(5秒5次)"
echo "============================================="