# =====================================================================
# Seckill Demo - 多阶段 Dockerfile
# 第一阶段：Maven 构建（利用 layer cache 加速）
# 第二阶段：仅打包 JRE + jar，运行更轻
# =====================================================================
FROM maven:3.9.6-eclipse-temurin-17 AS build
WORKDIR /workspace

# 先只拷贝 pom 预热依赖缓存
COPY pom.xml .
RUN mvn -B -q -DskipTests dependency:go-offline

# 再拷贝源码编译
COPY src ./src
RUN mvn -B -q -DskipTests package

# ---------------------------------------------------------------------
FROM eclipse-temurin:17-jre-jammy
WORKDIR /app

# 非 root 运行更安全
RUN useradd -ms /bin/bash seckill
USER seckill

COPY --from=build /workspace/target/seckill-demo-*.jar /app/app.jar

EXPOSE 9090

ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError" \
    SPRING_PROFILES_ACTIVE=docker

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
