package com.hyya.emvideoai.utils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class FileHashUtils {

    private static final int BUFFER_SIZE = 8192;

    private FileHashUtils() {
    }

    public static String calculateSha256(Path path)
            throws IOException {

        try {
            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            try (InputStream inputStream =
                         Files.newInputStream(path)) {

                byte[] buffer = new byte[BUFFER_SIZE];
                int length;

                while ((length = inputStream.read(buffer)) != -1) {
                    digest.update(buffer, 0, length);
                }
            }

            return HexFormat.of().formatHex(digest.digest());

        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(
                    "当前环境不支持 SHA-256 算法", e);
        }
    }
}