package com.flowforge.contact;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ContactService {
    private static final long WINDOW_MS = Duration.ofMinutes(10).toMillis();
    private static final int MAX_PER_ADDRESS = 5;
    private static final int MAX_ADDRESSES = 10000;

    private record Window(long resetAt, int count) {}

    private final Map<String, Window> limits = new HashMap<>();
    private final Clock clock = Clock.systemUTC();
    private final ContactRepository repository;

    public ContactService(ContactRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public boolean submit(String address, ContactRequest message) {
        if (!reserve(address)) return false;
        repository.insert(UUID.randomUUID(), message);
        return true;
    }

    private synchronized boolean reserve(String address) {
        long now = clock.millis();
        var window = limits.get(address);
        if (window == null) {
            if (limits.size() >= MAX_ADDRESSES) {
                limits.values().removeIf(entry -> entry.resetAt() <= now);
                if (limits.size() >= MAX_ADDRESSES) return false;
            }
            window = new Window(now + WINDOW_MS, 0);
        } else if (window.resetAt() <= now) {
            window = new Window(now + WINDOW_MS, 0);
        }
        if (window.count() >= MAX_PER_ADDRESS) return false;
        limits.put(address, new Window(window.resetAt(), window.count() + 1));
        return true;
    }
}
