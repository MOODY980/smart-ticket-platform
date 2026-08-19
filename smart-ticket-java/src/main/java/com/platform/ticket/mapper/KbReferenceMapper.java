package com.platform.ticket.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.platform.ticket.entity.KbReference;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface KbReferenceMapper extends BaseMapper<KbReference> {

    @Select("""
        SELECT kr.id, kr.ask_id AS askId, kr.chunk_id AS chunkId,
               kr.document_id AS documentId, kr.version, kr.rank_pos AS rankPos,
               kr.relevance_score AS relevanceScore, kr.created_at AS createdAt,
               kc.content AS chunkContent,
               kd.title AS documentTitle,
               kd.category AS documentCategory,
               kd.access_level AS documentAccessLevel
          FROM kb_reference kr
          JOIN kb_chunk kc ON kc.id = kr.chunk_id
          JOIN kb_document kd ON kd.id = kr.document_id
         WHERE kr.ask_id = #{askId}
         ORDER BY kr.rank_pos ASC
    """)
    List<ReferenceWithChunk> selectByAskId(@Param("askId") String askId);

    class ReferenceWithChunk {
        public Long id;
        public String askId;
        public Long chunkId;
        public Long documentId;
        public Integer version;
        public Integer rankPos;
        public java.math.BigDecimal relevanceScore;
        public LocalDateTime createdAt;
        public String chunkContent;
        public String documentTitle;
        public String documentCategory;
        public String documentAccessLevel;
    }
}