package com.alcovia.tools.storage;

import com.alcovia.tools.model.IdempotencyRecord;

import java.util.Map;

public interface IdempotencyStore {

    Map<String, IdempotencyRecord> readIdempotencyRecords();

    void saveIdempotencyRecords(Map<String, IdempotencyRecord> records);
}
