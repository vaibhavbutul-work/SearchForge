package com.searchforge.feedback;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * One click on a search result: which document, for which normalized query, and at which rank it was shown.
 * The rank is what lets the click model correct for position bias.
 */
@Entity
@Table(name = "click_events", indexes = {
        @Index(name = "idx_click_events_created_at", columnList = "created_at"),
        @Index(name = "idx_click_events_query_key", columnList = "query_key")
})
public class ClickEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "query_key", nullable = false, length = 512)
    private String queryKey;

    @Column(name = "doc_id", nullable = false)
    private long docId;

    @Column(name = "shown_rank", nullable = false)
    private int position;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ClickEvent() {
    }

    public ClickEvent(String queryKey, long docId, int position, Instant createdAt) {
        this.queryKey = queryKey;
        this.docId = docId;
        this.position = position;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public String getQueryKey() { return queryKey; }
    public long getDocId() { return docId; }
    public int getPosition() { return position; }
    public Instant getCreatedAt() { return createdAt; }
}
