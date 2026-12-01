ALTER TABLE analysis_task
    ADD COLUMN recovery_count INT NOT NULL DEFAULT 0
        AFTER retry_count;