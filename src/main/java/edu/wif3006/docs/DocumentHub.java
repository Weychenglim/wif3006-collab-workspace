package edu.wif3006.docs;

import static edu.wif3006.docs.DocumentRefused.Reason.*;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// documents of one workspace
public final class DocumentHub {
    private final Map<String, SharedDocument> documents = new LinkedHashMap<>();
    private final Set<String> memberIds;
    private final Set<String> approverIds;
    private final Clock clock;

    public DocumentHub(Set<String> memberIds, Set<String> approverIds, Clock clock) {
        this.memberIds = Set.copyOf(memberIds);
        this.approverIds = Set.copyOf(approverIds);
        this.clock = clock;
        if (!this.memberIds.containsAll(this.approverIds)) {
            throw new IllegalArgumentException("Approvers must be workspace members.");
        }
    }

    public synchronized SharedDocument create(String actorId, String id, String title, String content) {
        requireMember(actorId);
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Document ID is required.");
        }
        if (documents.containsKey(id)) {
            throw new IllegalArgumentException("Document already exists: " + id);
        }
        return restore(SharedDocument.newState(id, actorId, title, content, clock.instant()));
    }

    // load a saved document into this hub
    public synchronized SharedDocument restore(SharedDocument.State state) {
        SharedDocument document = new SharedDocument(state, memberIds, approverIds, clock);
        documents.put(state.id(), document);
        return document;
    }

    public synchronized SharedDocument open(String actorId, String id) {
        requireMember(actorId);
        SharedDocument document = documents.get(id);
        if (document == null) {
            throw new DocumentRefused(NOT_FOUND, "This document does not exist.");
        }
        if (!document.canView(actorId)) {
            throw new DocumentRefused(NO_ACCESS, "You do not have access to this document.");
        }
        return document;
    }

    public synchronized List<SharedDocument> visibleTo(String actorId) {
        requireMember(actorId);
        return documents.values().stream().filter(d -> d.canView(actorId)).toList();
    }

    public synchronized void delete(String actorId, String id) {
        if (!open(actorId, id).isOwner(actorId)) {
            throw new DocumentRefused(NOT_OWNER, "Only the owner can delete this document.");
        }
        documents.remove(id);
    }

    private void requireMember(String actorId) {
        if (!memberIds.contains(actorId)) {
            throw new DocumentRefused(NOT_MEMBER, actorId + " is not a workspace member.");
        }
    }
}
