package com.alcovia.tools.storage;

import org.springframework.stereotype.Component;

import java.util.concurrent.locks.ReentrantLock;

/**
 * Single-process mutex coordinating every mutation of the runtime store (dataset,
 * audit log, idempotency records, reset). File-based storage offers no transactional
 * guarantees, so all state-changing work is serialised through this lock.
 */
@Component
public class StorageLock {

    private final ReentrantLock lock = new ReentrantLock(true);

    public void lock() {
        lock.lock();
    }

    public void unlock() {
        lock.unlock();
    }
}
