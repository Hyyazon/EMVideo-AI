package com.hyya.emvideoai.infrastructure.process;

public record ProcessResult(
        int exitCode,
        String stdout,
        String stderr
) {
    public boolean isSuccess() {
        return exitCode == 0;
    }
}
