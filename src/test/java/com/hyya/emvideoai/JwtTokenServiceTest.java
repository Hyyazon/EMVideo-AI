package com.hyya.emvideoai;

import com.hyya.emvideoai.config.JwtProperties;
import com.hyya.emvideoai.security.JwtTokenService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import javax.crypto.SecretKey;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class JwtTokenServiceTest {

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(JwtProperties.class)
    @Import(JwtTokenService.class)
    static class JwtConfiguration {
    }

    @Test
    void rejectsMissingEnvironmentVariable() {
        assertStartupFailure(Map.of(), "JWT_SECRET 存在未解析的占位符");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void rejectsEmptyOrBlankSecret(String secret) {
        assertStartupFailure(Map.of("JWT_SECRET", secret), "JWT_SECRET 未配置或为空");
    }

    @Test
    void rejectsUnresolvedPlaceholder() {
        assertStartupFailure(Map.of("JWT_SECRET", "${JWT_SECRET_NOT_SET}"), "JWT_SECRET 存在未解析的占位符");
    }

    @ParameterizedTest
    @ValueSource(strings = {"abcd_efg", "YWJj*", "A", "YWJj==", "YW=J"})
    void rejectsInvalidStandardBase64(String secret) {
        assertStartupFailure(Map.of("JWT_SECRET", secret), "JWT_SECRET 必须使用标准 Base64 编码");
    }

    @Test
    void rejectsKeyShorterThan32Bytes() {
        String secret = Base64.getEncoder().encodeToString(new byte[31]);
        assertStartupFailure(Map.of("JWT_SECRET", secret), "JWT_SECRET 解码后至少需要 32 字节");
    }

    @Test
    void startsAndSignsHs256WithValidSecret() {
        SecretKey key = Jwts.SIG.HS256.key().build();
        String secret = Base64.getEncoder().encodeToString(key.getEncoded());
        jwtContext(Map.of("JWT_SECRET", secret)).run(context -> {
            assertThat(context).hasSingleBean(JwtTokenService.class);
            JwtTokenService service = context.getBean(JwtTokenService.class);
            Long userId = 1001L;
            String token = service.generateToken(userId);
            Jws<Claims> signedToken = Jwts.parser().verifyWith(key).build().parseSignedClaims(token);

            assertThat(signedToken.getHeader().getAlgorithm()).isEqualTo("HS256");
            assertThat(service.parseUserId(token)).isEqualTo(userId);
        });
    }

    @Test
    void startsWithUnpaddedSecretAndVerifiesExistingToken() {
        SecretKey key = Jwts.SIG.HS256.key().build();
        String secret = Base64.getEncoder().withoutPadding().encodeToString(key.getEncoded());
        jwtContext(Map.of("JWT_SECRET", secret)).run(context -> {
            assertThat(context).hasSingleBean(JwtTokenService.class);
            JwtTokenService service = context.getBean(JwtTokenService.class);
            JwtProperties properties = context.getBean(JwtProperties.class);
            String token = Jwts.builder()
                    .subject("1001")
                    .issuer(properties.getIssuer())
                    .signWith(key, Jwts.SIG.HS256)
                    .compact();

            assertThat(service.parseUserId(token)).isEqualTo(1001L);
        });
    }

    private static void assertStartupFailure(Map<String, Object> environment, String message) {
        jwtContext(environment).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasRootCauseInstanceOf(IllegalStateException.class)
                    .hasRootCauseMessage(message);
        });
    }

    private static ApplicationContextRunner jwtContext(Map<String, Object> environment) {
        return new ApplicationContextRunner()
                .withInitializer(context -> {
                    MutablePropertySources sources = context.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                    String environmentSource = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
                    sources.replace(environmentSource, new SystemEnvironmentPropertySource(environmentSource, environment));
                    new ConfigDataApplicationContextInitializer().initialize(context);
                })
                .withUserConfiguration(JwtConfiguration.class);
    }
}
