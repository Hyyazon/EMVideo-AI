package com.hyya.emvideoai.security;

import com.hyya.emvideoai.config.JwtProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.regex.Pattern;

@Component
public class JwtTokenService {

    private static final int MIN_HS256_KEY_BYTES = 32;
    private static final Pattern STANDARD_BASE64 = Pattern.compile("[A-Za-z0-9+/]+={0,2}");

    private final JwtProperties jwtProperties;
    private final SecretKey signingKey;

    public JwtTokenService(JwtProperties jwtProperties) {
        this.jwtProperties = jwtProperties;
        this.signingKey = buildSigningKey(jwtProperties.getSecret());
    }

    private static SecretKey buildSigningKey(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("JWT_SECRET 未配置或为空");
        }
        if (secret.contains("${")) {
            throw new IllegalStateException("JWT_SECRET 存在未解析的占位符");
        }

        // 支持省略末尾填充的标准 Base64，有填充时长度必须是 4 的倍数。
        int remainder = secret.length() % 4;
        if (!STANDARD_BASE64.matcher(secret).matches()
                || remainder == 1
                || (secret.endsWith("=") && remainder != 0)) {
            throw new IllegalStateException("JWT_SECRET 必须使用标准 Base64 编码");
        }

        byte[] keyBytes = Decoders.BASE64.decode(secret);
        if (keyBytes.length < MIN_HS256_KEY_BYTES) {
            throw new IllegalStateException("JWT_SECRET 解码后至少需要 32 字节");
        }

        return Keys.hmacShaKeyFor(keyBytes);
    }

    /**
     * 根据用户ID生成JWT。
     */
    public String generateToken(Long userId) {

        long now = System.currentTimeMillis();

        return Jwts.builder()
                .subject(userId.toString())
                .issuer(jwtProperties.getIssuer())
                .issuedAt(new Date(now))
                .expiration(new Date(
                        now + jwtProperties.getExpiration()))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 验证Token并解析用户ID。
     */
    public Long parseUserId(String token) {

        Claims claims = Jwts.parser()
                .verifyWith(signingKey)
                .requireIssuer(jwtProperties.getIssuer())
                .build()
                .parseSignedClaims(token)
                .getPayload();

        return Long.valueOf(claims.getSubject());
    }
}
