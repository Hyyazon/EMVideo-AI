ALTER TABLE media
    ADD UNIQUE INDEX uk_user_file_hash (user_id, file_hash);