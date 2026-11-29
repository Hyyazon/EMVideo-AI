package com.hyya.emvideoai.infrastructure.process;

import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

// 通用的外部进程执行器
@Slf4j
@Component
public class ProcessExecutor {

    public ProcessResult execute(
            List<String> command,
            long timeoutSeconds) {

        Path stdoutFile = null;
        Path stderrFile = null;
        Process process = null;

        try {
            // 1. 创建临时文件
            stdoutFile = Files.createTempFile(
                    "process-", ".out");

            stderrFile = Files.createTempFile(
                    "process-", ".err");

            // 2. 构建进程
            ProcessBuilder builder =
                    new ProcessBuilder(command);

            // 3. 分别重定向输出流
            builder.redirectOutput(stdoutFile.toFile());
            builder.redirectError(stderrFile.toFile());

            // 4. 启动进程并关闭 stdin
            process = builder.start();
            process.getOutputStream().close();

            // 5. 等待进程执行完成
            boolean finished = process.waitFor(
                    timeoutSeconds,
                    TimeUnit.SECONDS
            );

            if (!finished) {

                log.error("外部进程执行超时，program={}",
                        command.getFirst());

                throw new BusinessException(
                        ErrorCode.MEDIA_PROCESS_TIMEOUT);
            }

            // 6. 获取退出码及输出内容
            int exitCode = process.exitValue();

            String stdout = Files.readString(
                    stdoutFile,
                    StandardCharsets.UTF_8
            );

            String stderr = Files.readString(
                    stderrFile,
                    StandardCharsets.UTF_8
            );

            // 7. 返回执行结果
            return new ProcessResult(
                    exitCode,
                    stdout,
                    stderr
            );

        } catch (IOException e) {

            log.error("外部进程执行异常", e);

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR);

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            log.error("外部进程执行被中断", e);

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR);

        } finally {

            // 8. 确保进程终止
            terminateProcess(process);

            // 9. 分别清理临时文件
            deleteTempFile(stdoutFile);
            deleteTempFile(stderrFile);
        }
    }

    private void terminateProcess(Process process) {

        if (process == null || !process.isAlive()) {
            return;
        }

        process.destroyForcibly();

        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                log.warn("外部进程未能及时终止");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void deleteTempFile(Path path) {

        if (path == null) {
            return;
        }

        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("临时文件删除失败，path={}", path, e);
        }
    }
}