package com.hyya.emvideoai.service;

import com.hyya.emvideoai.domain.dto.StorageObjectInfo;

import java.io.InputStream;
import java.nio.file.Path;

public interface ObjectStorageService {

    /**
     * 根据objectKey上传文件
     * @param objectKey 对象键
     * @param inputStream 输入流
     * @param size 文件大小
     * @param contentType 文件内容类型
     */
    void upload(
            String objectKey,
            InputStream inputStream,
            long size,
            String contentType
    );

    /**
     * 根据objectKey下载文件
     * @param objectKey 对象键
     * @return 输入流
     */
    InputStream download(String objectKey);

    /**
     * 根据objectKey删除文件
     * @param objectKey 对象键
     */
    void delete(String objectKey);

    /**
     * 生成预签名URL
     * @param objectKey 对象键
     * @param expirySeconds 过期时间（秒）
     * @return 预签名URL
     */

    String generatePresignedUrl(
            String objectKey,
            int expirySeconds
    );

    /**
     * 根据objectKey上传文件，并计算SHA256值
     * @param objectKey 对象键
     * @param filePath 文件路径
     * @param contentType 文件内容类型
     * @return 文件信息
     */
    StorageObjectInfo uploadWithChecksum(
            String objectKey,
            Path filePath,
            String contentType
    );

}