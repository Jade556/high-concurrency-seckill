# 秒杀系统压测报告

> 每次大改动后跑一轮，保留对比，便于回归与定位瓶颈。

## 测试环境

| 项 | 值 |
|---|---|
| CPU | 13th Gen Intel Core i7-13700H（14 核 20 线程） |
| 内存 | 16 GB |
| OS | Windows 11 |
| Java | OpenJDK 17.0.6 |
| MySQL | 8.0.30（本机原生，密码改用环境覆盖） |
| Redis | 7-alpine（docker, maxmemory 256MB） |
| RabbitMQ | 3.13-management（docker） |
| App JVM | 默认（未显式指定 `-Xmx`） |
| 压测工具 | JMeter 5.6.3，运行于 `alpine/jmeter` 容器，通过 `host.docker.internal` 访问 App |

> 注意：商品 ID 用的是本机已有的 `1/2/3`，对应库存 `100/500/2000`，而不是 README 默认 seed 中的 `1001/1002/1003`。

## 测试场景

| ID | 商品 | 库存 | 并发 | ramp-up | 循环 | 备注 | 状态 |
|---|---|---|---|---|---|---|---|
| S1 | productId=3 | 2000 | 500 | 5s | 1 | 库存充足，基线场景 | ✅ 已跑 |
| S2 | productId=3 | 2000 | 5000 | 10s | 1 | 远超库存，看拒绝率 | ⏳ 待跑 |
| S3 | productId=1 | 100 | 5000 | 5s | 1 | 极端少库存，看正确性 | ⏳ 待跑 |

## 测试结果

### S1 — 500 并发，库存 2000 （2026-05-20）

#### JMeter 数据

| 接口 | 请求数 | 错误率 | Avg(ms) | Min(ms) | Max(ms) | P50 | P95 | P99 |
|---|---|---|---|---|---|---|---|---|
| 01_login | 500 | 0% | 48 | 6 | 341 | - | 263 | 325 |
| 02_get_path | 500 | 0% | 60 | 7 | 276 | - | 267 | 273 |
| **03_seckill** | 500 | **0%** | **405** | 15 | 1413 | **31** | **1335** | **1402** |
| 全链路汇总 | 1500 | 0% | - | - | - | - | - | - |

- 测试时长：4.13s
- 平均 QPS（端到端，含 3 段）：**363/s**
- 业务 seckill 接口 QPS：**≈ 121/s**（500 / 4.13s）

#### 业务正确性校验 ✅

| 检查项 | 数值 | 期望 | 结果 |
|---|---|---|---|
| Redis 剩余库存 | 1500 | 1500 | ✅ |
| Redis 已购用户数 | 500 | 500 | ✅ |
| DB `seckill_order` 行数 | 500 | 500 | ✅ |
| DB `seckill_goods.stock_count` | 1500 | 1500 | ✅ |
| 等式 `Redis + Orders == 初始库存` | 1500+500=2000 | 2000 | ✅ |

**零超卖，零少卖，零差额。**

#### Prometheus 指标

| 指标 | 值 | 备注 |
|---|---|---|
| `seckill_dlx_total` | 0 | 无死信 |
| `seckill_stock_diff{productId=3}` | 0 | 对账无差额 |
| `seckill_request_reject_total` | 0 | 无拒绝 |
| `seckill_request_seconds_count{result=enqueued}` | 500 | 全部受理 |
| `seckill_consume_compensate_total` | 0 | 无补偿事件 |

#### 观察

1. **P50 (31ms) vs P99 (1402ms) 差距很大**，说明响应时间长尾明显。原因：500 并发在 5s ramp-up 内一次性涌入，初始的 JIT 编译 + Redis 首次连接 + Lettuce 连接池初始化拖慢了头几个请求。Max=1413ms 也支持这一判断。
2. **`02_get_path` 平均 60ms** 偏高（理论上只是一次 Redis SET），怀疑是 Tomcat 线程池排队，需要在 S2 场景下确认。
3. 业务层零异常：MQ 链路、对账机制都没被触发，因为这是顺利路径，下一步要专门测异常路径（参考 [tests](../src/test) 后续补全）。

### S2 — 5000 并发，库存 2000 （待跑）

预期目标：
- 全部请求成功（5000 个 `enqueued`，但只有 2000 个最终能拿到订单）
- `seckill_request_reject_total{reason=out_of_stock}` ≈ 3000
- 业务正确性：DB 订单数 == 2000，Redis 库存 == 0

### S3 — 5000 并发，库存 100 （待跑）

预期目标：
- 极端竞争下仍然零超卖
- DB 订单数 == 100，剩余 4900 请求全部命中 `out_of_stock` / `rate_limit` / `repeat`
- 关注 `seckill_consume_seconds` 的 P99 是否在 MySQL `seckill_order` 唯一键冲突时显著升高

## 瓶颈分析框架

每轮跑完，从下面四个层依次定位瓶颈：

| 层 | 怎么看 | 调优方向 |
|---|---|---|
| Tomcat | `seckill_request` 各阶段耗时占比、线程池满 / 排队 | `server.tomcat.threads.max`、异步化路径校验 |
| Redis | `redis-cli --latency`、Lettuce 连接数 | 连接池调优、热点 key 分片 |
| MySQL | 慢日志、`SHOW ENGINE INNODB STATUS` 看行锁 | 索引、批量提交、分库分表 |
| MQ | RabbitMQ 控制台 `seckill.queue` 堆积深度、`seckill_consume_seconds` P99 | 增加 consumer、prefetch 调优 |

## 历次结果对比

| 日期 | 改动 | 场景 | 总样本 | 错误率 | seckill P99 | QPS | 库存差额 | 死信数 |
|---|---|---|---|---|---|---|---|---|
| 2026-05-20 | 死信回滚 + 对账 + Prometheus 完成 | S1 | 1500 | 0% | 1402ms | 363/s | 0 | 0 |

## 复现命令

```bash
# 1) 准备中间件
docker compose -f docker-compose.local.yml up -d

# 2) 重置数据（关键！）
docker exec seckill-redis redis-cli FLUSHDB
mysql -uroot -p<your_password> seckill_demo -e \
  "UPDATE seckill_goods SET stock_count=2000, version=0,
     start_time=DATE_SUB(NOW(), INTERVAL 1 HOUR),
     end_time=DATE_ADD(NOW(), INTERVAL 23 HOUR)
   WHERE product_id=3;
   TRUNCATE TABLE seckill_order;
   TRUNCATE TABLE orders;
   TRUNCATE TABLE mq_consume_record;"

# 3) 启动 App（重启让库存预热到 Redis）
java -jar target/seckill-demo-1.0-SNAPSHOT.jar

# 4) 跑 JMeter
docker run --rm \
  -v "/c/Codefield/seckill-demo:/test" \
  -w //test \
  alpine/jmeter:latest \
  -n -t /test/benchmark/seckill.jmx \
  -Jhost=host.docker.internal -Jport=9090 -JproductId=3 \
  -Jthreads=500 -Jramp=5 \
  -l /test/benchmark/results/run.jtl \
  -e -o /test/benchmark/results/html

# 5) 看报告
start benchmark/results/html/index.html
```
