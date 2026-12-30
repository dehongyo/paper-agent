package com.paperagent.repository;

import com.paperagent.entity.AiModelProfile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AiModelProfileRepository extends JpaRepository<AiModelProfile, Long> {

    List<AiModelProfile> findAllByOrderByCreatedAtAsc();

    Optional<AiModelProfile> findFirstByActiveTrueOrderByUpdatedAtDesc();
}
