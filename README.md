# Seckill Demo

基于 Spring Boot 3 + Redis + RabbitMQ + MySQL 的高并发秒杀系统雏形，配套 docker-compose 一键启动、Prometheus 监控、JMeter 压测脚本。

## 架构

```
                       ┌─────────────────────────────────────────────┐
                       │                 客户端 / JMeter              │
                       └─────────────────────────────────────────────┘
                                          │ HTTP
                                          ▼
              ┌────────────────────────────────────────────────────────┐
              │                 Spring Boot App :9090                  │
              │                                                        │
              │  Controller ─► Path 校验 ─► 限流 ─► Redis+Lua 扣减 ─► MQ │
              │       ▲                                       │        │
              │       │  /actuator/prometheus                 ▼        │
              │       │                                  Consumer      │
              │       │                                  ▼  ▼          │
              │       │                          DB 扣减   DLX 兜底     │
              │       │                          ▼                     │
              │  对账 Job ◄──────────── MqConsumeRecord                 │
              └────────────────────────────────────────────────────────┘
                  │                │                │             │
                  ▼                ▼                ▼             ▼
                Redis            MySQL          RabbitMQ      Prometheus
```

核心链路：
1. **入口防御**：登录拦截器 + 秒杀路径混淆 + 用户级 5s/5 次限流
2. **库存预扣**：Redis + Lua 原子扣减库存、记录已购用户 Set
3. **异步下单**：通过 RabbitMQ 把"扣减成功"的请求异步落库，前端轮询结果
4. **最终一致**：
   - 业务消费者失败时回滚 Redis 库存（基于 `MqConsumeRecord` 幂等）
   - 死信队列兜底：消息进入 DLX 时主动回滚 Redis + 标记最终失败
   - 对账 Job：周期扫描卡住的消费记录、对账 Redis vs DB 库存差额
5. **可观测**：Micrometer 暴露 QPS / P99 / 死信数 / 库存差额等指标到 Prometheus

## 快速启动

### 方式一：docker-compose 一键拉起（推荐）

```bash
docker compose up -d --build
```

启动后：
- App: <http://localhost:9090>
- RabbitMQ 控制台: <http://localhost:15672> （guest/guest）
- Prometheus: <http://localhost:9091>

停止：`docker compose down`；连数据卷一起清空：`docker compose down -v`

### 方式二：本机直接跑

需要本地有 MySQL/Redis/RabbitMQ。先建库：

```bash
mysql -uroot -p < deploy/sql/01_schema.sql
mysql -uroot -p < deploy/sql/02_seed.sql
```

设置环境变量（默认值见 [application.yml](src/main/resources/application.yml)），然后：

```bash
mvn spring-boot:run
```

## 接口

| 接口 | 方法 | 说明 |
|---|---|---|
| `/user/login?userId=1` | GET | 登录拿 token（demo 直接颁发 UUID） |
| `/seckill/path?productId=1003` | GET | 获取一次性秒杀路径 |
| `/seckill/{path}/{productId}` | POST | 发起秒杀（token 走 Header） |
| `/seckill/result?productId=1003` | GET | 查询秒杀结果（QUEUING/SUCCESS/FAIL_*） |
| `/actuator/prometheus` | GET | 监控指标拓取入口 |

## 压测

见 [benchmark/README.md](benchmark/README.md)。

最简：

```bash
jmeter -n -t benchmark/seckill.jmx \
  -Jthreads=2000 -Jramp=10 \
  -l benchmark/results/run.jtl \
  -e -o benchmark/results/html/
```

跑完看 HTML 报告中的 P99 / 错误率，结合 Prometheus 看：
- `seckill_dlx_total` 是否为 0（理想情况下永远是 0）
- `seckill_stock_diff` 在压测结束后是否恒为 0
- `seckill_consume_compensate_total{source=...}` 看是哪类补偿被触发

## 关键模块

| 路径 | 职责 |
|---|---|
| [SeckillController](src/main/java/com/example/seckill/controller/SeckillController.java) | 秒杀入口、限流、Lua 调用、MQ 投递 |
| [SeckillConsumer](src/main/java/com/example/seckill/mq/SeckillConsumer.java) | 业务消费：DB 扣减 + 订单生成 + 幂等 |
| [SeckillDlxConsumer](src/main/java/com/example/seckill/mq/SeckillDlxConsumer.java) | 死信兜底：回滚 Redis 库存 |
| [SeckillReconcileTask](src/main/java/com/example/seckill/task/SeckillReconcileTask.java) | 对账任务：扫卡住记录、修正库存差额 |
| [SeckillMetrics](src/main/java/com/example/seckill/metrics/SeckillMetrics.java) | 指标埋点统一入口 |
| [seckill.lua](src/main/resources/lua/seckill.lua) | Redis 原子扣减 + 防重复下单 |

## 容错与一致性设计要点

1. **预扣 vs 实扣分离**：Redis 预扣，DB 实扣，靠 `seckill_order` 唯一键 + `MqConsumeRecord` 幂等表共同兜底
2. **多源补偿统一锁**：业务消费者、DLX、对账 Job 都通过 `markCompensatedIfAbsent` 抢同一行 DB 锁，保证只补一次
3. **库存对账"两轮一致才补"**：避免误把在途消息判为差额（见 [SeckillReconcileTask#reconcileSingleStock](src/main/java/com/example/seckill/task/SeckillReconcileTask.java)）
4. **DLX 不裸回滚**：先查 `SeckillOrder` 防止误回滚已成单的极少数情况

## 压测报告

历史压测数据沉淀在 [docs/benchmark.md](docs/benchmark.md)。
