package edu.wif3006.kanban.osgi;

import edu.wif3006.kanban.KanbanWorkspace;
import java.util.Set;

public interface KanbanService {
    KanbanWorkspace createWorkspace(Set<String> memberIds, int workloadThreshold);
}
