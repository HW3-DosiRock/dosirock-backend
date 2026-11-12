# jar 생성과 실행 환경을 분리한 배포용 이미지 정의

# === 1. 빌드 단계: 소스 컴파일과 실행 jar 생성 ===
FROM eclipse-temurin:17-jdk AS builder
WORKDIR /app

# 의존성 정의 파일 우선 복사, 소스만 변경된 경우 의존성 조회 단계의 레이어 재사용
COPY gradlew ./
COPY gradle gradle
COPY build.gradle settings.gradle ./
RUN chmod +x gradlew && ./gradlew dependencies --no-daemon

COPY src src

# 테스트는 DB가 필요하므로 이미지 빌드에서 제외, 전체 테스트는 CI에서 수행
# find: 실행용 jar만 선택하고 plain jar 제외
RUN ./gradlew bootJar --no-daemon -x test \
    && find build/libs -name '*.jar' ! -name '*plain*' -exec cp {} /app/app.jar \;

# === 2. 실행 단계: 생성된 jar 실행 ===
# JDK 대신 JRE 사용으로 실행 이미지의 도구와 용량 축소
FROM eclipse-temurin:17-jre
WORKDIR /app

# 침해 시 권한 범위를 제한하는 비 root 실행 사용자
RUN useradd --create-home --shell /bin/bash spring
USER spring

COPY --from=builder --chown=spring:spring /app/app.jar app.jar

# 컨테이너 내부에서 사용하는 애플리케이션 포트, 호스트 포트 공개와는 별개
EXPOSE 8080

# MaxRAMPercentage: 컨테이너 메모리 한도의 60%를 최대 힙 계산에 사용
# 나머지는 클래스 정보, 스레드 등 힙 외 메모리를 위한 여유
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60.0", "-jar", "/app/app.jar"]
