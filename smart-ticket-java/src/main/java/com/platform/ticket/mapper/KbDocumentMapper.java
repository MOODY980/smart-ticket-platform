package com.platform.ticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.platform.ticket.entity.KbDocument;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface KbDocumentMapper extends BaseMapper<KbDocument> {

    /**
     * Phase 3 简化: 在 SQL 中手动拼接 IN 列表. 调用方保证 ids 非 null 且元素为正数.
     * 不使用 <foreach> 以避免 XML/注解模式的解析复杂度.
     */
    List<KbDocument> selectActiveByIds(@Param("ids") List<Long> ids);

    @Select("""
        SELECT id, title, category, access_level AS accessLevel,
               current_version AS currentVersion, status
          FROM kb_document
         WHERE deleted = 0 AND status = 1
    """)
    List<KbDocument> selectAllActive();
}