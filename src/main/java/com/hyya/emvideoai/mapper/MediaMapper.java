package com.hyya.emvideoai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hyya.emvideoai.domain.pojo.Media;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

public interface MediaMapper extends BaseMapper<Media> {

    /**
     * 根据媒体ID和用户ID查询媒体，并进行行级锁
     * @param mediaId 媒体ID
     * @param userId 用户ID
     * @return 媒体
     */
    @Select("""
            SELECT *
            FROM media
            WHERE id = #{mediaId}
              AND user_id = #{userId}
            FOR UPDATE
            """)
    Media selectOwnedMediaForUpdate(
            @Param("mediaId") Long mediaId,
            @Param("userId") Long userId
    );

    /**
     * 标记媒体为删除
     * @param mediaId 媒体ID
     * @param userId 用户ID
     * @return 影响行数
     */
    @Update("""
            UPDATE media
            SET status = 3
            WHERE id = #{mediaId}
              AND user_id = #{userId}
                AND status in (1, 2)
            """)
    int markDeleting(
            @Param("mediaId") Long mediaId,
            @Param("userId") Long userId
    );

    /**
     * 根据媒体ID查询媒体，并进行行级锁
     * @param mediaId 媒体ID
     * @return 媒体
     */
    @Select("""
        SELECT *
        FROM media
        WHERE id = #{mediaId}
        FOR UPDATE
        """)
    Media selectByIdForUpdate(
            @Param("mediaId") Long mediaId
    );

}
