package com.platform.ticket.knowledge;

import com.platform.ticket.entity.KbChunk;
import lombok.Data;

@Data
public class ChunkHit {
    private KbChunk chunk;
    private double score;
}