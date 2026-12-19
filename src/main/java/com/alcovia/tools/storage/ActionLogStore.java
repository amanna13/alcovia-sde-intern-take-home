package com.alcovia.tools.storage;

import com.alcovia.tools.model.ActionLogEntry;

import java.util.List;

public interface ActionLogStore {

    List<ActionLogEntry> readActionLog();

    void appendActionLog(ActionLogEntry entry);
}
