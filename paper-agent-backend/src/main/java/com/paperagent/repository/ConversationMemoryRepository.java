package com.paperagent.repository;

import com.paperagent.entity.ConversationMemory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ConversationMemoryRepository extends JpaRepository<ConversationMemory, Long> {

    List<ConversationMemory> findBySessionIdOrderByUpdatedAtDesc(Long sessionId);

    List<ConversationMemory> findBySessionIdAndMemoryTypeOrderByUpdatedAtDesc(Long sessionId, String memoryType);

    List<ConversationMemory> findByScopeOrderByUpdatedAtDesc(String scope);

    @Query("""
            SELECT m FROM ConversationMemory m
            WHERE m.sessionId = :sessionId
            ORDER BY (m.importance * 0.4 + m.confidence * 0.3) DESC, m.updatedAt DESC
            """)
    List<ConversationMemory> findRelevantBySession(Long sessionId);

    @Modifying
    @Query("DELETE FROM ConversationMemory m WHERE m.sessionId = :sessionId")
    void deleteBySessionId(Long sessionId);

    /**
     * Paper-scoped memories from ANY session about the same paper.
     * Used for cross-session memory recall.
     */
    @Query("""
            SELECT m FROM ConversationMemory m
            WHERE m.paperId = :paperId
              AND m.scope IN ('paper', 'project', 'global')
              AND m.sessionId != :excludeSessionId
            ORDER BY (m.importance * 0.4 + m.confidence * 0.3) DESC, m.updatedAt DESC
            """)
    List<ConversationMemory> findCrossSessionByPaperId(Long paperId, Long excludeSessionId);

    /**
     * Project and global scoped memories from all sessions.
     */
    @Query("""
            SELECT m FROM ConversationMemory m
            WHERE m.scope IN ('project', 'global')
              AND m.sessionId != :excludeSessionId
            ORDER BY (m.importance * 0.4 + m.confidence * 0.3) DESC, m.updatedAt DESC
            """)
    List<ConversationMemory> findCrossSessionGlobal(Long excludeSessionId);
}
