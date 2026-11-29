package com.unisage.backend.service.conversation;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Filters of the admin conversation list; a null one is ignored. {@code search} matches the title,
 * the owner's name/code/email, the text of any message, or an exact conversation, message or trace
 * id. The dates bound the last update.
 */
public record AdminConversationFilter(
    String search,
    Boolean guest,
    Boolean deleted,
    Boolean hasError,
    LocalDateTime fromDate,
    LocalDateTime toDate,
    /** The owner holds a grant in this department or one under it. */
    UUID departmentId,
    /** The owner holds a grant at this level; with a department, in that same grant. */
    Integer accessLevel,
    String roleName,
    /** Someone filed a ticket on one of its messages. */
    Boolean hasTicket
) {}
