package com.unisage.backend.entity;

import java.time.LocalDateTime;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonBackReference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

@Entity
@Table(name = "conversations")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor @SuperBuilder
public class Conversation extends BaseEntity {

    @Id
    @GeneratedValue(generator = "UUID")
    @Column(updatable = false, nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    @JsonBackReference
    private User user;

    /**
     * Set only for guest (unauthenticated) conversations; mutually exclusive with {@code user}
     * (enforced by a DB CHECK constraint) and nulled out by {@code claim()} once a user takes
     * ownership. See docs/adr/0004-guest-session-ttl-and-cleanup.md for the TTL/cleanup policy.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "guest_session_id")
    private GuestSession guestSession;

    private String title;

    /** Browser that started it, written once by {@code ConversationRepository.recordClient}. */
    @Column(name = "client_ip", insertable = false, updatable = false)
    private String clientIp;

    @Column(name = "user_agent", insertable = false, updatable = false)
    private String userAgent;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    /**
     * When the owner pinned it in the sidebar ("Ghim"), null when not pinned. Written only by
     * {@code ConversationRepository.pin/unpin} (bulk UPDATEs) so pinning never bumps
     * {@code updatedAt}; read-only here so a later save of the entity can't overwrite it.
     */
    @Column(name = "pinned_at", insertable = false, updatable = false)
    private LocalDateTime pinnedAt;

    /**
     * The share link this conversation was copied from by "Tiếp tục" (UNISAGE-107), null for an
     * ordinary conversation. Unique per (link, user) among non-deleted conversations.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_share_id", updatable = false)
    private ConversationShare sourceShare;
}
