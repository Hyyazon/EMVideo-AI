package com.hyya.emvideoai;

import org.springframework.test.context.DynamicPropertyRegistry;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AnalysisTaskTestDatabase {

    private static final Pattern TEST_MYSQL_URL = Pattern.compile(
            "jdbc:mysql://127\\.0\\.0\\.1:([0-9]{1,5})/emvideo_query_test(?:_[a-z0-9]+)?");

    private AnalysisTaskTestDatabase() {
    }

    static void configure(DynamicPropertyRegistry registry) {
        String url = requireEnvironmentVariable("EMVIDEO_QUERY_TEST_MYSQL_URL");
        Matcher address = TEST_MYSQL_URL.matcher(url);
        if (!address.matches() || Integer.parseInt(address.group(1)) == 3306) {
            throw new IllegalStateException("分析任务测试需要独立的本机 MySQL 端口和 emvideo_query_test 测试库");
        }
        String username = requireEnvironmentVariable("EMVIDEO_QUERY_TEST_MYSQL_USER");
        String password = requireEnvironmentVariable("EMVIDEO_QUERY_TEST_MYSQL_PASSWORD");

        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> username);
        registry.add("spring.datasource.password", () -> password);
        registry.add("spring.flyway.url", () -> url);
        registry.add("spring.flyway.user", () -> username);
        registry.add("spring.flyway.password", () -> password);
    }

    private static String requireEnvironmentVariable(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("请先核验独立测试库，再设置环境变量 " + name);
        }
        return value;
    }
}
