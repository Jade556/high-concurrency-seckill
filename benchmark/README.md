# JMeter 压测使用说明

## 文件
- [seckill.jmx](seckill.jmx) — 压测计划：login → getPath → seckill
- [userId.csv](userId.csv) — 用户 ID 数据池（默认 10 个，按需扩充至上千）

## 参数
JMeter 命令行 `-J` 透传，未提供时使用默认值：

| 参数 | 含义 | 默认值 |
|---|---|---|
| `host` | 目标地址 | `localhost` |
| `port` | 端口 | `9090` |
| `productId` | 秒杀商品 ID | `1003` |
| `threads` | 并发线程数 | `500` |
| `ramp` | ramp-up 秒数 | `5` |
| `loops` | 每线程循环次数 | `1` |

## GUI 调试

```bash
jmeter -t benchmark/seckill.jmx
```

> 在 GUI 中需要确认 `userId.csv` 路径解析正确：JMX 中默认是相对路径 `benchmark/userId.csv`，请从项目根目录启动 JMeter，或把它改为绝对路径。

## 命令行批跑（推荐用于正式压测）

```bash
# 在项目根目录执行
jmeter -n -t benchmark/seckill.jmx \
  -Jhost=localhost -Jport=9090 -JproductId=1003 \
  -Jthreads=2000 -Jramp=10 -Jloops=1 \
  -l benchmark/results/run-$(date +%Y%m%d-%H%M%S).jtl \
  -e -o benchmark/results/html-$(date +%Y%m%d-%H%M%S)/
```

跑完会生成 HTML 聚合报告（`html-*`），打开 `index.html` 看 P50/P95/P99。

## 验证结果

- `GET /actuator/prometheus | grep seckill_request_seconds` 看 P99
- 业务层：`GET /seckill/result?productId=1003` 用某个 userId 的 token 验单
- 库存正确性：`seckill_stock_diff` 应该恒为 0；`seckill_dlx_total` 应该为 0
