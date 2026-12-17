package com.hyya.emvideoai.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.config.MinioProperties;
import com.hyya.emvideoai.domain.dto.StorageObjectInfo;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.service.ObjectStorageService;
import io.minio.*;
import io.minio.http.Method;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class MinioStorageServiceImpl implements ObjectStorageService {

    private final MinioClient minioClient;

    private final MinioProperties properties;


    @Override
    public void upload(String objectKey, InputStream inputStream, long size, String contentType) {

        try {
            minioClient.putObject(
                    PutObjectArgs.builder()
                            .bucket(properties.getBucket())
                            .object(objectKey)
                            .stream(inputStream, size, -1)
                            .contentType(contentType)
                            .build()
            );
        } catch (Exception e){
            log.error("对象上传失败，objectKey={}", objectKey, e);
            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        }

    }


    /**
     * 计算文件的SHA256值
     * @param filePath 文件路径
     * @return SHA256值
     */
    private String calculateSha256(Path filePath){
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try(InputStream inputStream = Files.newInputStream(filePath)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = inputStream.read(buffer)) != -1) {
                    digest.update(buffer, 0, bytesRead);
                }
                byte[] hash = digest.digest();
                return HexFormat.of().formatHex(hash);
            }
        }catch (NoSuchAlgorithmException | IOException e){
            log.error("计算文件SHA256失败，filePath={}", filePath, e);
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
    }

    /**
     * 根据objectKey上传文件，并计算SHA256值
     * @param objectKey 对象键
     * @param filePath 文件路径
     * @param contentType 文件内容类型
     * @return 文件信息
     */
    @Override
    public StorageObjectInfo uploadWithChecksum(
            String objectKey,
            Path filePath,
            String contentType
    ){

        // 参数校验
        if (objectKey == null || objectKey.isBlank()
                || filePath == null
                || contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("上传参数不合法");
        }

        if (!Files.isRegularFile(filePath)
                || !Files.isReadable(filePath)) {
            throw new IllegalArgumentException("上传文件不存在或不可读取");
        }

        try {
            // 计算哈希值
            String sha256 = calculateSha256(filePath);
            // 计算文件大小
            long fileSize = Files.size(filePath);
            // 重新打开输入流
            try(InputStream inputStream = Files.newInputStream(filePath)){
                minioClient.putObject(
                        PutObjectArgs.builder()
                                .bucket(properties.getBucket())
                                .object(objectKey)
                                .stream(inputStream, fileSize, -1)
                                .contentType(contentType)
                                .userMetadata(Map.of("sha256", sha256)) // 附带自定义元数据
                                .build()
                );
                return new StorageObjectInfo(objectKey, sha256, fileSize);
            }
        }catch (Exception e){
            log.error("文件上传失败，filePath={}", filePath, e);
            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        }

    }

    /**
     * 根据objectKey下载文件
     * @param objectKey 对象键
     * @return 文件输入流
     */
    @Override
    public InputStream download(String objectKey) {
        try {
            return minioClient.getObject(
                    GetObjectArgs.builder()
                            .bucket(properties.getBucket())
                            .object(objectKey)
                            .build()
            );
        } catch (Exception e) {
            log.error("对象获取失败，objectKey={}", objectKey, e);
            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        }
    }

    /**
     * 删除对象
     * @param objectKey 对象键
     */
    @Override
    public void delete(String objectKey) {
        try {
            minioClient.removeObject(
                    RemoveObjectArgs.builder()
                            .bucket(properties.getBucket())
                            .object(objectKey)
                            .build()
            );
        }catch (Exception e){
            log.error("对象删除失败，objectKey={}", objectKey, e);
            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        }
    }

    /**
     * 生成预签名URL
     * @param objectKey 对象键
     * @param expirySeconds 过期时间（秒）
     * @return 预签名URL
     */
    @Override
    public String generatePresignedUrl(String objectKey, int expirySeconds) {
        try {
            return minioClient.getPresignedObjectUrl(
                    GetPresignedObjectUrlArgs.builder()
                            .method(Method.GET)
                            .bucket(properties.getBucket())
                            .object(objectKey)
                            .expiry(expirySeconds)
                            .build()
            );
        }catch (Exception e){
            log.error("临时访问链接删除失败，objectKey={}", objectKey, e);
            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        }
    }
}
