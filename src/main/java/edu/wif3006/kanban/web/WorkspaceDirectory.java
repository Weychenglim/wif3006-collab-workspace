package edu.wif3006.kanban.web;

import java.util.List;

public interface WorkspaceDirectory {
    Workspace currentWorkspace();

    BoardAccess kanbanAccess();

    record BoardAccess(Workspace workspace, boolean canEdit) {}

    record Member(String id, String displayName) {}

    record Workspace(String id, String name, Member currentUser, String role, List<Member> members) {
        public Workspace {
            members = List.copyOf(members);
        }
    }
}
