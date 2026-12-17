package com.searchforge.feedback;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface ClickEventRepository extends JpaRepository<ClickEvent, Long> {

    List<ClickEvent> findByCreatedAtAfterOrderByCreatedAtAsc(Instant since);
}
