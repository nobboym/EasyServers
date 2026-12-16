package easyservers;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.ToIntFunction;

/** Callers must hold the queue lock when accessing this class. */
final class WaitingLine<T> {
    private record Entry<T>(T value, int priority, long arrival) {}

    private final Map<UUID, Entry<T>> byId = new HashMap<>();
    private final NavigableSet<Entry<T>> ordered =
            new TreeSet<>(
                    Comparator.<Entry<T>>comparingInt(Entry::priority)
                            .reversed()
                            .thenComparingLong(Entry::arrival));
    private long nextArrival;

    void add(UUID id, T value, int priority) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(value, "value");
        if (byId.containsKey(id)) {
            return;
        }
        Entry<T> entry = new Entry<>(value, priority, nextArrival++);
        byId.put(id, entry);
        ordered.add(entry);
    }

    T get(UUID id) {
        Entry<T> entry = byId.get(Objects.requireNonNull(id, "id"));
        return entry == null ? null : entry.value();
    }

    T remove(UUID id) {
        Entry<T> entry = byId.remove(Objects.requireNonNull(id, "id"));
        if (entry == null) {
            return null;
        }
        ordered.remove(entry);
        return entry.value();
    }

    T peek() {
        return ordered.isEmpty() ? null : ordered.first().value();
    }

    int size() {
        return byId.size();
    }

    int position(UUID id) {
        Entry<T> target = byId.get(Objects.requireNonNull(id, "id"));
        if (target == null) {
            return 0;
        }
        return ordered.headSet(target, false).size() + 1;
    }

    List<T> snapshot() {
        return ordered.stream().map(Entry::value).toList();
    }

    void reprioritize(ToIntFunction<T> priority) {
        Objects.requireNonNull(priority, "priority");
        // Evaluate all callbacks before changing either index.
        Map<UUID, Entry<T>> changes = new HashMap<>();
        byId.forEach((id, current) -> {
            int updated = priority.applyAsInt(current.value());
            if (updated != current.priority()) {
                changes.put(id, new Entry<>(current.value(), updated, current.arrival()));
            }
        });
        changes.forEach((id, updated) -> {
            ordered.remove(byId.put(id, updated));
            ordered.add(updated);
        });
    }

    static int seats(int limit, int reported, int connected, int reserved) {
        if (limit < 0) {
            return Integer.MAX_VALUE;
        }
        long occupied = Math.max(0, Math.max(reported, connected));
        return (int) Math.max(0L, limit - occupied - Math.max(0, reserved));
    }
}
