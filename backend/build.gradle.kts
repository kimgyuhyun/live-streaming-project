plugins {
    java
    id("org.springframework.boot") version "3.5.16"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "com.livestream"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

// Remove once Spring Boot manages Tomcat 10.1.62 or later in 10.1.x (CVE-2026-55276, CVE-2026-65182, CVE-2026-65637, CVE-2026-65905, CVE-2026-68525, CVE-2026-53404, CVE-2026-55956, CVE-2026-118028).
extra["tomcat.version"] = "10.1.62"
// Remove once Spring Boot manages Netty 4.1.137.Final or later in 4.1.x (CVE-2026-75595, CVE-2026-75596, CVE-2026-59901).
extra["netty.version"] = "4.1.137.Final"
// Remove once Spring Boot manages Jackson 2.21.7 or later in 2.21.x (CVE-2026-19032, CVE-2026-54515, CVE-2026-59889, CVE-2026-68497, CVE-2026-77310, CVE-2026-83557, CVE-2026-89407, CVE-2026-89425, CVE-2026-91776, CVE-2026-91777, GHSA-mhm7-754m-9p8w).
extra["jackson-bom.version"] = "2.21.7"

dependencyLocking {
    lockAllConfigurations()
}

dependencies {
    implementation("software.amazon.awssdk:s3:2.61.7") {
        exclude(group = "software.amazon.awssdk", module = "apache5-client")
        exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
    }
    implementation("software.amazon.awssdk:url-connection-client:2.61.7")
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-security")
    // 소셜 로그인의 확인(PRD member M5). ID 토큰 해석기는 jose에 있고, client가 끌고 오지 않는다
    implementation("org.springframework.security:spring-security-oauth2-client")
    implementation("org.springframework.security:spring-security-oauth2-jose")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.session:spring-session-data-redis")
    implementation("org.mybatis.spring.boot:mybatis-spring-boot-starter:3.0.5")
    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-oracle")
    implementation("io.portone:server-sdk:0.24.2")
    runtimeOnly("com.oracle.database.jdbc:ojdbc11")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.mybatis.spring.boot:mybatis-spring-boot-starter-test:3.0.5")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:oracle-free")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
    // 통합 테스트 컨텍스트가 기본 32개를 넘는다. 중간에 컨텍스트를 닫으면 공유 Redis도 내려간다.
    systemProperty("spring.test.context.cache.maxSize", "64")
    // Nginx*Test가 이 파일을 읽는다. 입력으로 알려야 nginx.conf만 바꿔도 테스트가 다시 돈다
    inputs.file("../infra/nginx/nginx.conf")
}

tasks.bootJar {
    archiveFileName = "app.jar"
}
